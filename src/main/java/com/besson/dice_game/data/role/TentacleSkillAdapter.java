package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.EffectCards;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.RoleState;
import com.besson.dice_game.mob.TentacleEntity;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * role_27 魔物触手：三层技能实装（2026-11-19，从零实装，最后一个角色）。
 *
 * <h2>文案（{@code 角色升级文案.txt} / lang role_27，以文案为准）</h2>
 * <pre>
 * 主动：选择视线 8 格内方块召唤生物「触手」，
 *       并使「触手」24 格范围内生物获得 60s「缓慢2」。
 * 被动：造成星斗伤害时，对目标施加一层标记。
 * 潜能突破：自身造成的星斗伤害额外增加等同于目标标记层数的伤害。
 * 「触手」：20 生命，每 10 秒对自身平面 3 格内目标索敌一次，
 *           对自身平面 3 格内生物造成无视方块阻挡的 2 伤害。自身收到的金币会直接转移至玩家。
 * </pre>
 *
 * <h2>三层各接在哪</h2>
 * <table border="1">
 *   <caption>本类 + ArenaDamage</caption>
 *   <tr><th>层</th><th>效果</th><th>落点</th></tr>
 *   <tr><td>主动</td><td>视线 8 格方块召唤触手 + 触手 24 格内生物 60s 缓慢2</td>
 *       <td>本类 {@link #onActive}</td></tr>
 *   <tr><td>被动</td><td>造成星斗伤害时对目标施 1 层标记</td>
 *       <td>{@code ArenaDamage.apply} 内 {@link #onStarlightDamage}（source=触手/玩家归因）</td></tr>
 *   <tr><td>潜能</td><td>星斗伤害额外 + 目标标记层数</td>
 *       <td>{@code ArenaDamage.apply} 前 {@link #potentialBonusFor} 读取快照并加到 dmg</td></tr>
 * </table>
 *
 * <h2>「缓慢2」的 amplifier</h2>
 * <p>项目惯例：文案「缓慢2」= {@link MobEffects#MOVEMENT_SLOWDOWN} 的 <b>amplifier 1</b>（等级 II）。
 *
 * <h2>被动 / 潜能归因口径</h2>
 * <p>ArenaDamage.apply 是星斗伤害唯一出口。触手生物造成的 2 点伤害走 apply 时，source 传的是
 * <b>召唤者玩家</b>（见 {@code TentacleEntity#doSearchAndDamage}），所以
 * {@code source instanceof ServerPlayer && roleIndex == 27} 这一条同时覆盖「玩家自己打」和「触手打」
 * 两种来源 —— 符合文案「自身造成的星斗伤害」。非 role_27 的玩家不受任何影响（钩子内先判角色）。
 */
public final class TentacleSkillAdapter implements RoleSkill {

    /** role_27 魔物触手在 {@code RoleState.roleIndex} 里的编号（1 起算）。 */
    public static final int ROLE_TENTACLE = 27;

    /** 主动召唤视线距离：8 格。 */
    public static final double SUMMON_RANGE = 8.0D;

    /** 缓慢作用半径（以触手为中心）：24 格。 */
    public static final double SLOW_RADIUS = 24.0D;

    /** 缓慢持续：60 秒。 */
    public static final int SLOW_SECONDS = 60;

    /** 缓慢2 = amplifier 1（等级 II）。 */
    public static final int SLOW_AMPLIFIER = 1;

    // ------------------------------------------------------------------
    // 主动
    // ------------------------------------------------------------------

    @Override
    public boolean onActive(ServerPlayer player) {
        if (player == null || !(player.level() instanceof ServerLevel level)) {
            return false;
        }
        // ① 视线落点（8 格内方块；未命中方块则取最远点）。
        Vec3 hit = EffectCards.eyeLook(player, SUMMON_RANGE);
        // ② 在落点生成触手。落点取命中方块的上表面中心（避免卡方块里）。
        BlockPos base = BlockPos.containing(hit.x, hit.y, hit.z);
        // 向上找一步到可站立位置（简单兜底：若落在实心方块内，抬高 1 格）。
        if (!level.getBlockState(base).getCollisionShape(level, base).isEmpty()) {
            base = base.above();
        }
        TentacleEntity tentacle = DiceGameMod.TENTACLE.get().create(level);
        if (tentacle == null) {
            return false;
        }
        tentacle.moveTo(base.getX() + 0.5D, base.getY(), base.getZ() + 0.5D,
                player.getYRot(), 0.0F);
        // 完整检查新 0.9×2.0 碰撞体；低顶或受阻时取消，不施加缓慢、不派发施法事件、不扣冷却。
        if (!level.noCollision(tentacle)) {
            com.besson.dice_game.util.Notify.to(player, "notice.dice_game.tentacle_no_space", 0xFFFF7A7A);
            return false;
        }
        tentacle.setOwner(player.getUUID());
        if (!level.addFreshEntity(tentacle)) {
            return false;
        }

        // ③ 触手 24 格内所有生物获得 60s 缓慢2（含玩家，排除触手自身）。
        double r = SLOW_RADIUS;
        int affected = 0;
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class,
                tentacle.getBoundingBox().inflate(r),
                e -> e != tentacle && e != player && e.isAlive() && !e.isRemoved()
                        && e.distanceToSqr(tentacle) <= r * r)) {
            e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN,
                    SLOW_SECONDS * 20, SLOW_AMPLIFIER, false, true, true));
            affected++;
        }

        // 筹码「释放技能」阶段——排在 startCooldown 之前（潮涌引擎要减刚挂上的冷却）。
        // 触手的索敌伤害是后续 tick 才发生的，这里只在「召唤成功、技能启动」那一刻加一次。
        ChipEngine.dispatchSkillCast(player, null);

        // ④ 冷却：Skills.cooldownOf(27)。
        int cd = Math.max(1, Skills.cooldownOf(ROLE_TENTACLE));
        RoleSkills.startCooldown(player, cd * 20, cd * 20);

        DiceGameMod.LOGGER.info("[魔物触手] {} 主动：召唤触手于 {}，{} 个生物获缓慢II {}s（冷却 {}s）",
                player.getName().getString(), base, affected, SLOW_SECONDS, cd);
        return true;
    }

    // ------------------------------------------------------------------
    // 被动：造成星斗伤害时对目标施加一层标记（由 ArenaDamage 调用）
    // ------------------------------------------------------------------

    /**
     * 被动：source 是魔物触手（玩家或触手召唤者归因到玩家）时，对目标施加一层标记。
     *
     * <p>由 {@code ArenaDamage.apply} 在造成伤害后调用。<b>只对实际造成伤害（applied>0）生效</b>，
     * 打黄心（0 变化）不给标记。</p>
     */
    public static void onStarlightDamage(ServerPlayer source, LivingEntity target) {
        if (!isTentacle(source)) {
            return;
        }
        com.besson.dice_game.mobeffect.Marks.add(source, target, 1);
    }

    // ------------------------------------------------------------------
    // 潜能：星斗伤害额外 + 目标标记层数
    // ------------------------------------------------------------------

    /**
     * 潜能增伤：source 是魔物触手且已突破潜能时，返回「目标当前标记层数」作为额外伤害。
     *
     * <p><b>必须在 {@code ArenaDamage.apply} 内、施测（施加本次伤害）之前调用</b>，
     * 读取的是「本次伤害前」的快照层数，避免把本击被动新加的标记算进去。
     * 未突破返回 0（潜能未解锁不加）。</p>
     */
    public static int potentialBonusFor(ServerPlayer source, LivingEntity target) {
        if (!isTentacle(source) || !RoleState.potential(source)) {
            return 0;
        }
        return com.besson.dice_game.mobeffect.Marks.layers(target);
    }

    // ------------------------------------------------------------------
    // 辅助
    // ------------------------------------------------------------------

    /** 这个玩家当前装备的是不是魔物触手（role_27）。 */
    public static boolean isTentacle(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_TENTACLE;
    }
}
