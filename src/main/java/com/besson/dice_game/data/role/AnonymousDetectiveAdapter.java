package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.combat.ArenaDamage;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.combat.TargetRule;
import com.besson.dice_game.combat.TargetScopes;
import com.besson.dice_game.combat.TargetSessions;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.data.RoleState;
import com.besson.dice_game.event.TileEvents;
import com.besson.dice_game.mobeffect.Bounty;
import com.besson.dice_game.mobeffect.Marks;
import com.besson.dice_game.net.NoticePayload;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * role_25 匿行侦探：三层技能实装（2026-11-19）。
 *
 * <h2>文案（{@code 用户素材文件\星光竞技场材质记录\角色卡\角色升级文案.txt} 匿行侦探段 + lang role_25）</h2>
 *
 * <pre>
 * 匿行侦探：
 * 主动：选择任意目标施加一层标记和90s"悬赏"，之后获得该目标标记层数*2的金币。
 * 被动：进入星斗场时，若目标持有标记buff，则此次战斗攻击力+3。使用星斗伤害击杀持有悬赏的目标时触发事件"标记调查"。
 * 潜能突破：事件"标记调查"对所有玩家生效。
 * </pre>
 *
 * <h2>三层拆解 · 落点</h2>
 * <table border="1">
 *   <caption>技能层与实现</caption>
 *   <tr><th>层</th><th>效果</th><th>实现落点</th></tr>
 *   <tr><td>主动</td><td>无视距离选任意目标 → +1 标记 + 90s 悬赏 → 金币 = 目标标记层数 × 2</td>
 *       <td>{@link #onActive} → {@link TargetSessions#request} → {@link #onTargetChosen}</td></tr>
 *   <tr><td>被动①</td><td>进入决斗时对手持标记 → 本次战斗攻击力 +3（仅决斗内）</td>
 *       <td>{@link AnonymousDetectivePassiveEvents}（ArenaStartEvent 写 NBT 定格）
 *           + {@code ArenaBattle#computeDamage} 读 {@link #KEY_ATK}</td></tr>
 *   <tr><td>被动②</td><td>用星斗伤害击杀持悬赏目标 → 触发「标记调查」事件</td>
 *       <td>{@link #onStarlightKill}（由 {@link ArenaDamage#apply} 击杀回调）
 *           → {@link TileEvents#triggerSecretInvestForKill}</td></tr>
 *   <tr><td>潜能</td><td>「标记调查」对所有玩家生效</td>
 *       <td>{@link TileEvents#secretInvest} 的 {@code potential} 分支</td></tr>
 * </table>
 *
 * <h2>主动选目标</h2>
 * <p>统一无限范围，{@link TargetSessions#KIND_ANY} 允许玩家和生物、排除自己。
 * 本维模拟距离活体、跨维已加载悬赏目标和全部在线玩家由公共服务合并并实时复验。</p>
 *
 * <h2>★ 被动① 的「+3 攻击力」落点</h2>
 *
 * <p>照抄售货员「千金坠」{@code dice_game_salesman_atk} / 女王被动 {@code dice_game_queen_atk}
 * 的成熟机制：<b>进场时把 +3 写进 persistentData，{@code ArenaBattle#computeDamage}
 * 每轮结算时实时读一次累进 {@code st.atkAtk}</b>。理由：{@code ArenaStats.capture} 在
 * {@code ArenaStartEvent} <b>之前</b>执行，进场快照读不到这里挂的值；而 computeDamage
 * 是每轮实时读 NBT，进场定格后本场每轮都吃到，且不污染实体 ATTACK_DAMAGE（决斗外不常驻，
 * 符合「此次战斗攻击力+3」）。{@link com.besson.dice_game.data.role.QueenPassiveEvents}
 * 的注释写得很清楚，完全同构。</p>
 *
 * <p><b>方向</b>：用户口径「目标 = 决斗对手，主动先给对手上标记，进决斗吃加成」。
 * 按「匿行侦探作为<b>攻方发起</b>决斗时，对手持标记 → 攻方 +3」。见
 * {@link AnonymousDetectivePassiveEvents#onArenaStart}：只处理 {@code event.player()}
 * （发起方 = 攻方），守方 {@code event.target()} 持 {@code Marks.layers > 0} 才给 +3。</p>
 *
 * <h2>★ 被动② 的触发口径</h2>
 *
 * <p>{@link ArenaDamage#apply} 是星斗伤害的唯一出口，击杀回调
 * {@link #onStarlightKill} 在 {@code hurt()} 之后 {@code !target.isAlive()} 时触发。
 * 只处理「击杀者是匿行侦探 + 目标持 {@link Bounty#has 悬赏}」的情况 → 调
 * {@link TileEvents#triggerSecretInvestForKill} 触发「标记调查」（{@code SECRET_INVEST}）。
 * 普通只对匿行侦探自己生效；潜能时 {@link TileEvents#secretInvest} 走「对所有玩家」分支。</p>
 */
public final class AnonymousDetectiveAdapter implements RoleSkill {

    /** 文案编号 role_25（{@code RoleState.roleIndex} 1 起算）。 */
    public static final int ROLE_ANONYMOUS_DETECTIVE = 25;

    /** 悬赏持续秒数（文案「90s 悬赏」）。 */
    public static final int BOUNTY_SECONDS = 90;

    /**
     * 玩家 NBT：本场决斗被动① 定格的攻击力加成（computeDamage 实时读）。
     *
     * <p>与售货员 {@code dice_game_salesman_atk}、女王 {@code dice_game_queen_atk} 同一机制：
     * 进场写入、computeDamage 每轮累进 {@code st.atkAtk}、决斗结束清键。</p>
     */
    public static final String KEY_ATK = "dice_game_detective_atk";

    /** 被动①：对手持标记时本次战斗攻击力 +3。 */
    public static final int PASSIVE_ATK_BONUS = 3;

    @Override
    public boolean onActive(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        TargetRule rule = TargetRule.unlimited(TargetSessions.KIND_ANY, (sp, target) -> true);
        if (TargetScopes.collect(player, rule).isEmpty()) {
            PacketDistributor.sendToPlayer(player, NoticePayload.key(
                    "notice.dice_game.no_target", 0xFFFF7A7A));
            return true;   // 已实装但条件不满足：不扣冷却
        }
        TargetSessions.request(player, com.besson.dice_game.data.Lang.t("text.dice_game.pick_target.anonymous_detective"),
                rule, "role:" + ROLE_ANONYMOUS_DETECTIVE, (caster, target) -> onTargetChosen(caster, target));
        return true;
    }

    /**
     * 选中目标后的结算（异步回调）：
     * ① +1 标记 → ② 90s 悬赏 → ③ 读（施加后）标记层数 × 2 给金币 → ④ 冷却。
     */
    private static void onTargetChosen(ServerPlayer caster, LivingEntity target) {
        if (caster == null || target == null || !target.isAlive() || target.isRemoved()) {
            return;
        }
        // ① +1 层标记（Marks.add 返回叠加后的总层数，但文案要的是「该目标当前标记层数」，
        //    施加后再读一次 Marks.layers 更直观、与文案「之后获得该目标标记层数*2」一致）。
        Marks.add(caster, target, 1);
        // ② 90 秒悬赏（Bounty.apply 参数是秒，内部 ×20 转 tick）。
        Bounty.apply(target, BOUNTY_SECONDS);
        // ③ 金币 = 施加后目标当前标记层数 × 2。
        int layers = Marks.layers(target);
        int base = Math.max(0, layers * 2);
        // 任务 B：技能产币入口——「技能获取的金币享受赏金加成」未解锁时原额发放。
        int coins = com.besson.dice_game.data.BountyFormula.skillCoinsEnabled(caster)
                ? com.besson.dice_game.data.BountyFormula.apply(caster, base) : base;
        if (coins > 0) {
            Coins.add(caster, coins);
        }
        // 筹码「释放技能」阶段——排在 startCooldown 之前（潮涌引擎要减刚挂上的冷却）。
        // 主动有明确单体目标，target 传选中者（与枪匠/垃圾桶同口径）。
        ChipEngine.dispatchSkillCast(caster, target);

        // ④ 主动冷却（role_25 = 120s）。
        int cd = Math.max(1, Skills.cooldownOf(ROLE_ANONYMOUS_DETECTIVE));
        RoleSkills.startCooldown(caster, cd * 20, cd * 20);

        DiceGameMod.LOGGER.info(
                "[技能] 匿行侦探 {} 主动：目标 {} +1 标记 + {}s 悬赏，标记 {} 层 → +{} 金币（冷却 {}s）",
                caster.getName().getString(), target.getName().getString(), BOUNTY_SECONDS,
                layers, coins, cd);
    }

    // ------------------------------------------------------------------
    // 被动①：进场定格 +3（读取点 ArenaBattle#computeDamage）
    // ------------------------------------------------------------------

    /**
     * 被动① 的攻击力加成读取点（由 {@code ArenaBattle#computeDamage} 的 applyChipBuffs 调用）。
     *
     * <p>只认「本人是匿行侦探」的键，防别的卡复制带上该键时泄露加成。</p>
     */
    public static int passiveAtkBonus(ServerPlayer player) {
        if (!isAnonymousDetective(player)) {
            return 0;
        }
        return player.getPersistentData().getInt(KEY_ATK);
    }

    // ------------------------------------------------------------------
    // 被动②：星斗击杀持悬赏目标 → 触发「标记调查」（由 ArenaDamage#apply 回调）
    // ------------------------------------------------------------------

    /**
     * 星斗伤害击杀回调 —— <b>由 {@link ArenaDamage#apply} 在 {@code hurt()} 之后调用</b>。
     *
     * <p>只处理「击杀者是匿行侦探 + 目标持悬赏」：触发「标记调查」事件（{@code SECRET_INVEST}）。
     * 普通只对自己生效；潜能时 {@link TileEvents#secretInvest} 走「对所有玩家」分支。</p>
     *
     * <p>⚠ 击杀时决斗可能已结束（{@code hurt} 内同步触发 end），所以这里<b>不需要</b>
     * wasDueling 判据——文案是「使用星斗伤害击杀持有悬赏的目标」，不限是否在决斗内
     * （追击/效果牌造成的星斗伤害也算）。</p>
     *
     * <p>⚠ <b>「目标持悬赏」的判定必须由调用方在 hurt() 之前取快照</b>，因为悬赏
     * MobEffect 在 {@code die()} 内部会被清空——{@code ArenaDamage#apply} 已用
     * {@code hadBounty} 快照把好关，只有为真时才回调本方法。故这里不再重复判
     * {@link Bounty#has}（此刻效果已被清，重判会漏）。</p>
     *
     * @param killer 造成星斗伤害的玩家（非 null）
     * @param dead   被击杀的目标（击杀前持悬赏，由 ArenaDamage 保证）
     */
    public static void onStarlightKill(ServerPlayer killer, LivingEntity dead) {
        if (!isAnonymousDetective(killer) || dead == null) {
            return;
        }
        boolean potential = RoleState.potential(killer);
        TileEvents.triggerSecretInvestForKill(killer, potential);
        DiceGameMod.LOGGER.info("[技能] 匿行侦探 {} 被动②：星斗击杀持悬赏目标 {} → 触发「标记调查」（潜能={}）",
                killer.getName().getString(), dead.getName().getString(), potential);
    }

    /** 这个玩家当前装备的是不是匿行侦探（role_25）的技能卡。 */
    public static boolean isAnonymousDetective(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_ANONYMOUS_DETECTIVE;
    }
}
