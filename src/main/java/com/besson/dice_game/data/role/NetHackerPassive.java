package com.besson.dice_game.data.role;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.EffectCards;
import com.besson.dice_game.data.RoleState;
import com.besson.dice_game.util.GameClock;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * role_18 网络骇客 · 被动：90s 未受到「有来源」伤害后，获得随机战斗牌 + 抗性 I + 力量 I（90s，可循环）。
 *
 * <h2>文案（{@code 角色升级文案.txt:179}）</h2>
 * <pre>
 * 被动：90s内未受到有来源伤害后获得一张随机战斗牌，90s抗性提升1和力量1。
 * </pre>
 *
 * <h2>行为（用户确认）</h2>
 * <ul>
 *   <li><b>登录 + 装备此技能卡时</b>：挂上 90s 倒计时（{@link #ARMED_UNTIL}）。</li>
 *   <li>连续 90s 未受到<b>有来源</b>伤害 → 触发：随机战斗牌 + 抗性 I（amp 0）+ 力量 I（amp 0），
 *       均 90s，并<b>立即重新挂 90s</b>（可循环）。</li>
 *   <li>倒计时期间受到<b>有来源</b>伤害 → 重置计时（重新挂 90s）。</li>
 *   <li>buff 持续期间再次触发 → 刷新时长、不叠层（MobEffectInstance 同 amp addEffect 会刷新时长）。</li>
 * </ul>
 *
 * <p><b>「有来源伤害」判定</b>：{@code DamageSource.getEntity() != null}
 * （环境伤害——摔落 / 岩浆 / 虚空——没有 entity，不算）。</p>
 *
 * <h2>★ 计时为什么自建</h2>
 * <p>没有通用 per-player「到期触发 + 重挂」计时器：{@code Sessions.ofTicks} 语义是「到期即删」，
 * 不适合「到期触发 + 重新挂」。故自建 {@link #ARMED_UNTIL}（UUID → 下次触发 tick），
 * 搭 {@code ServerTickEvent.Post} 每 tick 比较（空表零开销）。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class NetHackerPassive {

    /** 未受伤 90s = 1800 tick 触发一次。 */
    public static final long IDLE_TICKS = 90L * 20L;

    /** 触发后给的抗性 / 力量持续时间（秒）。文案「90s抗性提升1和力量1」。 */
    public static final int BUFF_SECONDS = 90;

    /** 抗性提升 I 的 amplifier（界面显示「抗性 I」= amplifier 0）。 */
    public static final int RESISTANCE_AMPLIFIER = 0;
    /** 力量 I 的 amplifier（界面显示「力量 I」= amplifier 0，+3 攻击力）。 */
    public static final int STRENGTH_AMPLIFIER = 0;

    /** 下次触发的 tick（UUID → tick）。空表即无人在计时（零开销）。 */
    private static final Map<UUID, Long> ARMED_UNTIL = new HashMap<>();

    private NetHackerPassive() {
    }

    /** 给某玩家挂 90s 倒计时（仅当它装的是 role_18）。 */
    public static void arm(ServerPlayer player) {
        if (player == null || !NetHackerSkillAdapter.isNetHacker(player)) {
            return;
        }
        ARMED_UNTIL.put(player.getUUID(), GameClock.now() + IDLE_TICKS);
    }

    /** 清掉某玩家的倒计时（下线 / 卸卡）。 */
    public static void disarm(UUID uuid) {
        if (uuid != null) {
            ARMED_UNTIL.remove(uuid);
        }
    }

    /** 登录：装了 role_18 就挂上倒计时。 */
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            arm(sp);
        }
    }

    /** 重生：重新挂（重生相当于一次「健康重启」）。 */
    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            arm(sp);
        }
    }

    /** 下线：清掉计时，避免 UUID 残留在表里。 */
    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        disarm(event.getEntity().getUUID());
    }

    /** 停服：清空所有被动倒计时，避免跨存档残留。 */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        ARMED_UNTIL.clear();
    }

    /**
     * 受到「有来源」伤害 → 重置计时（重新挂 90s）。
     *
     * <p>用 {@code LivingDamageEvent.Post}（血量已扣完）。只认 {@code getEntity() != null}
     * 的有来源伤害；环境伤害（摔落 / 岩浆 / 虚空）不重置。</p>
     */
    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer sp)) {
            return;
        }
        if (!NetHackerSkillAdapter.isNetHacker(sp)) {
            return;
        }
        var src = event.getSource();
        if (src.getEntity() == null) {
            return;   // 环境伤害 / 无来源：不重置
        }
        // 有来源伤害：重置计时（重新挂 90s）
        ARMED_UNTIL.put(sp.getUUID(), GameClock.now() + IDLE_TICKS);
    }

    /** 每 tick 检查：到点即触发。 */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (ARMED_UNTIL.isEmpty()) {
            return;
        }
        long now = GameClock.now();
        var server = event.getServer();
        var it = ARMED_UNTIL.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            if (now < e.getValue()) {
                continue;
            }
            ServerPlayer sp = server.getPlayerList().getPlayer(e.getKey());
            if (sp == null || !sp.isAlive() || sp.isRemoved() || !NetHackerSkillAdapter.isNetHacker(sp)) {
                // 下线 / 已死 / 已卸卡：清掉计时
                it.remove();
                continue;
            }
            // 触发
            trigger(sp);
            // 立即重挂 90s（可循环）
            e.setValue(now + IDLE_TICKS);
        }
    }

    /** 触发一次被动：随机战斗牌 + 抗性 I + 力量 I（90s）。 */
    private static void trigger(ServerPlayer sp) {
        EffectCards.giveRandomCard(sp);
        int ticks = BUFF_SECONDS * 20;
        sp.addEffect(new MobEffectInstance(
                MobEffects.DAMAGE_RESISTANCE, ticks, RESISTANCE_AMPLIFIER, false, true, true));
        sp.addEffect(new MobEffectInstance(
                MobEffects.DAMAGE_BOOST, ticks, STRENGTH_AMPLIFIER, false, true, true));
        // ★ 用户要求：被动触发不再给玩家播任何字幕/提示（NoticePayload 客户端一行播报已删除），
        //   只保留数值 + 冷却/重挂逻辑与日志。
        DiceGameMod.LOGGER.info("[技能] 网络骇客 {} 被动触发：随机战斗牌 + 抗性 I + 力量 I（{}s）",
                sp.getName().getString(), BUFF_SECONDS);
    }

}
