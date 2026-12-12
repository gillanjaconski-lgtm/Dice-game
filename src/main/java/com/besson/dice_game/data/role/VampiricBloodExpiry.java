package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.layer.ChipLayerSync;
import com.besson.dice_game.data.RoleSeals;
import com.besson.dice_game.seal.SealDef;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;

/**
 * 吸血印记的「效果 ↔ 层数」一致性维护（role_04 吸血鬼）。
 *
 * <h2>它解决什么问题</h2>
 *
 * <p>{@link SealDef#VAMPIRIC_BLOOD} 把「吸血持续 90 秒」拆成了两半：</p>
 *
 * <ul>
 *   <li><b>时长 + 是否生效</b> → {@link DiceGameMod#VAMPIRIC_BLOOD} 这条 MobEffect；</li>
 *   <li><b>HUD 上那一枚图标</b> → {@code RoleSeals} 里的 1 层「vampiric_blood」。</li>
 * </ul>
 *
 * <p>前半由原版 tick 自动管，后半没人管就会<b>永久留在卡上</b>（HUD 一直显示「有吸血」
 * 而实际已经不回血）。本类就是那条「效果没了 → 把层数清 0」的接线。</p>
 *
 * <h2>为什么到期和移除都要听</h2>
 *
 * <table border="1">
 *   <caption>两种消失路径</caption>
 *   <tr><th>事件</th><th>什么时候</th><th>为什么要听</th></tr>
 *   <tr><td>{@code MobEffectEvent.Expired}</td><td>时长自然走完</td>
 *       <td>正常路径（90 秒到点）</td></tr>
 *   <tr><td>{@code MobEffectEvent.Remove}</td><td>被主动移除：喝牛奶、{@code /effect clear}、
 *       死亡、换维度…</td><td>异常路径，不清就会留下「层数在、效果没了」的错位</td></tr>
 * </table>
 *
 * <p>两个事件都<b>不取消、不修改</b>，只做「层数归零 + 推包」，是纯观察者。</p>
 *
 * <h2>为什么 Expired 里要用 {@code server.execute} 延后</h2>
 *
 * <p>{@code Expired} 是「即将过期、<b>尚未移除</b>」的可取消事件
 * （见 {@code mobeffect/BuffHandlers#onMarkExpired} 的说明）。此刻效果还在身上，
 * 若直接在这里写层数，万一有别的监听器把事件 cancel 了（例如星斗场的
 * {@code ArenaFreeze#onEffectExpired} 会 cancel 并续期），层数就被错误清掉了。</p>
 *
 * <p>所以推迟到当前 tick 结束后再判一次：那时若效果真的没了才清层数 ——
 * 星斗场续期的情况会读到「效果还在」，层数保持不动，正是我们要的。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class VampiricBloodExpiry {

    private VampiricBloodExpiry() {
    }

    /**
     * 效果到期（时长走完）。
     *
     * <p>推迟到 tick 末尾再判：见类注释「为什么 Expired 里要用 server.execute 延后」。</p>
     */
    @SubscribeEvent
    public static void onExpired(MobEffectEvent.Expired event) {
        if (!isVampiricBlood(event.getEffectInstance())) {
            return;
        }
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        var server = player.getServer();
        if (server == null) {
            clearLayersIfEffectGone(player);
            return;
        }
        server.execute(() -> clearLayersIfEffectGone(player));
    }

    /**
     * 效果被主动移除（牛奶 / 净化 / 死亡 / 换维度等）。
     *
     * <p>{@code Remove} 在移除<b>之前</b>派发，所以这里也要推迟到 tick 末尾，
     * 理由与 {@link #onExpired} 相同。</p>
     */
    @SubscribeEvent
    public static void onRemoved(MobEffectEvent.Remove event) {
        if (!isVampiricBlood(event.getEffectInstance())) {
            return;
        }
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        var server = player.getServer();
        if (server == null) {
            clearLayersIfEffectGone(player);
            return;
        }
        server.execute(() -> clearLayersIfEffectGone(player));
    }

    /**
     * 效果确实不在了 → 把「吸血」印记层数清 0 并推包。
     *
     * <p>效果还在（被星斗场续期 / 被别的监听器 cancel 掉移除）时什么都不做 ——
     * 这是「宁可少清，不可误清」的方向：误清的后果是 HUD 提前消失但吸血仍生效，
     * 玩家只是看不见；误留的后果是 HUD 一直显示但吸血已失效，玩家会以为有效。</p>
     *
     * <p>⚠ 两种都只是显示层问题，<b>吸血的实际行为只由效果决定</b>
     * （{@link VampireSkillAdapter#hasVampiricBlood} 读的是效果）。
     * 所以这里做的是「让 HUD 追上真源」，不是「决定吸血何时停」。</p>
     */
    private static void clearLayersIfEffectGone(ServerPlayer player) {
        if (player == null) {
            return;
        }
        if (player.hasEffect(DiceGameMod.VAMPIRIC_BLOOD)) {
            return;   // 被续期了（星斗场），保持层数
        }
        if (RoleSeals.get(player, SealDef.VAMPIRIC_BLOOD.key()) <= 0) {
            return;   // 本来就没层数，不必白推一个包
        }
        RoleSeals.clear(player, SealDef.VAMPIRIC_BLOOD.key());
        ChipLayerSync.push(player);
        DiceGameMod.LOGGER.info("[吸血鬼] {} 的吸血印记已到期，层数清零",
                player.getName().getString());
    }

    /**
     * 这条效果实例是不是「吸血印记」。
     *
     * <p>{@code getEffect().value()} 取的是 {@code MobEffect} 本体，
     * 与 {@code DiceGameMod.VAMPIRIC_BLOOD.get()}（同为 {@code MobEffect}）比较；
     * 不能拿 {@code DeferredHolder} 直接比 —— 那是 {@code Holder}，不是效果本身。</p>
     */
    private static boolean isVampiricBlood(MobEffectInstance inst) {
        return inst != null && inst.getEffect().value() == DiceGameMod.VAMPIRIC_BLOOD.get();
    }
}
