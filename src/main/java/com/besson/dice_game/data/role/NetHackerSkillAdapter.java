package com.besson.dice_game.data.role;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.combat.ArenaBattle;
import com.besson.dice_game.combat.ArenaBattles;
import com.besson.dice_game.combat.ArenaTargets;
import com.besson.dice_game.combat.NetHackerDuelDelay;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.combat.TargetRule;
import com.besson.dice_game.combat.TargetScopes;
import com.besson.dice_game.combat.TargetSessions;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.RoleState;
import com.besson.dice_game.net.NetHackerFxPayload;
import com.besson.dice_game.net.NoticePayload;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * role_18 网络骇客：三层技能实装（2026-11-18）。
 *
 * <h2>文案（{@code 用户素材文件\星光竞技场材质记录\角色卡\角色升级文案.txt:178-181}）</h2>
 *
 * <pre>
 * 网络骇客：
 * 主动：无视距离选择任意目标发起一次决斗，此次决斗不会计入决斗冷却，也无法被反击。
 * 被动：90s内未受到有来源伤害后获得一张随机战斗牌，90s抗性提升1和力量1。
 * 潜能突破：开启技能时根据自身与目标的距离额外增加伤害。（每37米额外增加量达到100%，最高300%，
 *          自身和目标不在同维度时按最高比例结算）
 * </pre>
 *
 * <h2>三层拆解 · 落点</h2>
 * <table border="1">
 *   <caption>技能层与实现</caption>
 *   <tr><th>层</th><th>效果</th><th>实现落点</th></tr>
 *   <tr><td>主动</td><td>无视距离选任意目标 → 延迟决斗（不计冷却 / 禁反击 / 潜能距离加伤）</td>
 *       <td>{@link #onActive} → {@link TargetSessions#request} → {@link NetHackerDuelDelay#schedule}</td></tr>
 *   <tr><td>被动</td><td>90s 未受有来源伤害 → 随机战斗牌 + 抗性 I + 力量 I（可循环）</td>
 *       <td>{@link NetHackerPassive}</td></tr>
 *   <tr><td>潜能</td><td>按距离额外加伤（每 37 格 +100%，封顶 +300%，跨维度取满）</td>
 *       <td>{@link NetHackerDuelDelay} 到点时写 {@code dice_game_nethacker_mult}，{@code ArenaBattle#computeDamage} 最外层乘</td></tr>
 * </table>
 *
 * <h2>★ 主动为什么不走 {@code CombatServerHandler.handle}</h2>
 *
 * <p>{@code CombatServerHandler.handle} 有 6 格距离检查（{@code distanceToSqr > 36.0}），
 * 网络骇客要「无视距离」，所以不走它。改为在 {@link NetHackerDuelDelay} 里延迟到点后
 * 直接调 {@link ArenaBattles#start}。这样也天然<b>不计决斗冷却</b>——
 * 冷却 {@code CombatCooldowns.start} 只在 handler 里写，我们不过 handler 就不写。
 * （主动技能自己的冷却仍照常由 {@link RoleSkills#startCooldown} 在选完目标后写。）
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class NetHackerSkillAdapter implements RoleSkill {

    /**
     * 文案编号 role_18。<b>注意与注册索引区分</b>：本类是文案的 18（1 起算），
     * {@link RoleSkillRegistry} 用 0 起算（role_18 = index 17）。
     */
    public static final int ROLE_NET_HACKER = 18;

    /** 准备时间：每 100 格 +1s（20 tick）。 */
    public static final double PREP_TICKS_PER_100_BLOCKS = 20.0D;
    /** 准备时间下限（1s）。 */

    /**
     * 非玩家生物「立刻开战」时科幻显示屏过渡段时长（tick）。
     *
     * <p>16 tick = 0.80s = 星斗场 INTRO_GROW 0.35s + INTRO_SHRINK 0.45s：40 帧过渡与进场动画
     * 同起同止，播完就进入稳态（双圆环旋转）直到本场结束。</p>
     */
    public static final int MOB_DUEL_FX_TICKS = 16;
    public static final long PREP_MIN_TICKS = 20L;
    /** 准备时间上限（3s）。 */
    public static final long PREP_MAX_TICKS = 60L;

    /** 潜能：每 37 格距离加成 +100%，最高 300%。 */
    public static final double POTENTIAL_BLOCKS_PER_100PCT = 37.0D;
    /**
     * 潜能额外倍率封顶：+300%（即总倍率 1.0 + 3.0 = 4.0）。
     *
     * <p>文案「每37米额外增加量达到100%，最高300%」——「额外增加量」= 在基础 100% 之外的增量，
     * 最高 +300% ⇒ 总伤害倍率最高 4.0。本常量表示<b>额外</b>部分的上限（3.0）。</p>
     */
    public static final double POTENTIAL_MAX_MULTIPLIER = 3.0D;

    /**
     * 「骇客发起」的决斗会话号集合（{@code ArenaBattle.sid()} → true）。
     *
     * <p>用于 {@link #blocksCounter} 判断某一场是否由网络骇客的主动发起——只有这种场次禁止反击。
     * 由 {@link NetHackerDuelDelay} 在 {@code ArenaBattles.start} 成功后登记，
     * 在 {@link #onArenaEnd} 收尾时移除（会话号唯一，不会串场）。</p>
     */
    private static final Map<Integer, Boolean> HACKER_DUELS = new HashMap<>();

    /** 登记一次「骇客发起」的决斗（由 {@link NetHackerDuelDelay} 调用）。 */
    public static void markHackerDuel(int sid) {
        HACKER_DUELS.put(sid, Boolean.TRUE);
    }

    /** 清理登记的骇客决斗（决斗结束时移除，避免表无限增长）。 */
    public static void unmarkHackerDuel(int sid) {
        HACKER_DUELS.remove(sid);
    }

    @Override
    public boolean onActive(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        TargetRule rule = TargetRule.unlimited(TargetSessions.KIND_ANY, NetHackerSkillAdapter::eligibleNow);
        if (TargetScopes.collect(player, rule).isEmpty()) {
            PacketDistributor.sendToPlayer(player, NoticePayload.key(
                    "notice.dice_game.no_target", 0xFFFF7A7A));
            return true;
        }
        TargetSessions.request(player, com.besson.dice_game.data.Lang.t("text.dice_game.pick_target.nethacker"),
                rule, "role:" + ROLE_NET_HACKER, (caster, target) -> onTargetChosen(caster, target));
        return true;
    }

    /** 请求与确认共用的实时资格；保留技能的女仆豁免，不混入普通交战禁令。 */
    private static boolean eligibleNow(ServerPlayer requester, LivingEntity target) {
        if (!ArenaTargets.isValidTarget(target)
                || (target instanceof ServerPlayer player && ArenaBattles.get(player) != null)
                || ArenaBattles.isInBattle(target.getUUID())
                || NetHackerDuelDelay.isLocked(target.getUUID())) {
            return false;
        }
        return !(target instanceof ServerPlayer tp
                && tp.getVehicle() instanceof com.besson.dice_game.entity.YouthMountEntity mount
                && mount.isYouthRider());
    }

    /**
     * 选中目标后的结算（异步回调）。
     *
     * <h2>两条分支（用户修正第 3 条 + 追问确认第 2 条）</h2>
     * <ul>
     *   <li><b>目标是玩家</b>：保留按距离的线性延迟（1~3s，20~60 tick）→
     *       {@link NetHackerDuelDelay#schedule}；两端各发一次「科幻显示屏」过渡包
     *       （{@code sid = 0}：还没开战，进星斗场后自动衔接）；扣主动技能冷却。</li>
     *   <li><b>目标是非玩家生物</b>：<b>不经过延迟</b>，立刻 {@link ArenaBattles#start} 进星斗场；
     *       成功后登记「骇客发起」+ 潜能距离倍率 + 显示屏过渡（{@code sid = 本场}，16 tick = 0.80s，
     *       与星斗场 INTRO 动画 0.35 + 0.45 同步播完）；只有开战真的成功才扣冷却。</li>
     * </ul>
     */
    private static void onTargetChosen(ServerPlayer caster, LivingEntity target) {
        if (caster == null || target == null || !target.isAlive() || target.isRemoved()
                || !eligibleNow(caster, target)) {
            return;
        }
        // ③-1 非玩家生物：立刻开战（用户修正第 3 条），不走延迟机制
        if (!(target instanceof ServerPlayer)) {
            startMobDuelNow(caster, target);
            return;
        }
        long prep = prepTicksFor(caster, target);
        // ③-2 玩家目标：交给延迟机制，到点才真正 ArenaBattles.start
        //     （不计决斗冷却 / 禁反击 / 潜能距离加伤）。
        NetHackerDuelDelay.schedule(caster, target, prep);

        // 科幻显示屏（阶段三）：延迟阶段还没有 sid → 传 0；delayTicks = prep，
        // 40 帧过渡在这段等待时间里播完，进星斗场后由 ArenaScreen 叠在上层继续稳态旋转。
        // 攻方青蓝（ROLE_ATTACKER）、守方红色（ROLE_DEFENDER）。
        sendFx(caster, NetHackerFxPayload.SID_NONE, (int) prep, NetHackerFxPayload.ROLE_ATTACKER);
        if (target instanceof ServerPlayer defender) {
            sendFx(defender, NetHackerFxPayload.SID_NONE, (int) prep, NetHackerFxPayload.ROLE_DEFENDER);
        }

        // 筹码「释放技能」阶段——排在 startCooldown 之前（潮涌引擎要减刚挂上的冷却）。
        // 主动有明确单体目标（选中的玩家），target 传 target。
        ChipEngine.dispatchSkillCast(caster, target);

        // ④ 主动技能冷却（§162：真正进入延迟决斗后才扣）。与决斗冷却无关 —— 决斗冷却根本不写。
        int cd = Math.max(1, Skills.cooldownOf(ROLE_NET_HACKER));
        RoleSkills.startCooldown(caster, cd * 20, cd * 20);

        DiceGameMod.LOGGER.info("[技能] 网络骇客 {} 主动：目标 {}，准备 {} tick（{}s），冷却 {}s",
                caster.getName().getString(), target.getName().getString(), prep,
                String.format("%.1f", prep / 20.0D), cd);
    }

    /**
     * 非玩家生物目标：<b>立刻</b>进入星斗场（用户修正第 3 条「生物不用等延迟」）。
     *
     * <p>顺序刻意做成「先开战、成功才扣冷却」：{@link ArenaBattles#start} 可能因摩托坐骑 /
     * 目标已被锁定 / 已在决斗 / 监听者取消而返回 {@code null}，那种情况根本没进星斗场，
     * 不能白扣一次 90 秒冷却（§162 口径）。</p>
     *
     * <h3>★ 2026-12-04 · 车万女仆的「技能豁免入口」就是这里</h3>
     * <p>用户裁定：正常交战不能拉女仆进星斗场，但网络骇客的主动技能<b>可以</b>。
     * 这条豁免不需要任何开关，因为两条路本来就是分开的：</p>
     * <ul>
     *   <li>正常交战：{@code CombatHud#engage} → {@code CombatEngagePayload} →
     *       {@code CombatServerHandler#handle}，那条路里有一处
     *       {@code ArenaTargets#isEngageBlocked} 拦截（客户端灰态 + 服务端拒绝）；</li>
     *   <li>本方法：{@code TargetSessions} 选完目标 → <b>直接</b> {@link ArenaBattles#start}，
     *       全程不碰 {@code CombatServerHandler}，也不查 {@code isEngageBlocked}。</li>
     * </ul>
     * <p>⚠ 后续如果有人想给「所有进决斗的入口」统一加女仆拦截，
     * <b>不能</b>把判据塞进 {@link ArenaBattles#start}（那会把本技能一起挡掉），
     * 必须继续留在 {@code CombatServerHandler} 这一层。</p>
     */
    private static void startMobDuelNow(ServerPlayer caster, LivingEntity target) {
        // 潜能倍率按「开战这一刻」的距离算（跨维度取满）
        double mult = potentialMultiplier(caster, target);
        // ★ 技能强制入口：女仆（touhou_little_maid）在这里被放行 —— 见方法注释
        ArenaBattle battle = ArenaBattles.start(caster, target);
        if (battle == null) {
            // 被拦截 / 启动失败：没进星斗场 → 不扣冷却，提示失败
            PacketDistributor.sendToPlayer(caster, NoticePayload.literal(
                    "网络骇客：无法对 " + target.getName().getString()
                            + " 发起入侵（对方已被拉入决斗或当前不可交战）", 0xFFFF7A7A));
            DiceGameMod.LOGGER.warn("[技能] 网络骇客 {} 对生物 {} 立刻开战被拒，未扣冷却",
                    caster.getName().getString(), target.getName().getString());
            return;
        }
        // 成功：登记「骇客发起」→ 禁反击；标记技能发起者 → 跨维度目标卸载时返还冷却。
        markHackerDuel(battle.sid());
        battle.markSkillInitiated(ROLE_NET_HACKER);
        if (mult > 1.0D + 1.0E-6D) {
            caster.getPersistentData().putDouble(NetHackerDuelDelay.KEY_MULT, mult);
        } else {
            caster.getPersistentData().remove(NetHackerDuelDelay.KEY_MULT);
        }
        // 科幻显示屏：sid 绑定本场；16 tick = 0.80s = INTRO_GROW 0.35 + INTRO_SHRINK 0.45，
        // 过渡段与星斗场进场动画同起同止，播完即进入稳态（双圆环持续旋转）直到本场结束。
        sendFx(caster, battle.sid(), MOB_DUEL_FX_TICKS, NetHackerFxPayload.ROLE_ATTACKER);

        ChipEngine.dispatchSkillCast(caster, target);
        int cd = Math.max(1, Skills.cooldownOf(ROLE_NET_HACKER));
        RoleSkills.startCooldown(caster, cd * 20, cd * 20);
        DiceGameMod.LOGGER.info("[技能] 网络骇客 {} 主动：生物目标 {} 立刻开战（sid={}，潜能倍率={}），冷却 {}s",
                caster.getName().getString(), target.getName().getString(), battle.sid(), mult, cd);
    }

    /** 发一次科幻显示屏过渡包（失败静默：纯表现，绝不影响技能逻辑）。 */
    private static void sendFx(ServerPlayer player, int sid, int delayTicks, int role) {
        if (player == null || player.connection == null) {
            return;
        }
        try {
            PacketDistributor.sendToPlayer(player, new NetHackerFxPayload(sid, delayTicks, role));
        } catch (Throwable ignored) {
            // 客户端没装/包未注册等极端情况：忽略
        }
    }

    /**
     * 准备时间计算。
     *
     * <p>跨维度 → {@link #PREP_MAX_TICKS}（3s，距离无意义直接取最大）。
     * 否则 {@code dist/100 × 20 tick}，钳在 [1s, 3s]。</p>
     */
    public static long prepTicksFor(ServerPlayer caster, LivingEntity target) {
        if (caster.level() != target.level()) {
            return PREP_MAX_TICKS;
        }
        double dist = caster.position().distanceTo(target.position());
        long ticks = (long) (dist / 100.0D * PREP_TICKS_PER_100_BLOCKS);
        return Math.max(PREP_MIN_TICKS, Math.min(PREP_MAX_TICKS, ticks));
    }

    /**
     * 潜能距离加伤——伤害倍率（总倍率，含基础 1.0）。
     *
     * <p>每 37 格额外 +100%（+1.0），额外部分封顶 {@link #POTENTIAL_MAX_MULTIPLIER}（+3.0），
     * 所以总倍率区间 [1.0, 4.0]。跨维度直接取满（4.0）。</p>
     *
     * <p>只在「本人是网络骇客 + 潜能已突破」时返回 &gt; 1.0；否则返回 1.0（不影响其他角色）。</p>
     *
     * <p>⚠ <b>调用时机</b>：{@link NetHackerDuelDelay} 在「到点开战的那一刻」调用本方法，
     * 用当时距离算一份倍率写进 {@code dice_game_nethacker_mult}（persistentData，攻方身上），
     * 由 {@code ArenaBattle#computeDamage} 每轮实时读、作为最后一步的独立乘数乘上。</p>
     */
    public static double potentialMultiplier(ServerPlayer caster, LivingEntity target) {
        if (caster == null || !isNetHacker(caster) || !RoleState.potential(caster)) {
            return 1.0D;
        }
        if (target == null) {
            return 1.0D;
        }
        double extra;
        if (caster.level() != target.level()) {
            extra = POTENTIAL_MAX_MULTIPLIER;                 // 跨维度按最高比例
        } else {
            double dist = caster.position().distanceTo(target.position());
            extra = Math.min(POTENTIAL_MAX_MULTIPLIER, dist / POTENTIAL_BLOCKS_PER_100PCT);
        }
        return 1.0D + Math.max(0.0D, extra);
    }

    // ==================================================================
    // 禁反击钩子
    // ==================================================================

    /**
     * role_18 主动：该场决斗由网络骇客发起 → 守方无法反击。
     *
     * <p>「这场是不是骇客发起」=<b>会话号在 {@link #HACKER_DUELS} 里</b>（由
     * {@link NetHackerDuelDelay} 在开打时登记）。本方法不在此处读 sid，由调用方
     * {@code ArenaBattle#counterAvailable} 传 sid —— 见下方重载。</p>
     *
     * <p>⚠ 与 {@code BlackMarketBossAdapter.potentialCounterAvailable} 对称：该钩子只用于
     * <b>打开</b>反击（返回 true），本钩子用于<b>关闭</b>反击（返回 true = 该场禁止反击）。
     * {@code ArenaBattle#counterAvailable} 在开头调用它，为 true 直接 return false。</p>
     *
     * @param attacker 攻方（本轮发起人，未被使用，仅为与黑市钩子签名对称保留）
     * @param defender 守方（未使用，同上）
     * @param sid      本场会话号（用于查 {@link #HACKER_DUELS}）
     * @return true = 本场由骇客发起，禁止反击
     */
    public static boolean blocksCounter(ServerPlayer attacker, LivingEntity defender, int sid) {
        return HACKER_DUELS.containsKey(sid);
    }

    /** 本场（按会话号）是否骇客发起（可反击判定用）。 */
    public static boolean isHackerDuel(int sid) {
        return HACKER_DUELS.containsKey(sid);
    }

    /** 这个玩家当前装备的是不是网络骇客（role_18）的技能卡。 */
    public static boolean isNetHacker(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_NET_HACKER;
    }

    // ==================================================================
    // 决斗结束：清掉骇客决斗登记（避免 map 泄漏 / 串场）
    // ==================================================================

    /** 决斗结束事件：清掉本场的骇客标记。事件带上 sid，直接按 sid 摘。 */
    @SubscribeEvent
    public static void onArenaEnd(com.besson.dice_game.combat.duel.ArenaEndEvent event) {
        unmarkHackerDuel(event.sessionId());
    }

    /** 停服：清空骇客决斗会话记录，防止跨存档残留。 */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        HACKER_DUELS.clear();
    }
}
