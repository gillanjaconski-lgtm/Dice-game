package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.CombatCooldowns;
import com.besson.dice_game.combat.duel.ArenaEndEvent;
import com.besson.dice_game.combat.duel.ArenaPreStartEvent;
import com.besson.dice_game.data.RoleSeals;
import com.besson.dice_game.data.RoleState;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

/**
 * role_11 中华娘 · 潜能突破的「被攻击」事件接线。
 *
 * <h2>文案（{@code 角色升级文案.txt:150}）</h2>
 * <pre>
 * 潜能突破：被处于决斗冷却的目标攻击时，立刻重置该目标的决斗冷却。
 * </pre>
 *
 * <h2>方向（谁对谁的冷却）</h2>
 *
 * <p>{@link CombatCooldowns} 的键是 {@code (player, target)}，语义「player 对 target 的冷却」。
 * 文案的「目标」= 攻击者 B，「我」= 受害者 A（中华娘）。「被处于决斗冷却的目标攻击」=
 * <b>攻击者 B 正在冷却「B 对 A」</b> → {@code CombatCooldowns.isCooling(B, A)}。
 * 「重置该目标的决斗冷却」= {@code CombatCooldowns.skip(B, A)}。</p>
 *
 * <h2>触发点</h2>
 *
 * <p>{@code LivingDamageEvent.Pre}：伤害事件已发生，能拿到 {@code event.getSource().getEntity()}
 * 作为攻击者。<b>只要 Pre 触发就算「被攻击」</b>——即使随后被 {@code ArenaFreeze} /
 * {@code ChipLethalGuard} cancel，潜能的语义仍是「被攻击」这个事件，不是「实际扣血」。</p>
 *
 * <p>用 {@link EventPriority#LOWEST} 排在尽量靠后，避免与其它 cancel 类监听抢时序；
 * 本方法不修改伤害、不 cancel，只做冷却重置的副作用。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class ChineseGirlPassiveEvents {

    private ChineseGirlPassiveEvents() {
    }

    /**
     * 玩家 NBT：决斗开始时定格的「运功」层数（发起方）。
     *
     * <p>用户 2026-11-17 裁定「所有技能卡都不能在决斗中开启」后，决斗中运功层数不会再变
     * （主动只能在决斗外开），故改为<b>决斗开始时定格</b>，{@code computeDamage} 读这份快照。
     * 与「休养生息」同口径（后者决斗中本来也不变）。</p>
     */
    public static final String KEY_YUNGONG_SNAPSHOT = "dice_game_cg_yungong";

    /**
     * 决斗开始（发起方是中华娘）时，把当前「运功」层数定格进 NBT，供本场伤害加成使用。
     *
     * <p>只定格<b>发起方</b>（{@code event.player()}）——「运功：决斗造成的最终伤害额外 +10%×层数」
     * 说的是自身发起造成的那份伤害。守方是中华娘不需要（它不打自己发起的这一场）。</p>
     */
    @SubscribeEvent
    public static void onArenaPreStart(ArenaPreStartEvent event) {
        snapshotYungong(event.player());
        if (event.target() instanceof ServerPlayer tp) {
            snapshotYungong(tp);
        }
    }

    private static void snapshotYungong(ServerPlayer sp) {
        if (sp != null && ChineseGirlSkillAdapter.isChineseGirl(sp)) {
            int yg = RoleSeals.get(sp, RoleSeals.KEY_YUNGONG);
            sp.getPersistentData().putInt(KEY_YUNGONG_SNAPSHOT, yg);
            DiceGameMod.LOGGER.debug("[中华娘] {} 决斗开始定格运功层数={}", sp.getName().getString(), yg);
        }
    }

    @SubscribeEvent
    public static void onArenaEnd(ArenaEndEvent event) {
        if (event.player() != null) {
            event.player().getPersistentData().remove(KEY_YUNGONG_SNAPSHOT);
        }
        if (event.target() instanceof ServerPlayer tp) {
            tp.getPersistentData().remove(KEY_YUNGONG_SNAPSHOT);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDamagePre(LivingDamageEvent.Pre event) {
        if (!(event.getEntity() instanceof ServerPlayer victim)) {
            return;
        }
        // 受害者必须是已突破潜能的中华娘
        if (!ChineseGirlSkillAdapter.isChineseGirl(victim) || !RoleState.potential(victim)) {
            return;
        }
        Entity attacker = event.getSource().getEntity();
        if (!(attacker instanceof ServerPlayer atk) || atk == victim) {
            return;
        }
        // 攻击者 B 正对受害者 A 处于决斗冷却 → 重置 B 对 A 的冷却
        if (CombatCooldowns.isCooling(atk.getUUID(), victim.getUUID())) {
            CombatCooldowns.skip(atk.getUUID(), victim.getUUID());
            DiceGameMod.LOGGER.info("[中华娘] {} 潜能触发：被冷却中目标 {} 攻击，重置其对自身的决斗冷却",
                    victim.getName().getString(), atk.getName().getString());
        }
    }
}
