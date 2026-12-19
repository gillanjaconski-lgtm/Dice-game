package com.besson.dice_game.data.role;

import java.util.List;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.combat.TargetRule;
import com.besson.dice_game.combat.TargetScopes;
import com.besson.dice_game.combat.TargetSessions;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.RoleState;
import com.besson.dice_game.net.NoticePayload;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Monster;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * role_10 史莱姆：三层技能全实装（2026-11-17）。
 *
 * <h2>文案（{@code 角色升级文案.txt:163-166}，<b>以此为准</b>）</h2>
 *
 * <pre>
 * 史莱姆：
 * 主动：选择任意玩家，使其恢复6生命。若生命已满，则改为获得6疗愈层数。
 * 被动：自身受到伤害时获得一层疗愈。
 * 潜能突破：被动改为自身受到伤害时使平面9米内其他玩家获得一层疗愈。
 * </pre>
 *
 * <h2>三层拆解 · 落点</h2>
 * <table border="1">
 *   <caption>技能层与实现</caption>
 *   <tr><th>层</th><th>效果</th><th>实现落点</th></tr>
 *   <tr><td>主动</td><td>选任意玩家 → 恢复 6 生命；满血 → 给 6 疗愈层数</td>
 *       <td>{@link #onActive} → {@link TargetSessions#request} → {@link #apply}</td></tr>
 *   <tr><td>被动</td><td>自身受伤 → 得 1 层疗愈（决斗中战后补发）+ 星斗场受伤主动冷却 -30s</td>
 *       <td>{@link SlimePassiveEvents#onDamaged}（{@code LivingDamageEvent.Post}，LOWEST）</td></tr>
 *   <tr><td>潜能</td><td>主动取消范围限制（{@link TargetRule#unlimited}）+ 目标 4 米内所有敌对生物获得缓慢 II（30s）</td>
 *       <td>{@link #onActive} 与 {@link #apply} → {@link #applyPotentialSlow}</td></tr>
 * </table>
 *
 * <p><b>冷却</b>：文案 L47「技能卡主动技能默认冷却 120s」，史莱姆不在例外名单
 * （枪匠 / 老板娘 90s、清扫机器人 150s）→ {@link Skills#cooldownOf}(10) = <b>120s</b>。</p>
 *
 * <h2>主动：「选择任意玩家」的距离与是否含自己</h2>
 *
 * <p><b>含自己</b>：文案「选择任意玩家」，字面含自己；与仓鼠球（role_05）同款用
 * {@link TargetSessions#KIND_PLAYER_SELF}，单人游戏里也能把技能用在自己身上。</p>
 *
 * <p><b>距离</b>：未突破主动保持同维 64 米；突破主动使用显式无限玩家规则，允许跨维度。
 * 潜能的 9 米被动范围独立保持。</p>
 *
 * <h2>主动：「恢复 6 生命」与「满血改给 6 疗愈」</h2>
 *
 * <ul>
 *   <li><b>满血判定</b>：用 {@link NunSkillAdapter#isFullHp}（决斗中读 {@code ArenaStats} 虚拟快照，
 *       非决斗读实体血量，带浮点容差），与修女同一口径，避免判定漂移。</li>
 *   <li><b>满血</b>：{@code LayerStore.add(target, HEAL, 6)}。</li>
 *   <li><b>不满血</b>：{@link PandaSkillAdapter#healSafe}（优先 {@code heal()} 走正常事件链，
 *       决斗中 {@code heal} 被 {@code DuelHealGate}/{@code ArenaFreeze} 拦截时用 {@code setHealth} 兜底）。</li>
 * </ul>
 *
 * <h2>被动与 {@code LayerMechanics.onHurtPost} 的顺序</h2>
 *
 * <p>基础机制 {@code LayerMechanics.onHurtPost}（疗愈减半转回血）跑在 {@code LivingDamageEvent.Post}
 * 的默认优先级（NORMAL）。史莱姆的「受伤 +1 疗愈」挂在 {@link SlimePassiveEvents}，
 * 用 {@code EventPriority.LOWEST}，<b>排在减半之后</b>，理由：</p>
 * <ol>
 *   <li>减半只作用于「受伤前已存在的层数」，本 tick 新加的这 1 层不该被当成本次伤害的一部分被削掉
 *       （若先加再减半，1 层会被削成 floor(1/2)=0，玩家永远拿不到那 1 层）。</li>
 *   <li>「受伤时获得」是受伤的<b>结果</b>，在一次伤害结算完整结束之后再发放，语义最直观。</li>
 * </ol>
 * <p>⚠ 这也是唯一能拿到 1 层的顺序：先减半（旧层数 3→1），再加 1（→2）。若顺序反过来，
 * 1 层当场被判 0 层清掉。</p>
 */
public final class SlimeSkillAdapter implements RoleSkill {

    /** 史莱姆在 {@code RoleCards.NAMES} 里的编号（<b>1 起算</b>）。 */
    public static final int ROLE_SLIME = 10;

    /** 主动回复的生命量 / 满血时改给的疗愈层数（文案「6 生命」「6 疗愈层数」）。 */
    public static final float HEAL_AMOUNT = 6.0F;
    public static final int HEAL_LAYERS_ON_FULL = 6;

    /** 潜能：主动命中目标后，使目标 4 米内所有敌对生物获得缓慢 II（30s = 600 tick, amplifier = 1）。 */
    public static final double POTENTIAL_SLOW_RADIUS = 4.0D;
    public static final int POTENTIAL_SLOW_TICKS = 600;
    public static final int POTENTIAL_SLOW_AMPLIFIER = 1;

    /**
     * 主动的选目标半径（米）——<b>仅未突破潜能时</b>生效。
     *
     * <p>★ 2026-11-23 用户要求：主动「选择任意玩家」在<b>未突破潜能</b>时限制为「64 米内玩家」，
     * <b>潜能突破后不再有范围限制</b>（全服在线玩家 + 跨维度，与原实装一致）。</p>
     */
    public static final double ACTIVE_RANGE_METERS = 64.0D;
    @Override
    public boolean onActive(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        TargetRule rule = RoleState.potential(player)
                ? TargetRule.unlimited(TargetSessions.KIND_PLAYER_SELF, SlimeSkillAdapter::eligibleNow)
                : TargetRule.finite(ACTIVE_RANGE_METERS * ACTIVE_RANGE_METERS,
                        TargetSessions.KIND_PLAYER_SELF, false, (sp, target) -> true);
        if (TargetScopes.collect(player, rule).isEmpty()) {
            PacketDistributor.sendToPlayer(player, NoticePayload.key(
                    "notice.dice_game.no_target", 0xFFFF7A7A));
            return true;
        }
        TargetSessions.request(player, com.besson.dice_game.data.Lang.t("text.dice_game.pick_target.slime"),
                rule, "role:" + ROLE_SLIME, (caster, target) -> apply(caster, target));
        return true;
    }

    /** 突破资格若在选择期间失效，确认时仍须满足未突破的同维 64 米范围。 */
    private static boolean eligibleNow(ServerPlayer requester, LivingEntity target) {
        return RoleState.potential(requester)
                || (requester.level() == target.level()
                    && requester.distanceToSqr(target) <= ACTIVE_RANGE_METERS * ACTIVE_RANGE_METERS);
    }

    /**
     * 选完目标的结算（异步回调）。满血 → 给 6 疗愈；不满血 → 恢复 6 生命；最后写冷却。
     *
     * <p>冷却只在<b>真正结算之后</b>才写（§162）：选目标被取消 / 超时 → 回调不触发 → 不写冷却。</p>
     */
    private static void apply(ServerPlayer owner, LivingEntity targetEntity) {
        if (owner == null || targetEntity == null || !targetEntity.isAlive()) {
            return;
        }
        // 文案「选择任意玩家」——目标是玩家。KIND_PLAYER_SELF 已过滤，这里再兜一次。
        if (!(targetEntity instanceof ServerPlayer target)) {
            return;
        }

        // ① 满血 → 6 疗愈层数；不满血 → 恢复 6 生命（决斗中 heal 被拦用 setHealth 兜底）。
        boolean full = NunSkillAdapter.isFullHp(target);
        if (full) {
            LayerStore.add(target, LayerKind.HEAL, HEAL_LAYERS_ON_FULL);
        } else {
            PandaSkillAdapter.healSafe(target, HEAL_AMOUNT);
        }
        // 层数 / 治疗可能变了 → 推给目标客户端刷新 HUD。
        com.besson.dice_game.chip.layer.ChipLayerSync.push(target);

        // 潜能突破：额外使目标 4 米内的所有敌对生物获得缓慢 II（30s = 600 tick, amplifier = 1）。
        int slowedHostiles = RoleState.potential(owner) ? applyPotentialSlow(target) : 0;

        // ② 筹码 S2「释放技能」阶段（排 startCooldown 之前）。
        ChipEngine.dispatchSkillCast(owner, null);

        // ③ 写主动冷却（默认 120s）。
        int cd = Math.max(1, Skills.cooldownOf(ROLE_SLIME));
        RoleSkills.startCooldown(owner, cd * 20, cd * 20);

        String detail = full
                ? "生命已满 → 获得 " + HEAL_LAYERS_ON_FULL + " 层疗愈"
                : "恢复 " + (int) HEAL_AMOUNT + " 生命";
        DiceGameMod.LOGGER.info("[技能] 史莱姆 {} 对 {}：{}（潜能缓慢敌对 {} 只，冷却 {}s）",
                owner.getName().getString(), target.getName().getString(), detail, slowedHostiles, cd);
    }

    /**
     * 潜能突破附加效果：使目标空间距离 4 米内的所有敌对生物（{@link Monster} 或 {@link Enemy}）
     * 获得缓慢 II（600 tick = 30s，amplifier = 1）。
     */
    private static int applyPotentialSlow(LivingEntity target) {
        if (target == null || !target.isAlive() || target.isRemoved()) {
            return 0;
        }
        double maxDistSqr = POTENTIAL_SLOW_RADIUS * POTENTIAL_SLOW_RADIUS;
        List<LivingEntity> hostiles = target.level().getEntitiesOfClass(
                LivingEntity.class,
                target.getBoundingBox().inflate(POTENTIAL_SLOW_RADIUS),
                e -> e.isAlive()
                        && !e.isRemoved()
                        && (e instanceof Monster || e instanceof Enemy)
                        && e.distanceToSqr(target) <= maxDistSqr);
        for (LivingEntity hostile : hostiles) {
            hostile.addEffect(new MobEffectInstance(
                    MobEffects.MOVEMENT_SLOWDOWN,
                    POTENTIAL_SLOW_TICKS,
                    POTENTIAL_SLOW_AMPLIFIER));
        }
        return hostiles.size();
    }

    /** 这个玩家当前装备的是不是史莱姆（role_10）的技能卡。 */
    public static boolean isSlime(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_SLIME;
    }
}
