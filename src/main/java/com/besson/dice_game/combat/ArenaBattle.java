package com.besson.dice_game.combat;

import com.besson.dice_game.util.GameClock;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nullable;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.battle.BattleRules;
import com.besson.dice_game.battle.BattleState;
import com.besson.dice_game.api.card.CardKind;
import com.besson.dice_game.card.CardDef;
import com.besson.dice_game.card.CardDefs;
import com.besson.dice_game.card.CardItem;
import com.besson.dice_game.data.Counters;
import com.besson.dice_game.net.*;
import com.besson.dice_game.combat.chase.*;
import com.besson.dice_game.chip.ability.*;
import com.besson.dice_game.battle.BattleRules.*;
import com.besson.dice_game.net.ArenaOpenPayload;
import com.besson.dice_game.net.ArenaRollPayload;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 星斗场服务端会话。
 *
 * <p><b>权威边界</b>：进入校验、冻结/免疫/生命周期、骰点 A/B、闪避判定、
 * 出牌校验与扣背包、浮动牌值、最终伤害计算与施加，全部在服务端。
 * 客户端只负责「画界面 + 播动画 + 发意图」。</p>
 *
 * <p><b>PvP</b>：{@code target} 是玩家时即为 PvP，双方各自拉起星斗场界面
 * （发起方为攻方，目标为守方），一切数值仍在服务端。</p>
 *
 * <p><b>铁律</b>：{@link #end(End)} 幂等，任何路径都只能执行一次。</p>
 */
public final class ArenaBattle {

    /**
     * 单轮安全阀：70 秒（A3 · 协议 v34 起）。
     *
     * <p><b>每轮独立计时</b>：第 1 轮 70 秒、反击轮 70 秒，两轮不共享整场总额
     * （最坏 140 秒）。旧实现是「单轮 25 秒 + 整场 105 秒封顶」，反击轮会被
     * 整场封顶提前掐掉，反击轮玩家常常还没选完就被判超时。</p>
     */
    public static final long MAX_DURATION_TICKS = 1_400L;   // 70 秒（★ tick 口径：70 * 20）

    /**
     * 星斗场每轮的点数上限（§126）。
     *
     * <p>原先读 {@code Stars.pointsMax(...)} = 3 + 星级（3~6）。星级系统已按需求彻底删除，
     * 「点数上限成长」改由<b>技能卡角色属性 UI 的等级</b>承担——等级系统还没接到这里，
     * 先统一给 6，等角色等级接线后再改成本人等级。</p>
     */
    /** 兜底能量上限（真正的上限由 {@link Skills#energyMax(int, int)} 按技能卡等级算，§135） */
    public static final int BATTLE_POINTS = 6;

    /**
     * 整场保护窗口的参考时长：<b>不再用于任何计时封顶</b>（A3 · v34）。
     *
     * <p>旧语义是「整场绝对上限 105 秒」，反击轮会被这个封顶提前掐掉。现在
     * 每轮各自 70 秒、互不共享，这个常量只剩一个用途：给
     * {@code ArenaFreeze.calmAfterExit(...)} 一个「够覆盖最坏两轮」的仇恨保护时长
     * （见 {@link #protectFromAggro()}）。</p>
     */
    public static final long TOTAL_MAX_TICKS = MAX_DURATION_TICKS * 2;   // 两轮最坏情况

    /**
     * 守方抉择窗口：10 秒（A3 · v34 起，旧值 25 秒）。
     *
     * <p>从「攻方确认」开始算；PvP 里守方自己确认（按搞定）时会重新计时——
     * 否则守方还在出牌阶段就被攻方那边的超时兜底判成防御了。</p>
     *
     * <p><b>动画不计入</b>：这里只管「抉择」这一段，骰点/攻击演出走各自的
     * {@code hitDeadlineTick}，不占用这 10 秒。</p>
     */
    public static final long CHOICE_WINDOW_TICKS = 200L;   // 10 秒（★ tick 口径）

    /**
     * 攻方确认窗口：10 秒（A3 · v34 起，旧值 13 秒，与抉择窗口统一）。
     *
     * <p>超过就由服务端代掷 —— 否则一方开着设置菜单就能把对面无限挂住。</p>
     */
    public static final long AUTO_CONFIRM_TICKS = 200L;   // 10 秒（★ tick 口径）

    /**
     * 加速机制：一方做出选择后，另一方剩余时间被夹到最多 3 秒（A3 · v34）。
     *
     * <p>只在「另一方剩余 &gt; 3 秒」时生效；已不足 3 秒不动（{@code Math.min} 天然如此）。</p>
     */
    public static final long RUSH_WINDOW_TICKS = 60L;   // 3 秒（★ tick 口径）

    /**
     * 挂机惩罚：每层让下次抉择窗口 -20%，最多 3 层（-60%）。
     *
     * <p>被倒计时强制选择时 +1 层；玩家主动选择时清零。</p>
     */
    public static final int IDLE_PENALTY_MAX_STACKS = 3;
    /** 每层挂机惩罚扣减的窗口比例（20%） */
    public static final double IDLE_PENALTY_PER_STACK = 0.2D;

    /**
     * 攻击动画回执窗口：6 秒。
     *
     * <p>未击飞时，客户端在 ATTACK -&gt; SETTLE 处回执 {@code arena_hit}，服务端收到就把本轮伤害落地
     * （玩家体感 = 攻方挥完那一下才掉血）。回执迟迟不来（客户端卡住、改包不发）也照样结算，
     * 否则不发包就等于免伤。</p>
     */
    public static final long HIT_ACK_TIMEOUT_TICKS = 120L;   // 6 秒（★ tick 口径）

    /** 会话结束原因（文字直接用于关闭界面时的提示） */    public enum End {
        FINISHED("演出结束"),
        CANCELLED("玩家退出"),
        /** A11：攻方在第一轮（反击轮前）就退出 = 主动放弃，按败北结算（不走「正常演出结束」）。 */
        FORFEIT("攻方放弃"),
        TIMEOUT("超时"),
        TARGET_LOST("目标消失"),
        PLAYER_LEFT("玩家下线"),
        PLAYER_DEAD("玩家死亡"),
        LEVEL_CHANGED("切换维度"),
        SERVER_STOP("服务器关闭");

        public final String label;

        End(String label) {
            this.label = label;
        }
    }

    private final UUID id = UUID.randomUUID();
    /** 发起方：第 1 轮的攻方 */
    private final ServerPlayer player;
    private final LivingEntity target;
    /** 目标为玩家时非空（PvP） */
    @Nullable
    private final ServerPlayer defenderPlayer;
    private final ServerLevel level;
    private final long startTick = GameClock.now();
    private long deadlineTick = startTick + MAX_DURATION_TICKS;
    /** 已进行到第几轮（1 = 发起方攻，2 = 反击轮） */
    private int rounds = 1;
    /**
     * 本场是否跨维度（发起瞬间 {@code player.level() != target.level()}）。
     *
     * <p>阶段五：跨维度开战时目标随时可能因为「所在维度没人、区块被卸载」而从服务端消失。
     * 这种「根本没法生效」的失败要返还技能冷却（用户裁定）；同维度不算。</p>
     */
    private final boolean crossDimension;
    /**
     * 发起本场的角色技能 ID（1 起算的 {@code role_NN}，网络骇客 = 18）；0 = 不是技能发起。
     *
     * <p>与 {@link #crossDimension} 一起作为「跨维度目标卸载 → 返还冷却」的判定条件：
     * 只有技能主动发起的场次才谈得上返还，普通决斗不受影响。</p>
     */
    private int skillCasterRole;
    /**
     * 本场是否因为「目标离开世界」（区块卸载 / 跨维度消失）而结束。
     *
     * <p>这是「返还冷却」与「死亡不返还」的分界线：{@code ArenaBattles#onLivingDeath} 走
     * {@code TARGET_LOST} 时<b>不</b>置此标记，只有 {@code ArenaBattles#onEntityLeaveLevel}
     * 才会调 {@link #markTargetUnloaded()} —— 死亡绝不返还冷却（用户裁定）。</p>
     */
    private boolean targetUnloaded;

    // ---- 每轮的牌与点数（攻守各自独立，PvP 必须分开） ----
    private final List<CardDef> attackerCards = new ArrayList<>();
    private final List<CardDef> defenderCards = new ArrayList<>();
    /** 攻方本场能量上限（§135：基础 3 + 技能卡等级加成） */
    private int pointsAtkMax = BATTLE_POINTS;
    /** 守方本场能量上限 */
    private int pointsDefMax = BATTLE_POINTS;
    private int usedPointsAtk;
    private int usedPointsDef;
    private boolean atkLocked;
    private boolean defLocked;
    /** 本轮攻方 / 守方的牌值合计（服务端 roll） */
    private int atkCardBonus;
    private int defCardBonus;

    // ---- 伤害结算（服务端权威，每轮一次） ----
    /** 本轮待结算伤害（-1 = 无；0 = 闪避成功） */
    private int pendingDamage = -1;
    private LivingEntity pendingTarget;
    private Entity pendingSource;
    private boolean pendingApplied;
    /**
     * ★ 2026-11-18 守方掉线挂起（骇客决斗）：true = 本轮伤害已由
     * {@link #preparePendingWithoutSettle()} 算好，但<b>故意不落地</b>，
     * 留给守方上线后由 {@code DefenderLogoutPending} 补 apply。
     *
     * <p>关键作用：挂起期间必须让 tick 兜底 {@link #hitAckOverdue()} / {@link #settleOnHitAck()}
     * 失效——否则 {@code judge()} 设下的 {@code hitDeadlineTick}（6s）一到，
     * {@code ArenaBattles.onServerTick} 会自动 {@code settle()}，把伤害打在下线守方（无实体）身上，
     * 上线后就没得补了。这里用挂起标志把「等回执」这条链路整体关掉。</p>
     */
    private boolean settleSuspended;
    /** 本场攻方对守方造成的实际伤害（不含追击），电棍结算用 */
    private int dealtTotal;
    /**
     * 是否正在 {@link #settle()} 内部（含 {@code hurt()} 的同步回调）。
     *
     * <p>致死一击会在 {@code hurt()} 内部同步触发 {@code LivingDeathEvent} →
     * {@code ArenaBattles.end()} → {@link #end}，那一刻 {@code dealtTotal} 还没记账。
     * 用它把「依赖 dealtTotal 的收尾」（{@code ChipBaton.applyOnEnd}）延后到
     * {@code settle()} 记账之后执行。</p>
     */
    private boolean settling;
    /** {@code end()} 在 {@code settle()} 内部被触发过：收尾待补跑 */
    private boolean endDeferred;
    /** 电棍结算是否已经跑过（幂等） */
    private boolean batonSettled;

    // ---- 骰点与判定（各自只掷一次） ----
    private boolean atkRolled;
    /** PvP 守方「已准备好出防御牌」只提醒一次：否则重发 arena_confirm 能无限延长抉择窗口 */
    private boolean defReadyNoted;
    private boolean defRolled;
    private int atkDice = -1;
    private int defDice = -1;
    private boolean dodged;
    private boolean dodgeFailed;
    /** 本轮守方是否还有反击资源（生物永久 / 玩家消耗层数） */
    private boolean counterAvailable;
    /** 守方抉择的截止时间（0 = 不限制）；超时由服务端按防御兜底 */
    private long choiceDeadlineTick;
    /** 等攻击动画回执的截止时间（&gt;0 = 本轮伤害还没落地） */
    private long hitDeadlineTick;
    /**
     * 自定义招式动画的「命中时刻」。
     *
     * <p>自定义攻击动画（爆回 / CA / 武器普攻）时，伤害落地推迟到
     * {@code now + animHoldUntilTick}（相对值）——即「根据动画时长等量延后后续阶段」。
     * 0 = 不延迟（原版挥手 / 非玩家攻方），走原来的 6s 回执逻辑。</p>
     */
    private long animHoldUntilTick;
    /** 「等客户端请求开始攻击动画」中（true 时命中时刻尚未确定）。 */
    private boolean animAwaitingTrigger;
    /** 本轮攻击动画推进结算时长（秒）。0.75 = 原版挥手；自定义招式时取 {@link KongfuTrigger.AttackAnimSpec#flowSeconds()}。 */
    private float attackAnimDuration = ATTACK_ANIM_DEFAULT_SECONDS;
    /** 协议 v45：本轮攻击动画 ID（空串 = 原版 0.3s 攻击；非空 = Bedrock 动画全名）。 */
    private String attackAnimId = "";
    /** 本轮自定义招式的服务端主命中时刻（tick，相对动画开始）。 */
    private int attackAnimHitTick;
    /** 本轮主攻击动画总时长（tick，原版挥手 15t）。 */
    private int attackAnimTotalTicks = 15;
    /** 双方筹码特殊姿态位掩码（0=无，1=活版门，2=三高方块，3=三高+活版门组合；触发后按位合并整场保持）。 */
    private byte playerChipAnimMode;
    private byte defenderChipAnimMode;
    /** 原版攻击动画时长：0.3s 挥手 + 余量，与旧 {@code T_ATTACK} 等价。 */
    public static final float ATTACK_ANIM_DEFAULT_SECONDS = 0.75f;
    /** 动画结束后额外给的「回执/结算」缓冲（tick）：2 秒。 */
    public static final long HIT_ACK_ANIM_BUFFER_TICKS = 40L;
    /** 攻方确认的截止时间（0 = 已确认）；超时由服务端代掷（PvP 同步承载当前准备阶段活跃截止） */
    private long confirmDeadlineTick;
    /** #4 PvP 并行准备：攻方 / 守方各自是否已点击准备，以及各自独立的准备截止 tick。 */
    private boolean atkPrepReady;
    private boolean defPrepReady;
    private long atkPrepDeadlineTick;
    private long defPrepDeadlineTick;

    /**
     * 挂机惩罚层数（0..3），每层让<b>下次</b>抉择窗口 -20%，上限 -60%（A3 · v34）。
     *
     * <p>语义：<b>被倒计时强制选择</b>（{@link #forceDefense()} / {@link #autoConfirm()}）
     * 时 +1 层；<b>玩家主动选择</b>（payload 触发的 {@code confirm} / {@code choice}）时清零。
     * 只在算窗口时长时读取，不清零就一直是「-20% × 层数」。</p>
     */
    private int idlePenaltyStacks;

    /** 本场是否由「反击」强制发起（玩家在第 1 轮直接作为守方，target 为攻方） */
    private final boolean forcedDefenderStart;
    /** 本轮攻方投掷状态：0=普通，1=投掷（115%，守方不可见），2=蓄力投掷（130%，守方可见） */
    private int throwStage;
    /** 锦鲤守方进攻模式：0=无，1=点击进攻，2=长按消耗2方块值强化进攻 */
    private int koiAttackMode;
    /** 锦鲤层数 -1 是否已在决斗结束时结算（幂等） */
    private boolean koiLayerDecSettled;

    /** 锦鲤主动爆回准备状态：0=无，1=爆回，2=金色强化爆回（长按 1.0s，消耗 2 方块值） */
    private int koiBakkaiMode;
    /** 金色强化是否真的扣过 2 方块值（取消 / 降级时原路退还） */
    private boolean koiBakkaiGoldSpent;
    /** 本轮双形态生物随机选中的攻击形态（null = 非双形态，走默认判定） */
    private MobAttackStyle mobAttackForm;
    /** 本轮攻方攻击是否按远程结算（服务端权威，随判定包下发客户端） */
    private boolean attackRanged;
    /** 守方本轮是否选了「防御」（爆回多段每段可消耗 1 方块值把该段压到 1%） */
    private boolean defChoseDefense;
    /** 本轮爆回多段伤害（空 = 单段伤害） */
    private final List<Integer> pendingSegments = new ArrayList<>();
    /** 本轮是否按「爆回多段」结算 */
    private boolean multiHitActive;
    /** 爆回发起者（攻方主动爆回 = 攻方玩家；守方反击爆回 = 守方玩家） */
    private ServerPlayer koiActor;
    /** 爆回本轮的单段基准伤害（本轮星斗场公式算出的最终攻击力） */
    private int bakkaiBaseDamage;
    /** 爆回动画期间是否已请求衔接 CA（消耗 18 方块值） */
    private boolean koiCaQueued;
    /**
     * ★ 2026-12：攻方「开启爆回后<b>再次长按</b>准备按钮」= <b>预约 CA</b>（本轮只播 CA、不播爆回）。
     *
     * <p>准备阶段还没有判定（{@code multiHitActive} 仍为 false），所以不能在按下时就扣 18 方块值；
     * 这里只记意图，本轮 {@link #judge} 里才真正扣费并决定「直出 CA」还是「安全回退为爆回」。</p>
     */
    private boolean koiCaPreQueued;
    /**
     * ★ 2026-12：本轮是否为「攻方直出 CA」（准备阶段预约成功 → 判定进入 ATTACK 直接播 CA）。
     *
     * <p>为真时本轮<b>不播爆回动画、不结算爆回段伤害</b>，只按 CA 伤害（+25% 归入
     * 「2. 开战后」窗口）结算，18 方块值已在判定里扣掉。</p>
     */
    private boolean koiCaDirect;
    /** CA 伤害是否已落地 */
    private boolean caApplied;
    /** CA 动画是否已由客户端起播（对齐命中点） */
    private boolean caAnimStarted;
    /** CA 待结算伤害（-1 = 无） */
    private int pendingCaDamage = -1;
    private LivingEntity pendingCaTarget;
    private Entity pendingCaSource;
    private long caHoldUntilTick;
    private long caDeadlineTick;
    /** 本场是否通过「爆回」击杀过目标（战斗结束后立刻清空龙鳞层数）。★ 2026-12：CA 击杀不再置位。 */
    private boolean koiKillBySpecial;
    /**
     * ★ 2026-12（本次）：CA 击杀后的「延后结束」截止 tick（0 = 无）。
     *
     * <p>CA 主命中点在 9.18s / 184 tick，而完整收招是 10.86s / 217 tick，
     * 「剧终」文案还要再播 1.62s。旧实现在 9.18s 命中当帧就结束战斗并通知客户端关界面，
     * 表现为「CA 动画三段扯喉的最后一段还没播就中断退出星斗场」。</p>
     */
    private long caKillEndAtTick;

    /**
     * CA 击杀后距离「可以安全结束战斗」的时长（tick）：
     * CA 收招剩余 (10.86 − 9.18 = 1.68s ≈ 34 tick) + 「剧终」演出 1.62s（≈ 33 tick）+ 缓冲 13 tick = 80 tick（4.0s）。
     */
    public static final long CA_KILL_END_DELAY_TICKS = 80L;
    /** ★ 2026-12（本次）：CA 结算进行中（hurt() 内同步触发死亡事件时用于拦住立刻结束）。 */
    private boolean caKillGuard;

    /**
     * CA 击杀后的延后结束窗口是否已到（由 {@code ArenaBattles#onServerTick} 驱动）。
     *
     * <p>为真时由 {@code ArenaBattles} 统一走 {@code end(battle, FINISHED, true)} 安全退出星斗场，
     * 此刻 CA 动画与「剧终」演出都已播完。</p>
     */
    boolean caKillEndDue() {
        return !ended && caKillEndAtTick > 0L && GameClock.now() >= caKillEndAtTick;
    }

    /**
     * ★ 2026-12：本场已经用过「爆回」的玩家（服务端权威，<b>整场有效、换边 / extend 不重置</b>）。
     *
     * <p>同一名玩家一场星斗场战斗最多只能使用一次爆回：守方用过反攻后触发反击成为攻方不可再用；
     * 攻方用过主动爆回后被反击成为守方也不可用。</p>
     */
    private final Set<UUID> bakkaiUsed = new HashSet<>();
    /** 本轮守方选了「反攻（爆回）」但攻方是近战 → 反攻失败（守方防御值归零，与闪避失败一致）。 */
    private boolean koiCounterFailed;

    private static final java.util.concurrent.atomic.AtomicLong NEXT_ACTION = new java.util.concurrent.atomic.AtomicLong();
    private long actionId = NEXT_ACTION.incrementAndGet();
    private long chainId;
    private UUID originalAttackerId, originalDefenderId;
    private AttackSnapshot originalAttack;
    private DefenseBreakdown originalDefense;
    private DamageInput forwardInput, reverseInput, directedInput;
    private DamageResult originalFormula, pendingFormula, caFormula;
    private long judgeTick, mainStartTick, mainHitTick, mainEndTick, caStartTick, caEndTick;
    private long finalPresentationEndTick, roundCompleteTick, exitReadyTick;
    private boolean mainCompletionPublished, roundComplete, pursuitStarted, throwCommitted, abnormalEnd, deathObserved;
    private final Set<Long> committedPursuitEntries = new HashSet<>();
    private int mainSegment;
    private long lastThrowRequestSeq = -1;
    private int throwSlot = -1;
    private ItemStack throwStack = ItemStack.EMPTY;
    private final DuelDurability durability = new DuelDurability();
    private final Set<UUID> roundReadyPlayers = new HashSet<>();
    private long firstRoundRequestTick;
    private ServerPlayer pendingCancelRequester;
    /** H3：主动发过逃跑/认输（finished=false）的参与者 UUID，幂等防重并跨反击轮保留认输方锁防。 */
    private final Set<UUID> forfeitRequesters = new HashSet<>();
    private End pendingEndReason, finalEndReason, deferredExceptionalEnd, forcedBypassDeathEnd;
    private net.minecraft.world.damagesource.DamageSource authorizedSource;
    private PursuitRound authorizedRound;
    private long authorizedEntry;
    private ChaseState.SourceRef authorizedRef;
    /** Pure gate shared by production and temporal regression tests. All clocks are server ticks. */
    public static final class Timing {
        private Timing() {}
        public static boolean token(int sid,int round,long action,int requestSid,int requestRound,long requestAction) {
            return sid==requestSid && round==requestRound && action==requestAction;
        }
        public static boolean mainComplete(long now,long start,long mainEnd,long caEnd,long deathEnd,
                boolean judged,boolean mainApplied,boolean caQueued,boolean caApplied,boolean published) {
            return judged && !published && start>0 && mainApplied && (!caQueued || caApplied)
                    && now>=Math.max(mainEnd,Math.max(caEnd,deathEnd));
        }
        public static long endTick(long start,int segment,int normalTotal) {
            return Math.addExact(start,segment==2?218:segment==1?62:normalTotal);
        }
        /** Existing client death flight lasts 2.70 seconds; preserve it independently of weapon recovery. */
        public static long deathEndTick(long hitTick,long animationEnd) {
            return Math.max(animationEnd,Math.addExact(hitTick,54));
        }
        public static boolean readyToRelease(long now,long finalEnd,boolean roundComplete,boolean settling,boolean authorized) {
            return roundComplete && !settling && !authorized && now>=finalEnd;
        }
    }
    public record FinalPresentationSnapshot(UUID battleId, int sid, UUID initiatorId, UUID targetId,
            long finalAnimationEndTick, long exitReadyTick, int dealtTotal, End reason) {}
    public FinalPresentationSnapshot finalPresentationSnapshot() {
        return new FinalPresentationSnapshot(id,sid,player.getUUID(),target.getUUID(),finalPresentationEndTick,
                exitReadyTick,dealtTotal,finalEndReason != null ? finalEndReason : pendingEndReason);
    }
    public long finalPresentationEndTick() { return finalPresentationEndTick; }
    public long actionId() { return actionId; }
    boolean hardExpired() { return GameClock.now() > deadlineTick + 400; }
    public DamageResult pendingFormula() { return pendingFormula; }

    private boolean ended;
    /** 本场冻结的实体（结束时只解冻这些，不影响并发的其它战斗） */
    private final Set<UUID> frozen = new HashSet<>();

    // ---- 协议 v2 ----
    private static final java.util.concurrent.atomic.AtomicInteger NEXT_SID =
            new java.util.concurrent.atomic.AtomicInteger(1);
    /** 会话号：客户端用它丢弃不属于本场的包 */
    private final int sid = NEXT_SID.getAndIncrement();
    /** 下发序号：客户端只应用比它新的包 */
    private int seq;

    ArenaBattle(ServerPlayer player, LivingEntity target) {
        this(player, target, false);
    }

    ArenaBattle(ServerPlayer player, LivingEntity target, boolean forcedDefenderStart) {
        this.player = player;
        this.target = target;
        this.forcedDefenderStart = forcedDefenderStart;
        this.level = player.serverLevel();
        this.defenderPlayer = target instanceof ServerPlayer sp ? sp : null;
        // 阶段五：跨维度在<b>发起这一瞬</b>定格（之后实体被卸载就查不到了，flag 是唯一可靠依据）
        this.crossDimension = player.level() != target.level();
    }
    public UUID id() {
        return id;
    }

    public ServerPlayer player() {
        return player;
    }

    public LivingEntity target() {
        return target;
    }

    /** 目标为玩家时的对方（PvP），否则 null */
    @Nullable
    public ServerPlayer defenderPlayer() {
        return defenderPlayer;
    }

    /** 是否 PvP 会话 */
    public boolean isPvp() {
        return defenderPlayer != null;
    }

    /* ---------------- 阶段五：跨维度开战失败 → 返还技能冷却 ---------------- */

    /** 本场是否跨维度发起的（发起瞬间定格）。 */
    public boolean isCrossDimension() {
        return crossDimension;
    }

    /** 标记「本场由哪个角色技能主动发起」（1 起算的 {@code role_NN}；0 = 非技能发起）。 */
    public void markSkillInitiated(int roleId) {
        this.skillCasterRole = roleId;
    }

    /** 发起本场的角色技能 ID；0 = 不是技能发起。 */
    public int skillCasterRole() {
        return skillCasterRole;
    }

    /** 标记「本场是因为目标离开世界（区块卸载 / 跨维度消失）而结束」——只有这种情况才返还冷却。 */
    public void markTargetUnloaded() {
        this.targetUnloaded = true;
    }

    /** 本场是否因目标离开世界而结束（死亡不算）。 */
    public boolean targetUnloaded() {
        return targetUnloaded;
    }

    public boolean ended() {
        return ended;
    }

    /** 会话号（协议 v2） */
    public int sid() {
        return sid;
    }

    /** 本轮已算好的待结算伤害（-1 = 无）。 ★ 2026-11-18 守方掉线挂起用。 */
    public int pendingDamage() {
        return pendingDamage;
    }

    /** 本轮待结算伤害的目标（守方）。 */
    public LivingEntity pendingTarget() {
        return pendingTarget;
    }

    /** 本轮待结算伤害的来源（攻方）。 */
    public Entity pendingSource() {
        return pendingSource;
    }

    /** 本轮伤害是否已落地。 */
    public boolean pendingApplied() {
        return pendingApplied;
    }

    /** 服务端下发序号（协议 v2） */
    int nextSeq() {
        return ++seq;
    }

    public long elapsedTicks() {
        return GameClock.now() - startTick;
    }

    /** 剩余时间（tick）；反击轮开始时会被顺延 */
    public long remainingTicks() {
        return deadlineTick - GameClock.now();
    }


    public int rounds() {
        return rounds;
    }

    // ------------------------------------------------------------------
    // A3 · 协议 v34：计时重构（挂机惩罚 / 3s 加速 / deadline 对外暴露）
    // ------------------------------------------------------------------

    /**
     * 本次抉择窗口的实际时长（A3 · v34）。
     *
     * <p>基础 {@link #CHOICE_WINDOW_TICKS}（10s）按挂机惩罚层数打折：
     * 每层 -20%，最多 3 层即 -60%，所以窗口区间是 10s / 8s / 6s / 4s。</p>
     */
    private long choiceWindowTick() {
        double factor = 1.0D - IDLE_PENALTY_PER_STACK * Math.min(IDLE_PENALTY_MAX_STACKS, idlePenaltyStacks);
        return (long) (CHOICE_WINDOW_TICKS * factor);
    }

    /** 当前挂机惩罚层数（0..3），协议 v34 下发给客户端显示 */
    public int idlePenaltyStacks() {
        return idlePenaltyStacks;
    }

    /** 攻方确认截止（0 = 已确认 / 无窗口），协议 v34 下发 */
    public long confirmDeadlineTick() {
        return confirmDeadlineTick;
    }

    /** 守方抉择截止（0 = 无窗口），协议 v34 下发 */
    public long choiceDeadlineTick() {
        return choiceDeadlineTick;
    }

    /**
     * 一方已选择：把另一方的倒计时夹到最多 3 秒（A3 · v34 加速机制）。
     *
     * <p>{@code Math.min} 天然实现了「只在剩余 &gt; 3 秒时才夹」——剩余不足 3 秒时
     * 原截止更早，不会被反向延长。</p>
     *
     * @param opponentIsDefender true = 被加速的是守方（夹 {@link #choiceDeadlineTick}），
     *                           false = 被加速的是攻方（夹 {@link #confirmDeadlineTick}）
     */
    private void rushOpponent(boolean opponentIsDefender) {
        // ★ 2026-12 修复「反击触发的星斗场时间窗口过短」：
        //   被加速的那一方如果是<b>生物</b>（PvE 反击轮 / 反击强制开战），它永远不会自己确认或抉择，
        //   3 秒夹的其实是「玩家自己那一侧」的窗口 —— 玩家刚出一张牌就只剩 3 秒，
        //   紧接着 autoConfirm() 又给玩家叠挂机惩罚，抉择窗口再被砍 20%~60%。
        //   所以对手不是玩家时一律不夹，保留完整操作窗口。
        LivingEntity opponent = opponentIsDefender ? defenderEntity() : attackerEntity();
        if (!(opponent instanceof ServerPlayer)) {
            return;
        }
        long rush = GameClock.now() + RUSH_WINDOW_TICKS;
        boolean changed = false;
        if (opponentIsDefender) {
            if (choiceDeadlineTick > 0L) {
                long before = choiceDeadlineTick;
                choiceDeadlineTick = Math.min(choiceDeadlineTick, rush);
                if (choiceDeadlineTick < before) {
                    changed = true;
                    DiceGameMod.LOGGER.info("[星斗场] 加速：守方抉择窗口夹到 3s（原剩余 {} tick）",
                            before - GameClock.now());
                }
            }
        } else {
            if (confirmDeadlineTick > 0L) {
                long before = confirmDeadlineTick;
                confirmDeadlineTick = Math.min(confirmDeadlineTick, rush);
                if (confirmDeadlineTick < before) {
                    changed = true;
                    DiceGameMod.LOGGER.info("[星斗场] 加速：攻方确认窗口夹到 3s（原剩余 {} tick）",
                            before - GameClock.now());
                }
            }
        }
        // 夹过就立刻下发新截止：否则客户端倒计时还按旧值走，会显示「还剩 7 秒」却被判超时
        if (changed) {
            broadcastTiming();
        }
    }

    /** 初始化本轮准备阶段倒计时窗口（PvP 双方并行 10s，PvE 保持原单方 10s）。 */
    private void initPrepWindows(long now) {
        confirmDeadlineTick = now + AUTO_CONFIRM_TICKS;
        if (isPvp()) {
            atkPrepReady = false;
            defPrepReady = false;
            atkPrepDeadlineTick = confirmDeadlineTick;
            defPrepDeadlineTick = confirmDeadlineTick;
        } else {
            atkPrepReady = false;
            defPrepReady = true;
            atkPrepDeadlineTick = confirmDeadlineTick;
            defPrepDeadlineTick = 0L;
        }
    }

    /** 把当前两个窗口的截止时间与挂机惩罚广播给双方（协议 v34 · A3）。 */
    private void broadcastTiming() {
        ArenaBattleBroadcast.broadcastTiming(player, defenderPlayer,
                sid, nextSeq(), confirmDeadlineTick, choiceDeadlineTick, idlePenaltyStacks);
    }

    // ------------------------------------------------------------------
    // 身份
    // ------------------------------------------------------------------

    /** 第 1 轮发起方是攻方，反击轮换边；若由反击强制开战则第 1 轮玩家为守方、第 2 轮为攻方 */
    private boolean playerIsAttacker() {
        return forcedDefenderStart ? (rounds != 1) : (rounds == 1);
    }

    /** 本轮攻方（实体） */
    private LivingEntity attackerEntity() {
        return playerIsAttacker() ? player : target;
    }

    /** 本轮守方（实体） */
    private LivingEntity defenderEntity() {
        return playerIsAttacker() ? target : player;
    }

    /** 该玩家是否本场参与者 */
    private boolean participates(ServerPlayer who) {
        return who == player || who == defenderPlayer;
    }

    // ------------------------------------------------------------------
    // 生命周期
    // ------------------------------------------------------------------

    /**
     * 反击轮开始：顺延一轮。
     *
     * <p>两道闸：反击只能触发一次（rounds &gt;= 2 直接忽略），
     * 且新轮<b>独立计 70 秒</b>（A3 · v34：旧实现还叠了一个「整场 105 秒」的封顶，
     * 反击轮常被提前掐掉；现在两轮各 70 秒、互不共享）。</p>
     */
    public void extend() {
        if (!canStartCounter() || !roundComplete || !player.isAlive() || !target.isAlive()) {
            return;
        }
        // 消耗反击资源：玩家扣一层，生物不消耗（必须在换边前取「本轮守方」）。
        // ★ 2026-12 统一：反击资源一律走玩家持久化 NBT 的 Counters（锦鲤主动 / 酒葫芦同口径），
        //   不再消耗技能卡上的旧版 KEY_COUNTER 印记。
        LivingEntity prevDefender = defenderEntity();
        if (prevDefender instanceof ServerPlayer sp) {
            Counters.take(sp);
            DiceGameMod.LOGGER.info("[星斗场] {} 消耗 1 层反击（剩余 {}）",
                    sp.getName().getString(), Counters.get(sp));
            // 旧档残留的锦鲤「反击」印记在这里一并清掉，避免留下「隐形反击」。
            if (com.besson.dice_game.data.RoleSeals.clearLegacyKoiCounter(sp)) {
                DiceGameMod.LOGGER.info("[星斗场] 锦鲤 {} 技能卡上旧版「反击」印记残留已清除",
                        sp.getName().getString());
            }
        }
        rounds++;
        actionId = NEXT_ACTION.incrementAndGet(); chainId=0;
        originalAttackerId=null; originalDefenderId=null; originalAttack=null; originalDefense=null;
        forwardInput=null; reverseInput=null; directedInput=null; pendingFormula=null; caFormula=null;
        judgeTick=mainStartTick=mainHitTick=mainEndTick=caStartTick=caEndTick=roundCompleteTick=0;
        mainCompletionPublished=roundComplete=pursuitStarted=throwCommitted=deathObserved=false;
        committedPursuitEntries.clear();
        roundReadyPlayers.clear(); firstRoundRequestTick=0L; lastThrowRequestSeq=-1; throwSlot=-1;
        throwStack = ItemStack.EMPTY;
        counterAvailable = false;
        atkRolled = false;
        defRolled = false;
        atkDice = -1;
        defDice = -1;
        dodged = false;
        dodgeFailed = false;
        // 新一轮：双方的牌、点数、锁定全部重置
        usedPointsAtk = 0;
        usedPointsDef = 0;
        // ★ A6：反击轮换边后必须按新攻守身份重算能量上限，防止 PvP 双方拿到对方的上限
        int playerMax = energyMaxOf(player);
        int targetMax = defenderPlayer != null ? energyMaxOf(defenderPlayer) : playerMax;
        if (playerIsAttacker()) {
            pointsAtkMax = playerMax;
            pointsDefMax = targetMax;
        } else {
            pointsAtkMax = targetMax;
            pointsDefMax = playerMax;
        }
        attackerCards.clear();
        defenderCards.clear();
        throwStage = 0;
        koiAttackMode = 0;
        atkLocked = false;
        defLocked = false;
        defReadyNoted = false;   // A7：新轮重置「守方已准备」提醒标记，否则第二轮不会再重算抉择窗口
        atkCardBonus = 0;
        defCardBonus = 0;
        pendingDamage = -1;
        pendingTarget = null;
        pendingApplied = false;
        choiceDeadlineTick = 0L;
        hitDeadlineTick = 0L;
        animHoldUntilTick = 0L;
        animAwaitingTrigger = false;
        attackAnimDuration = ATTACK_ANIM_DEFAULT_SECONDS;
        attackAnimId = "";
        attackAnimHitTick = 0;
        attackAnimTotalTicks = 15;
        // 锦鲤爆回 / CA / 双形态：新一轮全部复位
        koiBakkaiMode = 0;
        koiBakkaiGoldSpent = false;
        mobAttackForm = null;
        attackRanged = false;
        defChoseDefense = false;
        pendingSegments.clear();
        multiHitActive = false;
        koiActor = null;
        bakkaiBaseDamage = 0;


        koiCaQueued = false;
        koiCaPreQueued = false;
        koiCaDirect = false;
        caApplied = false;
        caAnimStarted = false;
        pendingCaDamage = -1;
        pendingCaTarget = null;
        pendingCaSource = null;
        caHoldUntilTick = 0L;
        caDeadlineTick = 0L;
        koiCounterFailed = false;
        // ★ 2026-12：bakkaiUsed（爆回单场限用一次）**故意不重置** —— 换边后双方依旧各自只剩 0 次可用。
        // A3 · v34：新轮独立 70 秒，不再与整场总额做 Math.min 封顶
        deadlineTick = GameClock.now() + MAX_DURATION_TICKS;
        // ★ 2026-12 修复「触发反击（延长战斗）时免疫效果比星斗场结束更早消失」：
        //   免疫的三个来源（FROZEN / DuelTag / IMMUNE_UNTIL）都必须在换边后重新续期，
        //   否则反击轮一旦有别的路径摘掉标签 / 清掉保护，玩家就会在星斗场还没结束时挨打。
        rearmDuelProtection();
        // 保护窗口跟着顺延，否则第二轮会被周围怪物重新锁定
        protectFromAggro();
        // 新一换边后进入新一轮准备窗口（PvP 双方并行 10s，PvE 攻方 10s）
        initPrepWindows(GameClock.now());
        // v34：新一轮的确认窗口要立刻同步给客户端，否则客户端还停在上一轮清零的状态
        broadcastTiming();
        // 协议 v24：换边 + 这一轮掉的血/叠的标记都可能改面板，重算一次下发
        refreshChipAnimModes();
        int[] panel = panelStats(true);
        panel[0] = boostPanelAtk(panel[0]);
        broadcast(new com.besson.dice_game.net.ArenaPanelPayload(
                sid, nextSeq(), panel[0], panel[1], panel[2], panel[3], rounds, actionId,
                panelStats(true)[0], panelStats(true)[2],
                chipAnimModeOf(attackerEntity()), chipAnimModeOf(defenderEntity())));
        // ★ A6：同步反击轮重置后的已用点数与互换后的能量上限
        broadcastEnergy();
        // ★ 2026-12：换边后把「本场爆回已用」状态再同步一次（客户端据此禁用触发与金色描边提示）
        broadcastKoiState();
    }

    /** 开始：冻结双方、清仇恨，并给双方下发打开包。目标不可用时返回 false。 */
    boolean start() {
        // ★ 2026-12：目标正在死亡 / 已被移除（自爆苦力怕等）时绝不开场 —— 否则会发出开战包、
        //   客户端起 BGM，随后又立刻以「目标消失」结束，玩家既没有免疫也污染后续演出状态。
        if (player.isRemoved() || target.isRemoved() || !target.isAlive() || target.isDeadOrDying()) {
            return false;
        }
        // 半血类攻击力加成（活版门 +4 / 三高方块 +8 / 吸血鬼 ×1.15）属于原版 ATTACK_DAMAGE 常驻属性，
        // 必须在 ArenaStats.capture 之前按当前血量对齐一次（幂等，无副作用）。
        com.besson.dice_game.combat.HalfHpAttribute.refresh(player);
        if (target instanceof net.minecraft.server.level.ServerPlayer targetSp) {
            com.besson.dice_game.combat.HalfHpAttribute.refresh(targetSp);
        }
        // 虚拟数值：进场统计一次（生命 = 当前生命 + 黄心），<b>只读快照、不写实体</b>，
        // 之后整场结算只认这份数据，属性被药水/装备/其他模组改动都不影响。
        // ★ 2026-12 修复「反击时双方生命条左右反转」：一律按 attackerEntity() / defenderEntity() 真实攻守取快照。
        ArenaStats.Vitals atkV = ArenaStats.capture(attackerEntity());
        ArenaStats.Vitals defV = ArenaStats.capture(defenderEntity());
        // 与实际进入公式的攻击属性在同一时刻取样，换边不重采。
        durability.capture(player);
        if (defenderPlayer != null) durability.capture(defenderPlayer);
        // v30：先取纯净「局外基础面板」（不含星斗场进场额外攻击），供开场 0.3s 后做「基础 → 额外」两段跳变。
        int[] base = panelStats(false);

        // ======================================================================
        // 「① 进入星斗场时」额外攻击统一收口定格点（位于 capture 之后、panelStats(true) 之前）：
        //   1) 黑市掌权人潜能提前挂悬赏（让后续光灵箭/千金坠立即可见悬赏状态）；
        //   2) 发起方 S0_ENGAGE + PvP 守方对称定格（金苹果/秒仁斧/光灵箭定格、标记附加等）；
        //   3) 售货员潜能「千金坠」（攻守双方对称检查）；
        //   4) ArenaPreStartEvent：女王被动、匿行侦探被动、收容生物随机±2、中华娘运功快照。
        // ======================================================================
        com.besson.dice_game.data.role.BlackMarketBossAdapter.applyOnArenaEngage(player, target);
        com.besson.dice_game.chip.ability.ChipEngine.dispatch(
                com.besson.dice_game.chip.ability.ChipPhase.S0_ENGAGE, player, target);
        if (defenderPlayer != null) {
            com.besson.dice_game.chip.ability.ChipAbilities.engageDefender(defenderPlayer, player);
        }
        applySalesmanQianjin(player, target);
        if (defenderPlayer != null) {
            applySalesmanQianjin(defenderPlayer, player);
        }
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                new com.besson.dice_game.combat.duel.ArenaPreStartEvent(player, target, sid));

        // 进场筹码特殊姿态判定（1=活版门，2=三高方块，3=两者同时触发组合；按位合并整场保持）
        refreshChipAnimModes();
        byte openAtkChipMode = chipAnimModeOf(attackerEntity());
        byte openDefChipMode = chipAnimModeOf(defenderEntity());

        // v24：含全部「① 进入星斗场时」额外攻击的最终开场面板
        int[] rawPanel = panelStats(true);
        int[] panel = new int[]{boostPanelAtk(rawPanel[0]), rawPanel[1], rawPanel[2], rawPanel[3]};
        frozen.addAll(ArenaFreeze.start(level, player, target));
        // 药水时长快照：必须由服务端做（旧实现在客户端，专服/多人下只改本地副本）
        ArenaEffects.snapshot(player);
        ArenaEffects.snapshot(target);
        PursuitLifecycle.pause(player); PursuitLifecycle.pause(target);
        // 整场战斗期间不许怪物锁定任何一方（含被拉进来的生物本身）
        protectFromAggro();
        // ★ 2026-12：免疫（冻结表 / 决斗标签 / 限时免伤）必须覆盖整场星斗场生命周期，
        //   直到 end() 才解除；开场这里先挂一次，换边（extend）时再续期。
        rearmDuelProtection();
        // 只挡「新锁定」不够：开场前就锁定了玩家的怪会带着老目标追过来，先扫一遍
        ArenaFreeze.clearAggroAgainst(player, 64.0);
        if (target != null && target != player) {
            ArenaFreeze.clearAggroAgainst(target, 64.0);
        }
        if (defenderPlayer != null && defenderPlayer != player && defenderPlayer != target) {
            ArenaFreeze.clearAggroAgainst(defenderPlayer, 64.0);
        }
        // 开场准备窗口（PvP 双方并行 10s，PvE 保持攻方 10s）
        initPrepWindows(GameClock.now());
        // 下发界面：攻方 role=0；对手是玩家时，守方 role=1；血量用虚拟数值
        int[] atkHp = {atkV.hp, atkV.maxHp};
        int[] defHp = {defV.hp, defV.maxHp};
        // §135：能量上限 = 基础 3 + 技能卡等级加成
        // 2026-11-12 用户裁定：**守方（怪物）的能量上限与攻方同步** —— 之前用
        // energyBase + mobEnergyBonus 单独算，出现「攻方 3 格、守方 6 格」的错位。
        pointsAtkMax = energyMaxOf(player);
        pointsDefMax = defenderPlayer != null ? energyMaxOf(defenderPlayer) : pointsAtkMax;
        // v35：跨维度对手显示 —— 两端各自填写「自己的对手」名称 / 实体类型 ID / 是否跨维度，
        // 这样对端即使在本维度 getEntity(targetId) 取不到实体，也能显示正确的名字与占位预览，
        // 绝不会再回退到「附近最近的敌对生物」而把路人怪当成对手。
        DiceGameMod.LOGGER.info(
                "[星斗场] 对手信息：攻方侧={} ({}) 跨维度={} / 守方侧={} ({}) 跨维度={}",
                target.getDisplayName().getString(),
                java.util.Objects.toString(
                        net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE
                                .getKey(target.getType()),
                        "unknown"),
                player.level() != target.level(),
                player.getDisplayName().getString(), "minecraft:player",
                defenderPlayer != null && defenderPlayer.level() != player.level());
        int playerOpenRole = forcedDefenderStart ? 1 : 0;
        PacketDistributor.sendToPlayer(player,
                new ArenaOpenPayload(sid, target.getId(), pointsAtkMax, playerOpenRole,
                        atkHp[0], atkHp[1], defHp[0], defHp[1],
                        panel[0], panel[1], panel[2], panel[3],
                        base[0], base[1], base[2], base[3],
                        confirmDeadlineTick, idlePenaltyStacks,
                        // 攻方（role=0）的对手 = target
                        target.getDisplayName().getString(),
                        java.util.Objects.toString(
                                net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE
                                        .getKey(target.getType()),
                                ""),
                        player.level() != target.level(), rounds, actionId, rawPanel[0], rawPanel[2],
                        attackerEntity().getUUID(), defenderEntity().getUUID(), openAtkChipMode, openDefChipMode));
        if (defenderPlayer != null) {
            PacketDistributor.sendToPlayer(defenderPlayer,
                    new ArenaOpenPayload(sid, player.getId(), pointsDefMax, 1,
                            atkHp[0], atkHp[1], defHp[0], defHp[1],
                            panel[0], panel[1], panel[2], panel[3],
                            base[0], base[1], base[2], base[3],
                            confirmDeadlineTick, idlePenaltyStacks,
                            // 守方（role=1）的对手 = 发起者 player（玩家实体，客户端只能画剪影占位）
                            player.getDisplayName().getString(),
                            java.util.Objects.toString(
                                    net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE
                                            .getKey(player.getType()),
                                    ""),
                            defenderPlayer.level() != player.level(), rounds, actionId, rawPanel[0], rawPanel[2],
                            attackerEntity().getUUID(), defenderEntity().getUUID(), openAtkChipMode, openDefChipMode));
        }
        broadcastEnergy();
        DiceGameMod.LOGGER.info("[星斗场] 会话开始 {} 类型={} 发起={} 目标={} 单轮安全阀={}s",
                id, isPvp() ? "PvP" : "PvE", player.getName().getString(),
                target.getName().getString(), MAX_DURATION_TICKS / 20L);
        // §重构第 1 步：打「决斗」标签（闸门唯一真源）+ 发布 E1「进入决斗」事件。
        // 放在最后：走到这里说明冻结、快照、下发全部成功，监听者才能拿到完整状态。
        com.besson.dice_game.combat.duel.DuelTag.mark(player);
        com.besson.dice_game.combat.duel.DuelTag.mark(target);
        if (defenderPlayer != null) {
            com.besson.dice_game.combat.duel.DuelTag.mark(defenderPlayer);
        }
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                new com.besson.dice_game.combat.duel.ArenaStartEvent(player, target, sid));
        return true;
    }


    /** 某个玩家的能量上限（§135） */
    private static int energyMaxOf(net.minecraft.server.level.ServerPlayer p) {
        int role = com.besson.dice_game.data.RoleState.roleIndex(p);
        int level = com.besson.dice_game.data.RoleState.level(p);
        int base = Math.max(1, com.besson.dice_game.config.Skills.energyMax(role, level));
        // role_30 锦鲤：文案「印记满时额外使决斗能量槽上限 +2」——满 4 层才 +2，非满不加。
        if (com.besson.dice_game.data.RoleSeals.isKoi(p)
                && com.besson.dice_game.data.RoleSeals.koiLayers(p)
                        >= com.besson.dice_game.data.RoleSeals.KOI_MAX) {
            base += 2;
        }
        return base;
    }

    /** 结束：恢复双方。幂等。 */
    void end(End reason) {
        if (ended) {
            return;
        }
        finalEndReason = reason;
        boolean presentationExited = exitReadyTick > 0 && GameClock.now() >= exitReadyTick
                && player.serverLevel() == level && reason != End.PLAYER_LEFT
                && reason != End.LEVEL_CHANGED && reason != End.SERVER_STOP;
        exitReadyTick = Math.max(exitReadyTick, GameClock.now());
        ChaseEngine.cancelSession(id, sid, "SESSION_CLOSED");
        PursuitLifecycle.resume(player); PursuitLifecycle.resume(target);
        ended = true;
        // ★ A4：用 try / finally 包裹，确保无论中途哪项结算/恢复抛异常，
        //   虚拟数值释放、实体解冻、DuelTag.unmark 与 ArenaEndEvent 清理都必定执行。
        try {
            // 丢掉虚拟数值：实体此后恢复成普通实体，属性/治疗全部照常
            ArenaStats.release(player);
            ArenaStats.release(target);
            // §B1 筹码 S0 进场定格（金苹果、秒仁斧、光灵箭）与临时属性统一在决斗结束清理，防止跨场残留
            com.besson.dice_game.chip.ability.ChipBattleBuffs.clear(player);
            com.besson.dice_game.chip.ability.ChipAbilities.clearBattleSnapshots(player);
            if (target instanceof net.minecraft.server.level.ServerPlayer targetSp) {
                com.besson.dice_game.chip.ability.ChipBattleBuffs.clear(targetSp);
                com.besson.dice_game.chip.ability.ChipAbilities.clearBattleSnapshots(targetSp);
            }
            if (defenderPlayer != null && defenderPlayer != target) {
                com.besson.dice_game.chip.ability.ChipBattleBuffs.clear(defenderPlayer);
                com.besson.dice_game.chip.ability.ChipAbilities.clearBattleSnapshots(defenderPlayer);
            }
            // 药水时长改回进场值：服务端权威，PvP 双方各自生效
            ArenaEffects.restore(player);
            ArenaEffects.restore(target);
            // 只解冻本场登记的实体并给玩家 1.6 秒离场免伤：
            // 旧实现是全局 releaseAll + stop，会顺手解冻另一场正在进行的战斗。
            int thawed = frozen.size();
            ArenaFreeze.thawAll(level, frozen, ArenaFreeze.EXIT_IMMUNITY_TICKS);
            frozen.clear();
            // 整场用的「长期清仇恨窗口」收缩成离场保护那么短，
            // 否则战斗结束后玩家还能白嫖一分钟不被怪锁定。
            for (UUID pid : participantIds()) {
                ArenaFreeze.calmAfterExit(pid, ArenaFreeze.EXIT_IMMUNITY_TICKS);
            }
            DiceGameMod.LOGGER.info("[星斗场] 会话结束 {} 原因={} 用时={}tick（解冻 {} 个实体）",
                    id, reason.label, elapsedTicks(), thawed);
            // 蓄力完毕（G3）：**决斗结束后**消耗（用户口径：「进入决斗，决斗结束后层数-1，
            // 即此效果消失」）。属性 +5 挂在效果自带的修饰符上，removeEffect 后原版自动摘掉。
            // 放在 end() 而不是 start()：进场就摘会让「打一场决斗」这条路径白拿不到 +5。
            com.besson.dice_game.mobeffect.ChargeReady.consume(player, "决斗结束");
            if (defenderPlayer != null) {
                com.besson.dice_game.mobeffect.ChargeReady.consume(defenderPlayer, "决斗结束");
            }
            // role_06 售货员潜能「千金坠」：决斗结束后等量扣除金币并清理双方 persistentData 键。
            settleSalesmanQianjin(player);
            if (defenderPlayer != null && defenderPlayer != player) {
                settleSalesmanQianjin(defenderPlayer);
            }
            // role_18 网络骇客潜能距离倍率：本场结束即清键（只在本场有效，下一场重新按距离算）。
            player.getPersistentData().remove(com.besson.dice_game.combat.NetHackerDuelDelay.KEY_MULT);
            // §重构第 1 步：摘「决斗」标签 + 发布 E8「退出决斗」事件。
            // 先摘标签再发事件：监听者若又发起决斗，标签不会残留成「自己和自己打」。
            //
            // ⚠ P1-2（致死一击漏记账）：本方法可能由 hurt() 内部的 LivingDeathEvent
            // 同步回调进来，此时 settle() 还没执行到 dealtTotal += applied 那一行。
            // 若在这里立刻跑 ChipBaton.applyOnEnd(player, dealtTotal)，电棍与 ArenaEndEvent
            // 读到的都是「不含最后一击」的旧值（往往少掉最重的一下）。
            // 处理：settling 为真时只打标记，交给 settle() 末尾的 flushEndOnSettle() 补跑。
            if (settling) {
                endDeferred = true;
                DiceGameMod.LOGGER.info(
                        "[星斗场] 致死轮：电棍结算延后到 settle 记账之后（当前 dealtTotal={}）", dealtTotal);
            } else if (!batonSettled) {
                batonSettled = true;
                com.besson.dice_game.chip.ChipBaton.applyOnEnd(player, dealtTotal);
            }
            // ★ 锦鲤龙鳞层数结算（两条规则互斥）：
            //   ① 无论攻守，只要本场通过「爆回」或「CA」击杀过目标 → 战斗结束后立刻清空龙鳞层数；
            //   ② 否则，仅在「自身主动发起决斗」时龙鳞 -1（被反击拉入星斗场作为守方不触发 -1）。
            if (com.besson.dice_game.data.RoleSeals.isKoi(player) && !koiLayerDecSettled) {
                koiLayerDecSettled = true;
                if (koiKillBySpecial) {
                    int curKoi = com.besson.dice_game.data.RoleSeals.koiLayers(player);
                    if (curKoi > 0) {
                        com.besson.dice_game.data.RoleSeals.clear(player,
                                com.besson.dice_game.data.RoleSeals.KEY_KOI);
                        com.besson.dice_game.chip.layer.ChipLayerSync.push(player);
                    }
                    DiceGameMod.LOGGER.info(
                            "[星斗场] 锦鲤 {} 通过爆回 / CA 击杀目标 → 龙鳞层数清空（原 {} 层）",
                            player.getName().getString(), curKoi);
                } else if (!forcedDefenderStart) {
                    int curKoi = com.besson.dice_game.data.RoleSeals.koiLayers(player);
                    if (curKoi > 0) {
                        com.besson.dice_game.data.RoleSeals.add(player,
                                com.besson.dice_game.data.RoleSeals.KEY_KOI, -1,
                                com.besson.dice_game.data.RoleSeals.KOI_MAX);
                        com.besson.dice_game.chip.layer.ChipLayerSync.push(player);
                    }
                }
            }
            // PvP 里锦鲤是被拉入的守方（defenderPlayer）时，同样适用「爆回 / CA 击杀 → 清空龙鳞」；
            // 「-1」规则不适用（不是自身主动发起决斗）。
            if (defenderPlayer != null && koiKillBySpecial
                    && com.besson.dice_game.data.RoleSeals.isKoi(defenderPlayer)) {
                int curDefKoi = com.besson.dice_game.data.RoleSeals.koiLayers(defenderPlayer);
                if (curDefKoi > 0) {
                    com.besson.dice_game.data.RoleSeals.clear(defenderPlayer,
                            com.besson.dice_game.data.RoleSeals.KEY_KOI);
                    com.besson.dice_game.chip.layer.ChipLayerSync.push(defenderPlayer);
                }
                DiceGameMod.LOGGER.info(
                        "[星斗场] 守方锦鲤 {} 通过爆回 / CA 击杀目标 → 龙鳞层数清空（原 {} 层）",
                        defenderPlayer.getName().getString(), curDefKoi);
            }
        } finally {
            try {
                ArenaStats.release(player);
                ArenaStats.release(target);
            } catch (RuntimeException ex) {
                DiceGameMod.LOGGER.error("[星斗场] 结束兜底释放虚拟数值异常 {}", id, ex);
            }
            try {
                if (!frozen.isEmpty()) {
                    ArenaFreeze.thawAll(level, frozen, ArenaFreeze.EXIT_IMMUNITY_TICKS);
                    frozen.clear();
                }
                for (UUID pid : participantIds()) {
                    ArenaFreeze.calmAfterExit(pid, ArenaFreeze.EXIT_IMMUNITY_TICKS);
                }
            } catch (RuntimeException ex) {
                DiceGameMod.LOGGER.error("[星斗场] 结束兜底解冻实体异常 {}", id, ex);
            }
            try {
                com.besson.dice_game.combat.duel.DuelTag.unmark(player);
                com.besson.dice_game.combat.duel.DuelTag.unmark(target);
                if (defenderPlayer != null) {
                    com.besson.dice_game.combat.duel.DuelTag.unmark(defenderPlayer);
                }
            } catch (RuntimeException ex) {
                DiceGameMod.LOGGER.error("[星斗场] 结束兜底摘除决斗标签异常 {}", id, ex);
            }
            FinalPresentationSnapshot presentation = finalPresentationSnapshot();
            try {
                net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                        new com.besson.dice_game.combat.duel.ArenaEndEvent(
                                player, target, sid, reason.label, presentation));
            } catch (RuntimeException ex) {
                DiceGameMod.LOGGER.error("[星斗场] 结束兜底发布 ArenaEndEvent 异常 {}", id, ex);
            }
            try {
                if (!forcedDefenderStart) {
                    com.besson.dice_game.data.role.ChineseGirlSkillAdapter.onDuelEnd(
                            player, presentationExited ? presentation.dealtTotal() : 0, presentation.battleId());
                }
            } catch (RuntimeException ex) {
                DiceGameMod.LOGGER.error("[星斗场] 中华娘退场结算异常 {}", id, ex);
            }
        }
    }

    // ------------------------------------------------------------------
    // 出牌（服务端权威）
    // ------------------------------------------------------------------

    /**
     * 客户端请求打出一张牌。
     *
     * <p>只认「牌 id」这一个意图：类型、点数、是否真在背包里全部服务端校验，
     * 通过后才从背包扣除。PvP 时攻守各算各的点数与牌表。</p>
     */
    void playCard(ServerPlayer who, String cardId) {
        if (ended || !participates(who)) {
            return;
        }
        boolean isAtk = who == attackerEntity();
        if (isAtk ? atkLocked : defLocked) {
            return;   // 该方已确认
        }
        // 爆回已改为单次伤害结算，允许与战斗牌共存（不再互斥拦截）
        CardDef def = CardDefs.byId(cardId);
        if (def == null) {
            DiceGameMod.LOGGER.warn("[星斗场] 未知卡牌 {}", cardId);
            return;
        }
        CardKind want = isAtk ? CardKind.ATTACK : CardKind.DEFENSE;
        if (def.type() != want) {
            DiceGameMod.LOGGER.warn("[星斗场] 卡牌类型不符 {}（{} 应为 {}）",
                    cardId, who.getName().getString(), want);
            return;
        }
        int cost = com.besson.dice_game.data.RoleBonuses.battleCardCost(who, def);
        int used = isAtk ? usedPointsAtk : usedPointsDef;
        int max = isAtk ? pointsAtkMax : pointsDefMax;
        if (used + cost > max) {
            DiceGameMod.LOGGER.warn("[星斗场] 点数不足：{} 已用 {} + {} > {}",
                    who.getName().getString(), used, cost, max);
            return;
        }
        if (!takeCard(who, cardId)) {
            DiceGameMod.LOGGER.warn("[星斗场] {} 背包里没有卡牌 {}",
                    who.getName().getString(), cardId);
            return;
        }
        if (isAtk) {
            usedPointsAtk += cost;
            attackerCards.add(def);
        } else {
            usedPointsDef += cost;
            defenderCards.add(def);
        }
        // §160：决斗中「打出」的能量每满 3 点，给追击施法者 +1 狐火
        com.besson.dice_game.combat.chase.ChaseEngine.onEnergySpent(who, cost);
        if (def.isBuiltin("charge")) {
            giveFullPower(who);
        }
        DiceGameMod.LOGGER.info("[星斗场] {} 出牌 {}（消耗 {}，已用 {}/{}）",
                isAtk ? "攻方" : "守方", cardId, cost,
                isAtk ? usedPointsAtk : usedPointsDef, max);
        // A3 · v34：出牌也算「做出选择」，清掉挂机惩罚（主动行为）
        idlePenaltyStacks = 0;
        // #4：取消「出牌即触发 3 秒加速」——PvP 3 秒缩短仅在任一方点击「准备/搞定」后触发。
        // 出牌即广播：对手的标示牌立刻显示加成（数值一变会自己弹一下）
        broadcastCards();
        broadcastEnergy();   // ★ 2026-11-22：牌面点数变了，同步能量条（否则战斗牌没消耗反馈）
    }

    /** 从背包扣掉一张指定牌 */
    private static boolean takeCard(ServerPlayer who, String cardId) {
        var inv = who.getInventory();
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack st = inv.items.get(i);
            if (st.getItem() instanceof CardItem ci && ci.def().id().equals(cardId)) {
                st.shrink(1);
                inv.setChanged();
                return true;
            }
        }
        return false;
    }

    /** 蓄力：服务端发一张「全力攻击」 */
    private static void giveFullPower(ServerPlayer who) {
        var holder = DiceGameMod.CARDS.get(DiceGameMod.CARDS_KEY_BLAST);
        if (holder == null) {
            return;
        }
        ItemStack bonus = new ItemStack(holder.get());
        // K2：统一走加固后的发物品方法（copy + 检查剩余量 + 清除拾取延迟）
        com.besson.dice_game.tile.TileEffects.give(who, bonus);
    }

    // ------------------------------------------------------------------
    // 骰点
    // ------------------------------------------------------------------

    /**
     * 确认出牌 → 掷本轮攻方骰 A。
     *
     * <p>只掷一次：否则客户端可以反复确认直到掷出 6。</p>
     * <p>PvP 里守方的确认不能替攻方掷骰，所以只接受攻方本人；
     * PvE 反击轮攻方是生物，由玩家（守方）的确认代为触发。</p>
     */
    void confirmAndRoll(ServerPlayer who) {
        if (ended || !participates(who)) {
            return;
        }
        // #4：PvP 并行准备阶段（攻守双方各 10s）：任一方点击准备即锁定己方出牌；
        //     若另一方尚未准备且剩余时间 >= 3s（60 tick）则立即缩为 3s 并广播，否则不变；
        //     双方均就绪后才推进攻方掷骰 → 守方抉择。
        if (isPvp()) {
            if (atkRolled) {
                return;   // 已进入守方抉择阶段，忽略重复确认
            }
            boolean isAtk = (who == attackerEntity());
            long now = GameClock.now();
            long rush = now + RUSH_WINDOW_TICKS;
            if (isAtk) {
                if (atkPrepReady) {
                    return;
                }
                atkPrepReady = true;
                atkLocked = true;
                atkPrepDeadlineTick = 0L;
                idlePenaltyStacks = 0;
                net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                        new com.besson.dice_game.combat.duel.ArenaReadyEvent(
                                com.besson.dice_game.combat.duel.ArenaReadyEvent.Side.ATTACKER,
                                sid, who, attackerEntity(), defenderEntity(), false));
                if (defPrepReady) {
                    rollAttacker(false);
                    return;
                }
                if (defPrepDeadlineTick >= rush) {
                    long before = defPrepDeadlineTick;
                    defPrepDeadlineTick = rush;
                    DiceGameMod.LOGGER.info("[星斗场] PvP 攻方已准备：守方准备窗口缩为 3s（原剩余 {} tick）",
                            before - now);
                }
                confirmDeadlineTick = defPrepDeadlineTick;
                broadcastTiming();
                return;
            } else {
                if (defPrepReady) {
                    return;
                }
                defPrepReady = true;
                defLocked = true;
                defPrepDeadlineTick = 0L;
                idlePenaltyStacks = 0;
                if (atkPrepReady) {
                    rollAttacker(false);
                    return;
                }
                if (atkPrepDeadlineTick >= rush) {
                    long before = atkPrepDeadlineTick;
                    atkPrepDeadlineTick = rush;
                    DiceGameMod.LOGGER.info("[星斗场] PvP 守方已准备：攻方准备窗口缩为 3s（原剩余 {} tick）",
                            before - now);
                }
                confirmDeadlineTick = atkPrepDeadlineTick;
                broadcastTiming();
                return;
            }
        }
        // PvE 保持原逻辑不变
        LivingEntity attacker = attackerEntity();
        boolean attackerIsMob = !(attacker instanceof ServerPlayer);
        if (who != attacker && !attackerIsMob) {
            return;
        }
        if (atkRolled) {
            return;   // 攻方只掷一次
        }
        // §重构第 2 步：E3 攻方准备
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                new com.besson.dice_game.combat.duel.ArenaReadyEvent(
                        com.besson.dice_game.combat.duel.ArenaReadyEvent.Side.ATTACKER,
                        sid, who, attackerEntity(), defenderEntity(), false));
        // 玩家主动确认：主动路径，清挂机惩罚
        rollAttacker(false);
    }

    /**
     * 服务端代确认（倒计时超时触发）。
     *
     * <p>PvE 保持原逻辑；PvP 下按攻/守各自准备截止自动完成超时方的准备，
     * 双方皆就绪后推进攻方掷骰。</p>
     */
    void autoConfirm() {
        autoConfirm(false);
    }

    /** 异常退出 / 强制结算路径用：立即强制双方完成准备并掷骰。 */
    private void forceAutoConfirm() {
        autoConfirm(true);
    }

    private void autoConfirm(boolean forceBoth) {
        if (ended || atkRolled) {
            return;
        }
        if (isPvp()) {
            long now = GameClock.now();
            boolean forcedAny = false;
            boolean atkDue = forceBoth || (!atkPrepReady && atkPrepDeadlineTick > 0L && now >= atkPrepDeadlineTick);
            boolean defDue = forceBoth || (!defPrepReady && defPrepDeadlineTick > 0L && now >= defPrepDeadlineTick);
            if (atkDue && !atkPrepReady) {
                atkPrepReady = true;
                atkLocked = true;
                atkPrepDeadlineTick = 0L;
                forcedAny = true;
                idlePenaltyStacks = Math.min(IDLE_PENALTY_MAX_STACKS, idlePenaltyStacks + 1);
                DiceGameMod.LOGGER.warn("[星斗场] PvP 攻方准备超时，服务端自动准备（挂机惩罚 {} 层）",
                        idlePenaltyStacks);
                net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                        new com.besson.dice_game.combat.duel.ArenaReadyEvent(
                                com.besson.dice_game.combat.duel.ArenaReadyEvent.Side.ATTACKER,
                                sid, null, attackerEntity(), defenderEntity(), true));
            }
            if (defDue && !defPrepReady) {
                defPrepReady = true;
                defLocked = true;
                defPrepDeadlineTick = 0L;
                forcedAny = true;
                idlePenaltyStacks = Math.min(IDLE_PENALTY_MAX_STACKS, idlePenaltyStacks + 1);
                DiceGameMod.LOGGER.warn("[星斗场] PvP 守方准备超时，服务端自动准备（挂机惩罚 {} 层）",
                        idlePenaltyStacks);
            }
            if (atkPrepReady && defPrepReady) {
                rollAttacker(forcedAny);
            } else {
                confirmDeadlineTick = !atkPrepReady ? atkPrepDeadlineTick : defPrepDeadlineTick;
                broadcastTiming();
            }
            return;
        }
        // ★ 2026-12：攻方是生物（PvE 反击轮 / 反击强制开战）时它根本不会发确认包，
        //   「超时」不是玩家挂机 —— 再叠挂机惩罚只会把玩家自己的抉择窗口砍短。
        //   所以只有「攻方是玩家」才计挂机惩罚。
        boolean atkIsMob = !(attackerEntity() instanceof ServerPlayer);
        if (atkIsMob) {
            DiceGameMod.LOGGER.warn("[星斗场] 攻方（生物）{} tick 内无确认包，服务端代掷骰点（不计挂机惩罚）",
                    AUTO_CONFIRM_TICKS);
        } else {
            DiceGameMod.LOGGER.warn("[星斗场] 攻方 {}ms 内未确认，服务端代掷骰点（挂机惩罚 {} → {} 层）",
                    AUTO_CONFIRM_TICKS, idlePenaltyStacks,
                    Math.min(IDLE_PENALTY_MAX_STACKS, idlePenaltyStacks + 1));
            // A3 · v34：被倒计时强制选择 → 挂机惩罚 +1 层（上限 3 层 / -60%）
            idlePenaltyStacks = Math.min(IDLE_PENALTY_MAX_STACKS, idlePenaltyStacks + 1);
        }
        // E3 攻方准备（服务端补发，auto=true）
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                new com.besson.dice_game.combat.duel.ArenaReadyEvent(
                        com.besson.dice_game.combat.duel.ArenaReadyEvent.Side.ATTACKER,
                        sid, null, attackerEntity(), defenderEntity(), true));
        rollAttacker(true);
    }

    /** 准备阶段是否超时（由 ArenaBattles 每 tick 检查） */
    boolean confirmOverdue() {
        if (ended || atkRolled) {
            return false;
        }
        long now = GameClock.now();
        if (isPvp()) {
            return (!atkPrepReady && atkPrepDeadlineTick > 0L && now >= atkPrepDeadlineTick)
                    || (!defPrepReady && defPrepDeadlineTick > 0L && now >= defPrepDeadlineTick);
        }
        return confirmDeadlineTick > 0L && now >= confirmDeadlineTick;
    }

    /**
     * 真正的掷骰（正常确认与服务端兜底共用，保证只掷一次）。
     *
     * @param forced true = 服务端兜底（倒计时强制），false = 玩家主动确认。
     *               只有主动路径会清掉挂机惩罚（A3 · v34）。
     */
    private void rollAttacker(boolean forced) {
        if (!forced) {
            idlePenaltyStacks = 0;   // 主动确认：重置挂机惩罚
        }
        atkLocked = true;
        atkRolled = true;
        atkPrepReady = true;
        defPrepReady = true;
        atkPrepDeadlineTick = 0L;
        defPrepDeadlineTick = 0L;
        confirmDeadlineTick = 0L;
        // v34：确认窗口关闭 + 挂机惩罚层数变化，立刻同步（下一个窗口由下面重开并再发一次）
        broadcastTiming();
        atkDice = level.getRandom().nextInt(6) + 1;
        // §重构第 2 步：E4 攻方骰点（可改骰，枪匠被动是第一个用例）
        com.besson.dice_game.combat.duel.ArenaAttackerRollEvent atkRoll =
                new com.besson.dice_game.combat.duel.ArenaAttackerRollEvent(
                        sid, attackerEntity(), defenderEntity(), atkDice);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(atkRoll);
        atkDice = atkRoll.dice();
        // role_29 收容生物：持印记作为攻方时，首轮骰点强制为 6，之后印记 -1。
        // 放在 ArenaAttackerRollEvent（枪匠改骰）之后、最终赋值之前：把印记的「必为6」作为最强的最终裁定。
        if (attackerEntity() instanceof ServerPlayer atkSpContain) {
            atkDice = com.besson.dice_game.data.role.ContainmentSkillAdapter
                    .forceFirstRoundSixIfSigil(atkSpContain, rounds, atkDice);
        }
        // 风水师/收容生物/占卜少女骰点被动：按本轮实际攻方触发（反击轮可能是对手玩家或怪物，不能写死发起方 player）
        if (attackerEntity() instanceof ServerPlayer atkSpDice) {
            com.besson.dice_game.card.EffectCards.onDicePoint(atkSpDice, atkDice);
        }
        // 2026-11-12：决斗骰点不计入筹码 S1（骰点筹码只认走格用的 1~10 骰子）
        List<BattleMath.Rolled> rolls = BattleMath.rollCards(attackerCards, player);
        atkCardBonus = BattleMath.totalOf(rolls);
        broadcastCards();   // 让守方也能看到攻方的牌面浮动
        broadcastEnergy();   // ★ 2026-11-22：牌面点数变了，同步能量条（否则战斗牌没消耗反馈）
        // A3 · v34 加速（触发点 1/3）：攻方确认 = 一方已做出选择。
        //
        // ★ 必须在<b>新建守方窗口之前</b>调用：本方法接下来会亲手给守方开一个
        //   10s（或按挂机惩罚打折）的抉择窗口，如果先开再夹，守方每轮都只剩 3s ——
        //   （1）规则 2 的 10s 上限与规则 3 的挂机惩罚全部失效；
        //   （2）客户端要播完骰点动画（DICE_ROLL + 0.5s）才显示防御/闪避按钮，
        //       动画本身就会吃掉 3s，守方会在还没看到按钮时被判超时。
        //   所以这里只夹「此刻已经在跑的旧窗口」（正常情况下为 0 → 空操作），
        //   这也正是规则 4 的原话：「另一方剩余时间 >3s 时」才改。
        rushOpponent(true);
        // 守方抉择窗口从此刻开始算（超时由服务端兜底为防御）
        // A3 · v34：窗口 = 10s × (1 − 20% × 惩罚层数)，动画不计入
        long window = choiceWindowTick();
        choiceDeadlineTick = GameClock.now() + window;
        // 双方都要知道 A 与攻方牌值（逐张下发，客户端求和/逐张演出）
        // A3 · v34：增发 choiceDeadlineTick 与 idlePenaltyStacks 供客户端倒计时显示
        broadcast(new ArenaRollPayload(sid, nextSeq(), atkDice, BattleMath.encodeRolls(rolls),
                choiceDeadlineTick, idlePenaltyStacks));
        DiceGameMod.LOGGER.info(
                "[星斗场] 攻方骰点 A={} 牌值合计={}（{} 张）抉择窗口={}ms 惩罚={} 层（服务端）",
                atkDice, atkCardBonus, attackerCards.size(), window, idlePenaltyStacks);
        // H3：若本轮守方已主动发过取消/认输，攻方正常掷骰后立即锁定该守方普通防御，不卡死也不剥夺攻方权
        if (!ended && !defRolled && defenderEntity() instanceof ServerPlayer defSp
                && forfeitRequesters.contains(defSp.getUUID())) {
            lockForfeitedDefenderChoice();
        }
    }

    /** 整场保护：双方都不被周围怪物锁定（覆盖到反击轮） */
    private void protectFromAggro() {
        for (UUID id : participantIds()) {
            ArenaFreeze.calmAfterExit(id, TOTAL_MAX_TICKS);
        }
    }

    /**
     * ★ 2026-12：把「星斗场期间的伤害免疫」重新续期到覆盖整场生命周期。
     *
     * <p>免疫原本有三个来源：{@code ArenaFreeze.FROZEN}（冻结表）、{@code DuelTag}（决斗标签）
     * 与 {@code IMMUNE_UNTIL}（限时免伤）。前两者只在 {@link #start()} 里登记一次，
     * 一旦有别的路径把它们摘掉（例如登录兜底 {@code ArenaSession#onLogin} 的 clearProtection、
     * 另一场战斗的收尾、或触发反击延长战斗），玩家就会在星斗场还没结束时被打。</p>
     *
     * <p>这里在开场与每次换边（{@link #extend()}）时都重挂一遍：标签幂等重打、冻结表补登记、
     * 并给玩家写一段覆盖「本轮剩余时长」的限时免伤 —— 真正的解除只发生在 {@link #end(End)}。</p>
     */
    private void rearmDuelProtection() {
        com.besson.dice_game.combat.duel.DuelTag.mark(player);
        com.besson.dice_game.combat.duel.DuelTag.mark(target);
        if (defenderPlayer != null) {
            com.besson.dice_game.combat.duel.DuelTag.mark(defenderPlayer);
        }
        frozen.addAll(ArenaFreeze.start(level, player, target));
        long cover = Math.max(MAX_DURATION_TICKS, remainingTicks()) + ArenaFreeze.EXIT_IMMUNITY_TICKS;
        ArenaFreeze.grantImmunity(player.getUUID(), cover);
        if (defenderPlayer != null) {
            ArenaFreeze.grantImmunity(defenderPlayer.getUUID(), cover);
        }
    }

    /**
     * 每 20 tick 清一次周围仇恨。
     *
     * <p>{@code LivingChangeTargetEvent} 只能挡「新锁定」，已经锁上的老目标会一直追；
     * 所以战斗期间还要周期性把半径内的老目标清掉。</p>
     */
    void refreshAggro() {
        if (ended) {
            return;
        }
        ArenaFreeze.clearAggroAgainst(player, 32.0);
        if (target != null && target != player) {
            ArenaFreeze.clearAggroAgainst(target, 32.0);
        }
        if (defenderPlayer != null && defenderPlayer != player && defenderPlayer != target) {
            ArenaFreeze.clearAggroAgainst(defenderPlayer, 32.0);
        }
    }

    /** 本场所有参与者的 UUID（玩家 + 目标） */
    private java.util.List<UUID> participantIds() {
        java.util.List<UUID> ids = new ArrayList<>(3);
        ids.add(player.getUUID());
        if (defenderPlayer != null) {
            ids.add(defenderPlayer.getUUID());
        }
        if (target != null) {
            ids.add(target.getUUID());
        }
        return ids;
    }

    /**
     * 这个实体是不是本场的参与者（含 PvP 双方与被打的目标）。
     *
     * <p>用来判断一次星斗伤害该不该放行：只有本场双方互相打才放行，
     * 场外的人（哪怕拿着效果牌）打进来一律拦掉。</p>
     */
    public boolean involves(net.minecraft.world.entity.Entity entity) {
        return entity != null && !ended && participantIds().contains(entity.getUUID());
    }

    /** 生物守方服务端权威抉择：复用 BattleRules 同一规则，杜绝攻方客户端改包篡改生物防御/闪避。 */
    private static boolean mobChoosesDefense(LivingEntity def) {
        BattleState st = new BattleState();
        st.defEntity = def;
        return new BattleRules(st).mobChoosesDefense();
    }

    /**
     * 守方抉择 → 掷守方骰 B 并判定闪避。
     *
     * <p>B 必须在抉择之后才掷：否则守方可以先看到 B 再决定。</p>
     */
    void choose(ServerPlayer who, boolean defense) {
        choose(who, defense, 0);
    }

    void choose(ServerPlayer who, boolean defense, int koiMode) {
        if (ended || defRolled || !atkRolled) {
            return;
        }
        LivingEntity def = defenderEntity();
        final boolean actualDefense;
        final ServerPlayer readyActor;
        final boolean auto;
        int effectiveKoiMode = 0;
        if (def instanceof ServerPlayer dp) {
            if (who != dp) {
                return;
            }
            actualDefense = defense;
            readyActor = who;
            auto = false;
            if (koiMode != 0 && koiMode != 1) {
                DiceGameMod.LOGGER.warn(
                        "[星斗场] 拒绝非法锦鲤守方模式值 koiMode={}（仅允许 0=常规 / 1=长按反攻），按常规结算：{}",
                        koiMode, dp.getName().getString());
            } else if (!defense && koiMode == 1 && !ambushPlayed()
                    && com.besson.dice_game.data.RoleSeals.isKoi(dp)
                    && com.besson.dice_game.data.RoleSeals.koiLayers(dp) >= KongfuTrigger.DRUNK_THRESHOLD) {
                // ★ 2026-12：爆回单场限用一次，且仅接受客户端长按闪避显式发出的 koiMode == 1
                if (bakkaiUsed.contains(dp.getUUID())) {
                    DiceGameMod.LOGGER.warn(
                            "[星斗场] {} 本场已使用过爆回，拒绝再次反攻（按普通闪避结算）",
                            dp.getName().getString());
                } else {
                    effectiveKoiMode = 1;
                    bakkaiUsed.add(dp.getUUID());
                }
            }
        } else {
            if (who != player) {
                return;
            }
            actualDefense = mobChoosesDefense(def);
            if (defense != actualDefense) {
                DiceGameMod.LOGGER.warn(
                        "[星斗场] 拦截客户端越权指定生物守方抉择：{} 上报 defense={}，服务端强制按规则 {}",
                        who.getName().getString(), defense, actualDefense ? "防御" : "闪避");
            }
            readyActor = null;
            auto = true;
        }
        this.koiAttackMode = effectiveKoiMode;
        if (effectiveKoiMode > 0) {
            // ★ 2026-12：守方反攻已登记「本场爆回已用」，立刻同步给双方（客户端据此禁用再次触发）
            broadcastKoiState();
        }
        // §重构第 2 步：E3 守方准备
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                new com.besson.dice_game.combat.duel.ArenaReadyEvent(
                        com.besson.dice_game.combat.duel.ArenaReadyEvent.Side.DEFENDER,
                        sid, readyActor, attackerEntity(), defenderEntity(), auto));
        rushOpponent(false);
        judge(actualDefense, false);
    }

    /**
     * 面板预览用的攻方基础攻击折算：把 role_18 网络骇客潜能「距离加伤」倍率折进面板攻击。
     *
     * <p>★ 2026-12（本次）：骇客增伤与投掷已统一到「1. 开战前」Σ百分比窗口，
     * 投掷部分由 {@link #setThrowState} 自己叠加；本方法只处理骇客那一段，供开场 / 换边的
     * 面板下发复用，保证「基础攻击数值」在潜能生效时同步变化（客户端播弹跳动画）。</p>
     */
    private int boostPanelAtk(int baseAtk) { return displayBaseAttack(baseAtk,0,0); }

    private int displayBaseAttack(int raw,int stage,int bakkai) {
        return BattleRules.calculate(new DamageInput(raw,0,0,
                new DefenseBreakdown(0,0,0,0,DefenseOutcome.DEFEND,false),
                Math.max(0,hackerPotentialMultiplier()-1)+BattleRules.throwPercent(stage)+BattleRules.bakkaiPercent(bakkai),
                0,false,new NormalModifiers(0,0,1),false)).baseAttack();
    }

    /** 攻方在准备阶段长按准备按钮切换投掷状态（0=普通，1=投掷 115%，2=蓄力投掷 130%）。 */
    void setThrowState(ServerPlayer who, ArenaThrowStatePayload request) {
        boolean accepted=matches(request.sid(),request.round(),request.actionId()) && !atkRolled && !atkLocked
                && who==attackerEntity() && request.requestSeq()>lastThrowRequestSeq && koiBakkaiMode==0;
        if (accepted) {
            lastThrowRequestSeq=request.requestSeq();
            int stage=Math.max(0,Math.min(2,request.stage()));
            if(stage>0 && !WeaponCategory.isArenaEngageWeapon(who.getMainHandItem())) stage=0;
            throwStage=stage;
        }
        PacketDistributor.sendToPlayer(who,new ArenaThrowAckPayload(sid,nextSeq(),rounds,actionId,request.requestSeq(),accepted,throwStage,koiBakkaiMode));
        if(accepted) broadcastThrowPanels();
    }
    private void broadcastThrowPanels() {
        int[] v=panelStats(true);
        byte atkChip=chipAnimModeOf(attackerEntity()), defChip=chipAnimModeOf(defenderEntity());
        for(ServerPlayer who : defenderPlayer==null ? List.of(player) : List.of(player,defenderPlayer)) {
            int visible=who==attackerEntity() || throwStage==2 ? throwStage : 0;
            int atk=displayBaseAttack(v[0],visible,koiBakkaiMode);
            PacketDistributor.sendToPlayer(who,new ArenaPanelPayload(sid,nextSeq(),atk,v[1],v[2],v[3],rounds,actionId,v[0],v[2],atkChip,defChip));
        }
    }

    /** 刷新双方筹码特殊姿态（按位合并持久保持整场：1=活版门，2=三高方块，3=三高方块+活版门组合）。 */
    private void refreshChipAnimModes() {
        playerChipAnimMode = (byte) (playerChipAnimMode | computeChipAnimMode(player));
        if (defenderPlayer != null) {
            defenderChipAnimMode = (byte) (defenderChipAnimMode | computeChipAnimMode(defenderPlayer));
        }
    }

    private byte chipAnimModeOf(LivingEntity e) {
        if (e == null) {
            return BattleState.CHIP_ANIM_NONE;
        }
        if (e == player) {
            return playerChipAnimMode;
        }
        if (e == defenderPlayer) {
            return defenderChipAnimMode;
        }
        return BattleState.CHIP_ANIM_NONE;
    }

    private static byte computeChipAnimMode(LivingEntity e) {
        if (!(e instanceof ServerPlayer sp) || sp.isRemoved()) {
            return BattleState.CHIP_ANIM_NONE;
        }
        if (!CombatConditions.belowHalfHpOrForced(sp)) {
            return BattleState.CHIP_ANIM_NONE;
        }
        List<String> equipped = com.besson.dice_game.chip.ChipLoadout.equippedIds(sp);
        byte mode = BattleState.CHIP_ANIM_NONE;
        if (equipped.contains(HalfHpAttribute.CHIP_MOUTHGUARD)) {
            mode |= BattleState.CHIP_ANIM_TRAPDOOR;
        }
        if (equipped.contains(HalfHpAttribute.CHIP_ADRENALINE)) {
            mode |= BattleState.CHIP_ANIM_THREE_DIRT;
        }
        return mode;
    }

    private static void applySalesmanQianjin(ServerPlayer sp, LivingEntity opponent) {
        if (sp == null || opponent == null) {
            return;
        }
        if (com.besson.dice_game.data.RoleState.roleIndex(sp)
                    == com.besson.dice_game.data.RoleSeals.ROLE_SALESMAN
                && com.besson.dice_game.data.RoleSeals.get(sp,
                        com.besson.dice_game.data.RoleSeals.KEY_QIANJIN) > 0
                && com.besson.dice_game.mobeffect.Bounty.has(opponent)) {
            com.besson.dice_game.data.RoleSeals.clear(sp,
                    com.besson.dice_game.data.RoleSeals.KEY_QIANJIN);
            int coins = Math.max(0, com.besson.dice_game.data.Coins.get(sp));
            int bonus = (int) Math.ceil(coins * 0.20D);
            sp.getPersistentData().putInt("dice_game_salesman_atk", bonus);
            sp.getPersistentData().putInt("dice_game_salesman_owed", bonus);
            com.besson.dice_game.chip.layer.ChipLayerSync.push(sp);
            DiceGameMod.LOGGER.info(
                    "[技能] 售货员 {} 「千金坠」生效：目标 {} 持悬赏，本次攻击 +{}（金币 {} 的 20%，战后扣）",
                    sp.getName().getString(), opponent.getName().getString(), bonus, coins);
        }
    }

    private static void settleSalesmanQianjin(ServerPlayer sp) {
        if (sp == null) {
            return;
        }
        int salesmanOwed = sp.getPersistentData().getInt("dice_game_salesman_owed");
        if (salesmanOwed > 0) {
            int paid = com.besson.dice_game.data.Coins.take(sp, salesmanOwed);
            sp.displayClientMessage(net.minecraft.network.chat.Component
                    .literal("「千金坠」结算：扣除 " + paid + " 奖金（本次加攻 +" + salesmanOwed + "）")
                    .withStyle(net.minecraft.ChatFormatting.GOLD), false);
            DiceGameMod.LOGGER.info("[技能] 售货员 {} 「千金坠」战后扣币 {}（应扣 {}）",
                    sp.getName().getString(), paid, salesmanOwed);
        }
        sp.getPersistentData().remove("dice_game_salesman_atk");
        sp.getPersistentData().remove("dice_game_salesman_owed");
    }

    /** 本轮攻方是否按远程结算（统一走 {@link RangedAttackJudge}，判定在 judge() 里定格）。 */
    public boolean isAttackerRangedNow() {
        return attackRanged;
    }
    // ------------------------------------------------------------------
    // 锦鲤「爆回」多段伤害 / CA 衔接（服务端权威）
    // ------------------------------------------------------------------

    /** 爆回多段段数 = 爆回动画击打段数（前段轻击 + 最后一击），二者严格一致。 */
    public static int bakkaiHitCount() {
        return KongfuTrigger.BAKKAI.subHitSeconds().length + 1;
    }

    /** 普通爆回增伤倍率：+10%（110%）。 */
    public static final double BAKKAI_NORMAL_PCT = 1.10D;
    /** 金色强化爆回（消耗 2 方块值）增伤倍率：+15%（115%）。 */
    public static final double BAKKAI_GOLD_FIRST_PCT = 1.15D;
    /** 爆回最后一击固定倍率 90%。 */
    public static final double BAKKAI_LAST_PCT = 0.90D;
    /** 爆回第 2 段起每段递减 10%。 */
    public static final double BAKKAI_STEP_PCT = 0.10D;
    /** 守方防御时每段可用 1 方块值把该段伤害压到 1%。 */
    public static final double BAKKAI_BLOCK_MITIGATION_PCT = 0.01D;
    /** 爆回期间衔接 CA 需要消耗的方块值。 */
    public static final int KOI_CA_BLOCK_COST = 18;
    /**
     * ★ 2026-12：CA 的伤害效果 = 此次最终攻击力 +25%。
     *
     * <p>归入「2. 开战后」窗口：与战斗牌「全力」、中华娘「运功」的增伤百分比<b>加算</b>，
     * 再作为开战后乘算倍率统一参与最终攻击力 / 伤害计算（不再对基准伤害独立 ×1.25）。</p>
     */
    public static final double KOI_CA_BONUS_PCT = 0.25D;
    /** 金色强化爆回需要消耗的方块值。 */
    public static final int KOI_GOLD_BLOCK_COST = 2;

    /**
     * 爆回第 {@code index} 段的倍率（0 起算）。
     *
     * <ul>
     *   <li>首段：普通爆回 110%、金色强化 115%；</li>
     *   <li>第 2 段起：每段 -10%（90% / 80% / 70% / 60% / 50%）；</li>
     *   <li>最后一击：固定 90%。</li>
     * </ul>
     */
    public static double bakkaiSegmentPct(int index, int hits, boolean golden) {
        double first = golden ? BAKKAI_GOLD_FIRST_PCT : BAKKAI_NORMAL_PCT;
        if (index <= 0) {
            return first;
        }
        if (index >= hits - 1) {
            return BAKKAI_LAST_PCT;
        }
        return Math.max(0.10D, first - BAKKAI_STEP_PCT * index);
    }

    /**
     * 守方反击方向的爆回基准伤害：复用星斗场公式（保底 1、Σ百分比、flat 减伤、独立乘数、
     * 守方防御最终数值相减），只是把攻 / 守实体对调成「锦鲤本人 → 对手」。
     */
    private int computeCounterFormulaDamage(ServerPlayer koi, LivingEntity victim) {
        reverseInput = prepareDirection(koi, victim, true);
        directedInput = reverseInput;
        pendingFormula = BattleRules.calculate(withBaseBonus(reverseInput, BattleRules.bakkaiPercent(koiAttackMode)));
        return pendingFormula.formulaDamage();
    }

    /**
     * 锦鲤主动爆回准备状态（0 = 取消 / 未开启，1 = 爆回，2 = 金色强化爆回）。
     *
     * <p>规则：</p>
     * <ul>
     *   <li>仅「自己是本轮攻方 + 龙鳞层数 ≥ 3」可用；</li>
     *   <li>开启后本轮不能再用战斗牌，且<b>已放置的战斗牌自动归还</b>；</li>
     *   <li>金色强化消耗 2 方块值；取消 / 降级时原路退还；</li>
     *   <li>可随时再点一次按钮取消。</li>
     * </ul>
     */
    void setKoiBakkaiMode(ServerPlayer who, int mode) {
        if (ended || atkRolled || atkLocked) {
            return;
        }
        if (who == null || who != attackerEntity() || !participates(who)) {
            return;
        }
        if (!com.besson.dice_game.data.RoleSeals.isKoi(who)
                || com.besson.dice_game.data.RoleSeals.koiLayers(who)
                        < KongfuTrigger.DRUNK_THRESHOLD) {
            return;   // 层数门槛：龙鳞 ≥ 3 才有爆回 / CA
        }
        int clamped = Math.max(0, Math.min(2, mode));
        if (clamped == koiBakkaiMode) {
            return;
        }
        // ★ 2026-12：爆回单场限用一次 —— 本场已经用过的玩家一律拒绝「重新开启」（服务端强校验）。
        //   1 → 2 的金色强化升级属于同一次使用，不受限制。
        if (clamped > 0 && koiBakkaiMode <= 0 && bakkaiUsed.contains(who.getUUID())) {
            DiceGameMod.LOGGER.warn("[星斗场] {} 本场已使用过爆回，拒绝再次开启",
                    who.getName().getString());
            return;
        }
        // ★ 2026-12 操作方式调整：爆回改为「长按准备按钮开启」，<b>开启后无法取消</b>。
        //   任何取消 / 降级请求（mode = 0）一律拒绝，只允许 0 → 1 与 1 → 2（继续长按升级为金色强化）。
        if (koiBakkaiMode > 0 && clamped < koiBakkaiMode) {
            DiceGameMod.LOGGER.info("[星斗场] 锦鲤 {} 已开启爆回（{}），拒绝取消/降级请求",
                    who.getName().getString(), koiBakkaiMode);
            return;
        }
        // 升级到金色强化时先把上一档已经扣掉的方块值退回（只可能发生在 1 → 2）
        if (koiBakkaiGoldSpent) {
            com.besson.dice_game.chip.layer.LayerStore.refund(who,
                    com.besson.dice_game.chip.layer.LayerKind.BLOCK, KOI_GOLD_BLOCK_COST);
            koiBakkaiGoldSpent = false;
        }
        if (clamped == 2) {
            if (com.besson.dice_game.chip.layer.LayerStore.canAfford(who,
                    com.besson.dice_game.chip.layer.LayerKind.BLOCK, KOI_GOLD_BLOCK_COST)) {
                int spent = com.besson.dice_game.chip.layer.LayerStore.spend(who,
                        com.besson.dice_game.chip.layer.LayerKind.BLOCK, KOI_GOLD_BLOCK_COST);
                if (spent >= KOI_GOLD_BLOCK_COST) {
                    koiBakkaiGoldSpent = true;
                } else {
                    // 只扣到一部分（方块值含不可消耗的基础段）：退回并降级为普通爆回
                    com.besson.dice_game.chip.layer.LayerStore.refund(who,
                            com.besson.dice_game.chip.layer.LayerKind.BLOCK, spent);
                    clamped = 1;
                }
            } else {
                clamped = 1;
            }
        }
        this.koiBakkaiMode = clamped;
        if(clamped>0) throwStage=0;
        PacketDistributor.sendToPlayer(who,new ArenaThrowAckPayload(sid,nextSeq(),rounds,actionId,lastThrowRequestSeq,true,throwStage,koiBakkaiMode));
        broadcastThrowPanels();
        if (clamped > 0) {
            bakkaiUsed.add(who.getUUID());   // ★ 2026-12：开启即登记「本场爆回已用」
        }
        DiceGameMod.LOGGER.info("[星斗场] 锦鲤 {} 爆回准备状态 → {}（{}）",
                who.getName().getString(), clamped,
                clamped == 2 ? "金色强化，已消耗 2 方块值" : (clamped == 1 ? "爆回" : "取消"));
        broadcastKoiState();
    }
    /** 开启爆回时把本轮已放置的战斗牌原样还给玩家（并清空本轮攻方牌表与点数）。 */
    private void returnPlacedAttackCards(ServerPlayer who) {
        if (attackerCards.isEmpty() && usedPointsAtk == 0) {
            return;
        }
        int returned = 0;
        for (CardDef d : attackerCards) {
            var holder = DiceGameMod.cardItem(d.id());
            if (holder == null) {
                continue;
            }
            com.besson.dice_game.tile.TileEffects.give(who, new ItemStack(holder.get()));
            returned++;
        }
        attackerCards.clear();
        usedPointsAtk = 0;
        atkCardBonus = 0;
        DiceGameMod.LOGGER.info("[星斗场] 开启爆回：归还 {} 张战斗牌并清空本轮攻方牌表", returned);
        broadcastCards();
        broadcastEnergy();
    }

    /**
     * 爆回动画期间衔接 CA：消耗 {@link #KOI_CA_BLOCK_COST} 方块值，
     * 在爆回最后一击定格结束后无缝播放 CA 动画并结算 CA 伤害。
     *
     * <p>★ 2026-12 起本入口<b>只服务守方反击爆回</b>：攻方走「准备阶段连续长按预约 CA」→
     * 判定时由 {@link #judge} 直接下发并播放 CA（{@link #koiCaDirect}），不播爆回。
     * 攻方普通爆回期间点 CA 按钮不再生效（服务端直接拒收，见 {@link #koiActorIsCounter}）。</p>
     */
    public void requestKoiCa(ServerPlayer who) {
        if (ended || mainCompletionPublished || (mainStartTick>0 && GameClock.now()>mainStartTick+41) || !multiHitActive || koiCaQueued || koiActor == null || who == null || who != koiActor) {
            return;
        }
        // ★ 2026-12：只有「守方反击爆回」期间允许爆回衔接 CA；攻方主动爆回期间一律拒收。
        if (!koiActorIsCounter()) {
            DiceGameMod.LOGGER.info("[星斗场] 锦鲤 {} 为攻方主动爆回，期间不允许再衔接 CA（已拒收）",
                    who.getName().getString());
            return;
        }
        if (!com.besson.dice_game.data.RoleSeals.isKoi(who)
                || com.besson.dice_game.data.RoleSeals.koiLayers(who)
                        < KongfuTrigger.DRUNK_THRESHOLD) {
            return;
        }
        // ★ 2026-12 防浪费：爆回本身已经（会）击杀守方 → 不播 CA、也不扣方块值。
        //   「已启用 CA 按钮但爆回已经打死」时再扣 18 方块值等于白花，这里在扣之前就拦掉。
        if (bakkaiAlreadyLethal()) {
            DiceGameMod.LOGGER.info("[星斗场] 锦鲤 {} 的爆回已足以击杀目标，CA 请求被拒（不消耗方块值）",
                    who.getName().getString());
            return;
        }
        if (!payKoiCaCost(who)) {
            return;   // 方块值不足 18：按钮不出现 / 请求被拒
        }
        koiCaQueued = true;
        // ★ 2026-12：CA 的效果 = 此次最终攻击力 +25%，且归入「2. 开战后」窗口：
        //   与战斗牌「全力」、中华娘「运功」的增伤百分比加算后，作为开战后乘算倍率统一乘算。
        pendingCaDamage = computeKoiCaDamage();
        pendingCaTarget = pendingTarget;
        pendingCaSource = pendingSource;
        caApplied = false;
        caAnimStarted = false;
        // 兜底：客户端迟迟不起播 CA 也照常结算（6 秒）
        caDeadlineTick = GameClock.now() + HIT_ACK_TIMEOUT_TICKS + KongfuTrigger.CA.hitTick();
        DiceGameMod.LOGGER.info("[星斗场] 锦鲤 {} 爆回衔接 CA：消耗 {} 方块值，CA 伤害={}",
                who.getName().getString(), KOI_CA_BLOCK_COST, pendingCaDamage);
        broadcastKoiState();
    }

    /**
     * 扣 CA 的 {@link #KOI_CA_BLOCK_COST} 方块值（不足 / 只扣到一部分时原路退回并返回 false）。
     *
     * <p>「爆回衔接 CA」与「攻方直出 CA」共用同一套扣费口径。</p>
     */
    private boolean payKoiCaCost(ServerPlayer who) {
        if (!com.besson.dice_game.chip.layer.LayerStore.canAfford(who,
                com.besson.dice_game.chip.layer.LayerKind.BLOCK, KOI_CA_BLOCK_COST)) {
            return false;
        }
        int spent = com.besson.dice_game.chip.layer.LayerStore.spend(who,
                com.besson.dice_game.chip.layer.LayerKind.BLOCK, KOI_CA_BLOCK_COST);
        if (spent < KOI_CA_BLOCK_COST) {
            com.besson.dice_game.chip.layer.LayerStore.refund(who,
                    com.besson.dice_game.chip.layer.LayerKind.BLOCK, spent);
            return false;
        }
        return true;
    }

    /** 本轮爆回发起者是否为「守方反击爆回」（否则是攻方主动爆回 / 无爆回）。 */
    private boolean koiActorIsCounter() {
        return multiHitActive && koiActor != null && koiActor == defenderEntity();
    }

    /**
     * CA 伤害：把 {@link #KOI_CA_BONUS_PCT} 并入「2. 开战后」窗口后重跑本轮公式。
     *
     * <p>基准是本轮爆回那份公式快照（{@link #directedInput}）：CA 不再对
     * {@link #bakkaiBaseDamage} 独立 ×1.25，而是与全力 / 运功在同一个窗口里加算，
     * 保证最终伤害公式严格符合「1. 开战前 / 2. 开战后 / 3. 结算时」3 窗口结构。</p>
     */
    private int computeKoiCaDamage() {
        if (directedInput == null) throw new IllegalStateException("CA requires frozen direction");
        DamageInput i=directedInput;
        caFormula=BattleRules.calculate(new DamageInput(i.rawBaseAttack(),i.cardAttack(),i.attackDice(),i.defense(),
                i.baseAttackPercent(),i.attackTotalPercent()+KOI_CA_BONUS_PCT,i.fullPower(),i.normal(),i.immune()));
        return caFormula.formulaDamage();
    }

    /**
     * ★ 2026-12：攻方「开启爆回后再次长按准备按钮」→ <b>预约 CA</b>（本轮只播 CA、不播爆回）。
     *
     * <p>准备阶段还没有判定，所以不能当场扣 {@link #KOI_CA_BLOCK_COST} 方块值；这里只登记意图，
     * 真正的扣费 / 回退由本轮 {@link #judge} 完成：
     * 方块值够 → 直接下发并播放 CA（{@link #koiCaDirect}），跳过爆回动画与爆回段伤害；
     * 方块值不够 → 安全回退为普通爆回并提示玩家。</p>
     *
     * <p>预约时先做一次方块值预检：不足 18 直接拒绝（客户端同样会提示），避免玩家白等一轮。</p>
     */
    public void armKoiCaAhead(ServerPlayer who) {
        if (ended || atkRolled || atkLocked || who == null || who != attackerEntity() || !participates(who)) {
            return;
        }
        if (koiBakkaiMode <= 0) {
            return;   // 必须先开启爆回
        }
        if (!com.besson.dice_game.data.RoleSeals.isKoi(who)
                || com.besson.dice_game.data.RoleSeals.koiLayers(who)
                        < KongfuTrigger.DRUNK_THRESHOLD) {
            return;
        }
        if (koiCaPreQueued) {
            return;
        }
        if (!com.besson.dice_game.chip.layer.LayerStore.canAfford(who,
                com.besson.dice_game.chip.layer.LayerKind.BLOCK, KOI_CA_BLOCK_COST)) {
            // 方块值不足 18：静默拒绝预约（判定时仍会再校验一次并安全回退为爆回）
            DiceGameMod.LOGGER.info("[星斗场] 锦鲤 {} 方块值不足 {}，拒绝预约 CA",
                    who.getName().getString(), KOI_CA_BLOCK_COST);
            return;
        }
        koiCaPreQueued = true;
        DiceGameMod.LOGGER.info("[星斗场] 锦鲤 {} 已开启爆回并再次长按 → 预约 CA（判定时扣 {} 方块值，本轮只播 CA）",
                who.getName().getString(), KOI_CA_BLOCK_COST);
        broadcastKoiState();
    }

    /**
     * 本轮爆回伤害是否已经（或必然）击杀目标 —— 用于「CA 防浪费」判定。
     *
     * <p>三种情况都算：目标已经死了 / 目标不在虚拟表里 / 公式伤害 ≥ 目标当前虚拟血量。</p>
     */
    private boolean bakkaiAlreadyLethal() {
        LivingEntity victim = pendingTarget;
        if (victim == null || !victim.isAlive()) {
            return true;
        }
        if (pendingDamage <= 0) {
            return false;
        }
        ArenaStats.Vitals v = ArenaStats.get(victim);
        if (v == null) {
            return false;   // 拿不到虚拟血量：不拦，照旧走 CA（由 settleCa 兜底）
        }
        return pendingDamage >= v.hp;
    }

    /**
     * 把已经扣掉的 CA 方块值原路退还给发起者，并撤掉排队状态（爆回已击杀 / 目标已死时用）。
     *
     * <p>★ 2026-12：攻方直出 CA 时本轮没有爆回伤害，目标若在结算前已死（别的路径打死 / 被强制收尾），
     * 同样退还 18 方块值并撤掉 CA，不让玩家白花。</p>
     */
    private void refundKoiCa() {
        if (koiActor != null) {
            com.besson.dice_game.chip.layer.LayerStore.refund(koiActor,
                    com.besson.dice_game.chip.layer.LayerKind.BLOCK, KOI_CA_BLOCK_COST);
            DiceGameMod.LOGGER.info("[星斗场] 目标已死（{}）：退还锦鲤 {} 的 {} 方块值，不播放 CA",
                    koiCaDirect ? "攻方直出 CA" : "爆回已击杀目标",
                    koiActor.getName().getString(), KOI_CA_BLOCK_COST);
        }
        koiCaQueued = false;
        pendingCaDamage = -1;
        caAnimStarted = false;
        caHoldUntilTick = 0L;
        caDeadlineTick = 0L;
        broadcastKoiState();
    }

    /**
     * 客户端起播 CA 动画：把 CA 命中点对齐到「现在 + CA 主命中 tick」。
     *
     * <p>两种来源共用：守方反击「爆回 → CA 衔接」与 ★ 2026-12 攻方「直出 CA」。</p>
     */
    public void startCaAnim(ServerPlayer who) {
        if(ended || !koiCaQueued || caAnimStarted || who!=koiActor) return;
        long earliest=koiCaDirect?judgeTick+10:mainStartTick>0?mainStartTick+41:Long.MAX_VALUE;
        if(earliest==Long.MAX_VALUE) return;
        if(!koiCaDirect && GameClock.now()<earliest) return;
        startSegment(2,Math.max(GameClock.now(),earliest));
    }

    /** CA 命中点到了（由 tick 驱动）。 */
    boolean caHitDue() {
        return !ended && koiCaQueued && !caApplied && pendingCaDamage >= 0
                && caHoldUntilTick > 0L && GameClock.now() >= caHoldUntilTick;
    }

    /** CA 回执超时兜底（客户端卡住 / 不发包也照常结算）。 */
    boolean caOverdue() {
        return !ended && koiCaQueued && !caApplied && pendingCaDamage >= 0
                && caDeadlineTick > 0L && GameClock.now() >= caDeadlineTick;
    }

    /** 结算 CA 伤害（幂等）。跳过受击无敌帧，走星斗伤害出口。 */
    void settleCa() {
        if (ended || !koiCaQueued || caApplied || !caAnimStarted || GameClock.now()<caHoldUntilTick || pendingCaDamage < 0 || pendingCaTarget == null) {
            return;
        }
        caApplied = true;
        caHoldUntilTick = 0L;
        caDeadlineTick = 0L;
        // ★ 2026-12 防浪费：排队之后爆回才把守方打死（按钮按下时还没死）→ 不播 CA、退还 18 方块值。
        //   ⚠ 只对「守方反击爆回衔接 CA」成立：攻方直出 CA 时本轮根本没有爆回伤害，
        //   目标若此时已死说明是别的路径打死的，同样退还（不吃玩家 18 方块值）。
        if (!pendingCaTarget.isAlive()) {
            refundKoiCa();
            return;
        }
        // ★ 2026-12（本次）：CA 结算期间（hurt() 内会同步触发 LivingDeathEvent → ArenaBattles.end）
        //   必须先把「延后结束」闸门拉上，否则击杀当帧就会结束战斗、把 CA 收招掐掉。
        caKillGuard = true;
        settling = true;
        boolean caKillDeferring = false;
        try {
            // 直出 CA 没有普通 settle，衔接 CA 则与爆回共用一次攻击。
            if (koiCaDirect && (!abnormalEnd || mainStartTick > 0)) durability.attack(pendingCaSource, pendingCaTarget);
            int dmg = pendingCaDamage;
            // 跳过受击无敌帧：CA 紧接在爆回多段之后，必须保证这一击生效
            pendingCaTarget.invulnerableTime = 0;
            int applied = ArenaDamage.applyResolved(pendingCaTarget, pendingCaSource, caFormula.withFormulaDamage(dmg));
            boolean killed = !pendingCaTarget.isAlive();
            caKillDeferring = killed;
            int credited = killed ? dmg : applied;
            dealtTotal += Math.max(0, credited);
            if (pendingCaSource instanceof ServerPlayer sp) {
                com.besson.dice_game.chip.ability.ChipEngine.dispatchPost(sp, pendingCaTarget, credited);
            }
            // ★ 2026-12（本次）：CA 击杀 **不再** 置 koiKillBySpecial —— 用户要求取消
            //   「CA 击杀目标后失去全部（醉意 / 龙鳞）层数」的机制。爆回击杀仍保留原逻辑。
            ArenaStats.Vitals leftV = ArenaStats.get(pendingCaTarget);
            int defHpNow = !pendingCaTarget.isAlive() ? 0 : (leftV == null ? -1 : leftV.hp);
            int defMaxNow = leftV == null ? -1 : leftV.maxHp;
            ArenaStats.Vitals atkSnap = pendingCaSource instanceof LivingEntity caLe
                    ? ArenaStats.get(caLe) : null;
            broadcastVitals(credited, defHpNow, defMaxNow,
                    atkSnap == null ? -1 : atkSnap.hp, atkSnap == null ? -1 : atkSnap.maxHp,
                    killed);
        } finally {
            settling = false;
        }
        // ★ 2026-12（本次）：CA 击杀 **绝不在 9.18s 主命中点立刻结束战斗退出星斗场** ——
        //   否则「剧终」文案刚砸下、CA 动画三段扯喉的最后一段还没播完就被掐掉。
        //   延后到 CA 完整收招（10.86s）+「剧终」演出播完后的安全窗口再结束（见 caKillEndDue / ArenaBattles）。
        caKillGuard = false;
        if (caKillDeferring) {
            caKillEndAtTick = GameClock.now() + CA_KILL_END_DELAY_TICKS;
            finalPresentationEndTick=Math.max(finalPresentationEndTick,caKillEndAtTick);
            DiceGameMod.LOGGER.info(
                    "[星斗场] CA 击杀目标 → 结束窗口延后 {} tick（等 CA 完整收招 10.86s +「剧终」演出）",
                    CA_KILL_END_DELAY_TICKS);
        }
        flushEndOnSettle();
    }

    /** ★ 2026-12（本次）：CA 击杀后是否正处于「延后结束」窗口（CA 演出 / 「剧终」还没播完）。 */
    boolean caKillPending() {
        return caKillGuard || caKillEndAtTick > 0L;
    }

    /**
     * 把锦鲤爆回 / CA 状态同步给双方（按钮点亮、CA 衔接动画）。
     *
     * <p>★ 2026-12：新增「本场爆回已用」标记 —— 每人各收一份（{@code bakkaiUsed} 按收包人取），
     * 客户端据此禁用再次触发与金色描边提示。</p>
     */
    private void broadcastKoiState() {
        int seq = nextSeq();
        String caAnimId = KongfuTrigger.CA.id();
        float caFlow = KongfuTrigger.CA.flowSeconds();
        PacketDistributor.sendToPlayer(player, new com.besson.dice_game.net.ArenaKoiStatePayload(
                sid, seq, koiBakkaiMode, koiCaQueued, caAnimId, caFlow,
                bakkaiUsed.contains(player.getUUID()), rounds, actionId));
        if (defenderPlayer != null) {
            PacketDistributor.sendToPlayer(defenderPlayer,
                    new com.besson.dice_game.net.ArenaKoiStatePayload(
                            sid, seq, koiBakkaiMode, koiCaQueued, caAnimId, caFlow,
                            bakkaiUsed.contains(defenderPlayer.getUUID()), rounds, actionId));
        }
    }

    /** 本轮锦鲤爆回准备状态（0 / 1 / 2）。 */
    public int koiBakkaiMode() {
        return koiBakkaiMode;
    }

    /** 本轮是否已排队 CA。 */
    public boolean koiCaQueued() {
        return koiCaQueued;
    }

    /** 本轮攻方攻击是否按远程结算（服务端权威）。 */
    public boolean attackRanged() {
        return attackRanged;
    }

    /** 本轮双形态生物选中的攻击形态（null = 非双形态）。 */
    public MobAttackStyle mobAttackForm() {
        return mobAttackForm;
    }
    /** 守方抉择是否已经超时（由 ArenaBattles 每 tick 检查） */
    boolean choiceOverdue() {
        return !ended && atkRolled && !defRolled
                && choiceDeadlineTick > 0L
                && GameClock.now() >= choiceDeadlineTick;
    }

    /**
     * 守方超时：服务端按「防御」兜底结算（用户裁定）。
     *
     * <p>A3 · v34：这是<b>强制路径</b>，会给挂机惩罚 +1 层（下次抉择窗口 -20%）。</p>
     */
    void forceDefense() {
        if (ended || defRolled || !atkRolled) {
            return;
        }
        DiceGameMod.LOGGER.warn("[星斗场] 守方抉择超时，按防御结算（挂机惩罚 {} → {} 层）",
                idlePenaltyStacks, Math.min(IDLE_PENALTY_MAX_STACKS, idlePenaltyStacks + 1));
        // A3 · v34：被倒计时强制选择 → 挂机惩罚 +1 层（上限 3 层 / -60%）
        idlePenaltyStacks = Math.min(IDLE_PENALTY_MAX_STACKS, idlePenaltyStacks + 1);
        // v34：层数变了要同步，客户端才能显示「挂机 -20%」
        broadcastTiming();
        // E3 守方准备（服务端补发，auto=true）
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                new com.besson.dice_game.combat.duel.ArenaReadyEvent(
                        com.besson.dice_game.combat.duel.ArenaReadyEvent.Side.DEFENDER,
                        sid, null, attackerEntity(), defenderEntity(), true));
        judge(true, true);
    }

    /**
     * 判定：掷 B、判闪避、算伤害、广播给双方。
     *
     * @param forced true = 服务端超时兜底，false = 玩家主动抉择（A3 · v34 挂机惩罚用）
     */
    private void judge(boolean defense, boolean forced) {
        if (ended || defRolled) {
            return;
        }
        if (!atkRolled) {
            DiceGameMod.LOGGER.warn("[星斗场] 守方抉择早于攻方骰点，忽略");
            return;
        }
        if (!forced) {
            idlePenaltyStacks = 0;   // 主动抉择：重置挂机惩罚
        }
        defRolled = true;
        defLocked = true;
        choiceDeadlineTick = 0L;
        koiCounterFailed = false;
        // v34：抉择窗口关闭 + 挂机惩罚可能被清零，立刻同步给双方
        broadcastTiming();
        defDice = player.getRandom().nextInt(6) + 1;
        // §重构第 2 步：E5 守方骰点（可改骰）
        com.besson.dice_game.combat.duel.ArenaDefenderRollEvent defRoll =
                new com.besson.dice_game.combat.duel.ArenaDefenderRollEvent(
                        sid, attackerEntity(), defenderEntity(), defense, atkDice, defDice);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(defRoll);
        defDice = defRoll.dice();
        // #12 战斗牌「闪避反击」（dice_game:dodge_counter）：仅选闪避时本次闪避骰点 +2（同轮可叠加；选防御无加成）
        int dodgeCounterCount = (int) defenderCards.stream().filter(c -> c.isBuiltin("dodge_counter")).count();
        if (!defense && dodgeCounterCount > 0) {
            defDice += dodgeCounterCount * 2;
        }
        // 风水师（role_21）骰点被动 / 潜能：守方骰点也要进 onDicePoint。
        //   · 守方本人是风水师 → 骰 6 得福、骰 1 得祸（被动）；守方可能非玩家，这里取玩家实例。
        //   · 守方持他人福泽 → 给施加者发牌（潜能）。攻方骰在 rollAttacker 已调用，攻守都覆盖。
        if (defenderEntity() instanceof net.minecraft.server.level.ServerPlayer defSp) {
            com.besson.dice_game.card.EffectCards.onDicePoint(defSp, defDice);
        }
        // ★ 本轮攻击形态（双形态生物服务端随机二选一）+ 远/近战权威标记。
        //   形态一旦选定既是动画 ID，也是「本次攻击是远程还是近战」的唯一真源，
        //   所以锦鲤守方的规避判定与客户端动画完全一致。
        this.defChoseDefense = defense;
        originalAttackerId=attackerEntity().getUUID(); originalDefenderId=defenderEntity().getUUID();
        originalAttack=RangedAttackJudge.freeze(attackerEntity(),throwStage,level.getRandom());
        attackRanged=originalAttack.ranged();
        if (attackerEntity() instanceof ServerPlayer sp && throwStage > 0) {
            throwSlot = sp.getInventory().selected;
            throwStack = sp.getItemInHand(originalAttack.selectedHand());
        }
        // 锦鲤层数 ≥ 3 作为守方长按闪避触发「反攻（爆回）」分流：
        boolean koiRangedCounter = false;
        boolean koiMeleeFail = false;
        if (koiAttackMode > 0 && defenderEntity() instanceof ServerPlayer) {
            if (attackRanged) {
                // 攻方为远程攻击：免疫此次伤害，并对攻方造成多段爆回伤害
                koiRangedCounter = true;
                dodged = true;
                dodgeFailed = false;
            } else {
                // 攻方为近战攻击：反攻失败 —— 直接判定自身闪避失败（守方防御值归零），且此次受到伤害提升至 120%
                koiMeleeFail = true;
                koiCounterFailed = true;
                dodged = false;
                dodgeFailed = true;
            }
        } else {
            // 6 及以上必闪避成功（含闪避反击 +2 后达 ≥6）；否则必须严格大于攻方骰
            dodged = !defense && (defDice >= 6 || defDice > atkDice);
            dodgeFailed = !defense && !dodged;
        }
        // role_13 太刀侍卫被动②：闪避成功 → +1 层；#12 闪避反击：闪避成功立即 +1 层反击（当轮可用，先于 counterAvailable() 判定）
        if (dodged && !koiRangedCounter && defenderEntity() instanceof net.minecraft.server.level.ServerPlayer dodgeSp) {
            com.besson.dice_game.data.role.TachiGuardSkillAdapter.onDodgeSuccess(dodgeSp);
            if (dodgeCounterCount > 0) {
                Counters.add(dodgeSp, dodgeCounterCount);
                DiceGameMod.LOGGER.info("[星斗场] {} 「闪避反击」闪避成功 → 立即获得 {} 层反击（当前 {} 层）",
                        dodgeSp.getName().getString(), dodgeCounterCount, Counters.get(dodgeSp));
            }
        }
        List<BattleMath.Rolled> defRolls = BattleMath.rollCards(defenderCards, player);
        defCardBonus = BattleMath.totalOf(defRolls);
        int damage = computeDamage(defense);
        setPendingDamage(damage);
        // ★ 爆回改为单次伤害结算（仅在最后一击主命中点结算 1 次伤害；金色强化 115%，普通 110%）
        multiHitActive = false;
        pendingSegments.clear();
        koiActor = null;
        bakkaiBaseDamage = 0;


        koiCaDirect = false;
        boolean caDirect = false;
        if (koiRangedCounter && defenderEntity() instanceof ServerPlayer koiSp) {
            // 守方反击：免疫本次伤害，对攻方在最后一击打出单次爆回伤害
            multiHitActive = true;
            koiActor = koiSp;
            bakkaiBaseDamage = computeCounterFormulaDamage(koiSp, attackerEntity());


            int singleDmg = pendingFormula.formulaDamage();
            pendingSegments.add(singleDmg);
            pendingDamage = singleDmg;
            pendingTarget = attackerEntity();
            pendingSource = koiSp;
            pendingApplied = false;
            damage = 0;
        } else if (koiBakkaiMode > 0 && !dodged && attackerEntity() instanceof ServerPlayer atkKoiSp
                && com.besson.dice_game.data.RoleSeals.isKoi(atkKoiSp)) {
            // 攻方主动爆回：单次伤害（基准 = 星斗场公式算出的本轮伤害；金色强化 115%，普通 110%）
            multiHitActive = true;
            koiActor = atkKoiSp;
            bakkaiBaseDamage = damage;


            // ★ 2026-12：攻方「开启爆回后再次长按」= 预约 CA → 本轮**只播 CA、不播爆回**：
            //   扣 18 方块值 → 直接下发并播放 CA 动画（ca_atk），跳过爆回动画与爆回段伤害，
            //   伤害按 CA 口径（+25% 归入「2. 开战后」窗口 attackTotalPercent）结算。
            if (koiCaPreQueued && payKoiCaCost(atkKoiSp)) {
                caDirect = true;
            } else if (koiCaPreQueued) {
                // 方块值不足 18：静默安全回退为普通爆回（不吞掉本轮攻击）
                DiceGameMod.LOGGER.warn("[星斗场] 锦鲤 {} 判定时方块值不足 {}，CA 回退为爆回",
                        atkKoiSp.getName().getString(), KOI_CA_BLOCK_COST);
            }
            if (caDirect) {
                koiCaDirect = true;
                koiCaQueued = true;
                // 本轮不播爆回：没有任何爆回段伤害（multiHitActive / pendingSegments 全部复位），
                // CA 伤害由 caHitDue / caOverdue → settleCa 落地。
                multiHitActive = false;
                pendingSegments.clear();
                pendingDamage = 0;
                pendingCaDamage = computeKoiCaDamage();
                pendingCaTarget = defenderEntity();
                pendingCaSource = atkKoiSp;
                caApplied = false;
                caAnimStarted = false;
                caHoldUntilTick = 0L;
                // 兜底：客户端迟迟不起播 CA 也照常结算（6 秒 + CA 主命中 tick）
                caDeadlineTick = GameClock.now() + HIT_ACK_TIMEOUT_TICKS + KongfuTrigger.CA.hitTick();
                damage = pendingCaDamage;   // 判定包按 CA 伤害给预测值（真实值仍由 vitals 包下发）
                DiceGameMod.LOGGER.info(
                        "[星斗场] 锦鲤 {} 攻方直出 CA：消耗 {} 方块值，跳过爆回，CA 伤害={}",
                        atkKoiSp.getName().getString(), KOI_CA_BLOCK_COST, pendingCaDamage);
                broadcastKoiState();
            } else {
                int singleDmg = pendingFormula.formulaDamage();
                pendingSegments.add(singleDmg);
                pendingDamage = singleDmg;
                damage = pendingDamage;
            }
        }
        // 预约意图本轮已消费（无论是否成功发动 CA），避免带进下一轮
        koiCaPreQueued = false;
        counterAvailable = counterAvailable();
        broadcastCards();   // 让攻方也能看到守方的牌面浮动
        broadcastEnergy();   // ★ 2026-11-22：牌面点数变了，同步能量条（否则战斗牌没消耗反馈）
        ArenaStats.Vitals defVitals = ArenaStats.get(defenderEntity());
        int defHpNow = defVitals != null ? defVitals.hp
                : Math.max(1, (int) Math.ceil(defenderEntity().getHealth()));
        int defHpAfter = Math.max(0, defHpNow - (koiRangedCounter ? 0 : damage));
        if (koiRangedCounter) {
            // ★ 守方反击爆回：真正掉血的是本轮攻方。客户端此时已按「攻方槽位 = 守方锦鲤」对调演出，
            //   所以「守方结算后血量」必须填受害方（攻方）的预测值，否则致死兜底与反击轮换边会取错血量。
            ArenaStats.Vitals victimV = ArenaStats.get(attackerEntity());
            int victimHp = victimV != null ? victimV.hp
                    : Math.max(1, (int) Math.ceil(attackerEntity().getHealth()));
            defHpAfter = Math.max(0, victimHp - pendingDamage);
        }
        judgeTick=GameClock.now();
        mainSegment=koiCaDirect ? ArenaAnimStartPayload.CA : koiRangedCounter ? ArenaAnimStartPayload.COUNTER_BAKKAI : ArenaAnimStartPayload.MAIN;
        // 活版门 / 三高方块：仅替换常规武器/远程攻击动画为原版挥手（不覆盖锦鲤爆回与 CA，也不改变远程/投掷判定）
        boolean chipOverrideAnim = !koiCaDirect && !multiHitActive
                && chipAnimModeOf(attackerEntity()) != BattleState.CHIP_ANIM_NONE;
        // M1：普通闪避成功（非投掷、非反击爆回）缩短服务端动画时长至 15t，避免空等长动画
        boolean plainDodgeShort = dodged && !koiRangedCounter && originalAttack.throwStage() <= 0;
        attackAnimId=koiCaDirect?KongfuTrigger.CA.id():multiHitActive?KongfuTrigger.BAKKAI.id():chipOverrideAnim?"":originalAttack.animId();
        attackAnimHitTick=koiCaDirect?KongfuTrigger.CA.hitTick():multiHitActive?KongfuTrigger.BAKKAI.hitTick():(chipOverrideAnim||plainDodgeShort)?6:originalAttack.hitOffsetTicks();
        attackAnimTotalTicks=koiCaDirect?Math.max(1, (int) Math.ceil(KongfuTrigger.CA.totalSeconds() * 20F))
                :multiHitActive?Math.max(1, (int) Math.ceil(KongfuTrigger.BAKKAI.totalSeconds() * 20F))
                :(chipOverrideAnim||plainDodgeShort)?15:originalAttack.totalTicks();
        attackAnimDuration=koiCaDirect?KongfuTrigger.CA.totalSeconds():multiHitActive?KongfuTrigger.BAKKAI.totalSeconds():(chipOverrideAnim||plainDodgeShort)?ATTACK_ANIM_DEFAULT_SECONDS:originalAttack.totalTicks()/20F;
        animAwaitingTrigger=true; animHoldUntilTick=0;
        // Reserve enough bounded wall-clock budget for CA and six serialized pursuit actors.
        deadlineTick=Math.max(deadlineTick,judgeTick+120+218+6*(4+21+120)+80+100);
        // Freeze the actual animation actor independently from original A's attack/throw snapshot.
        ArenaActorSnapshot animationActor=ArenaActorSnapshot.capture(koiActor!=null?koiActor:attackerEntity());
        broadcast(new ArenaJudgePayload(sid, nextSeq(), defDice, dodged, dodgeFailed,
                koiRangedCounter ? pendingDamage : damage,
                BattleMath.encodeRolls(defRolls), counterAvailable, defHpAfter,
                attackAnimDuration, attackAnimId, koiAttackMode, attackRanged, rounds, actionId,
                originalAttackerId, originalDefenderId, koiCaDirect?caFormula:pendingFormula, originalDefense, originalAttack,
                animationActor.uuid(), (koiRangedCounter?attackerEntity():defenderEntity()).getUUID(), mainSegment, animationActor));
        DiceGameMod.LOGGER.info(
                "[星斗场] 守方骰点 B={} 抉择={} 闪避成功={} 闪避失败={} 守方牌值={} 服务端伤害={} 攻击动画={} 锦鲤进攻={}",
                defDice, defense ? "防御" : "闪避", dodged, dodgeFailed, defCardBonus,
                koiRangedCounter ? pendingDamage : damage,
                attackAnimId.isEmpty() ? "vanilla" : attackAnimId, koiAttackMode);
        hitDeadlineTick=0;
        if(koiCaDirect) pendingApplied=true;

    }

    /**
     * ★ 2026-11-23：招式动画的「命中时刻」到了 —— 由 tick 循环驱动结算。
     *
     * <p>为什么不用客户端回执：回执在 RESOLVE 结束（ATTACK 起点）就发了，那时动画还没播到 4.13s，
     * 被 {@code animHoldUntilTick} 闸门挡住后不会再发第二次；若只等 {@code hitAckOverdue()}
     * 又要多等 6 秒。所以在 tick 里到点直接结算。</p>
     */
    boolean animHitDue() { return !ended && !settleSuspended && !koiCaDirect && mainStartTick>0 && !pendingApplied && GameClock.now()>=mainHitTick; }

    /** 是否允许进入反击轮（服务端裁定，客户端伪造 round 包也无效） */
    public boolean canStartCounter() {
        return !ended && rounds < 2 && counterAvailable;
    }

    /**
     * ★ A11：攻方在第一轮结束后试图主动 cancel 逃离时，是否必须强制补结反击轮。
     * 仅针对第 1 轮发起方（{@code player}）逃跑，且守方存活、有权反击、非创造模式 PvE。
     */
    boolean shouldForceCounterOnForfeit(ServerPlayer leaver) {
        return !ended
                && leaver != null
                && leaver == attackerEntity()
                && rounds < 2
                && canStartCounter()
                && target != null
                && target.isAlive()
                && (isPvp() || !player.isCreative());
    }

    /**
     * ★ A11：攻方在第一轮结算后逃跑（跳过反击轮）时，由服务端强制跑完反击轮并落地伤害，
     * 彻底封堵「第一轮打完直接发 ArenaCancelPayload 无惩罚逃掉反击轮」的漏洞。
     */

    /**
     * 客户端进入 ATTACK 后请求「开始攻击动画」：把本轮可结算时刻对齐到当前招式的主命中点。
     *
     * <p>严格一次性幂等：只有本轮确实触发自定义招式且仍处于 {@code animAwaitingTrigger == true}
     * 才消费一次并立刻清零标记，封堵客户端反复发 {@code ArenaAnimStartPayload} 无限延后结算；
     * 命中时刻以当前招式的 {@link #attackAnimHitTick}（如爆回 = 36 tick / 1.78s）为准。</p>
     */
    public void startAttackAnim(ServerPlayer who) {
        if(!animAwaitingTrigger || !allowedActor(who,mainSegment)) return;
        long startTick=Math.max(GameClock.now(),judgeTick+10);
        startSegment(mainSegment,startTick);
    }

    private boolean ambushPlayed() {
        // 只认服务端验牌、扣牌成功且本轮仍在攻方牌表里的突袭。
        return attackerCards.stream().anyMatch(c -> c.isBuiltin("shadow_kill"));
    }

    /** 守方是否还有反击资源：敌人生物永久，玩家消耗层数 */
    private boolean counterAvailable() {
        if (rounds >= 2 || ambushPlayed() || (!isPvp() && player.isCreative())) return false;
        LivingEntity def = defenderEntity();
        // role_18 网络骇客主动：本场由骇客发起 → 守方无法反击（仿 BlackMarketBossAdapter 对称钩子）。
        // 用 sid 关联：NetHackerDuelDelay 在开战时把该场 sid 登记进 HACKER_DUELS。
        if (com.besson.dice_game.data.role.NetHackerSkillAdapter
                .blocksCounter(player, def, sid)) {
            return false;
        }
        // 肾上腺素：**发起方**生命 <50% 时装了它，本场对方不能反击。
        // 注意检查的是 `player`（攻方 / 发起方），不是 `def`（守方）——标记写在发起方身上。
        if (com.besson.dice_game.chip.ability.ChipAbilities.isCounterBlocked(player)) {
            return false;
        }
        // role_16 黑市掌权人潜能：若攻方持有「悬赏」buff，且守方是潜能黑市掌权人 → 允许反击。
        // （黑市进决斗会给对手上悬赏，所以它当守方时基本必然满足「攻方持悬赏」。）
        if (com.besson.dice_game.data.role.BlackMarketBossAdapter
                .potentialCounterAvailable(def, attackerEntity())) {
            return true;
        }
        if (def instanceof ServerPlayer sp) {
            // ★ 2026-12 统一：反击资源只看玩家持久化 NBT 的 Counters（锦鲤主动 / 酒葫芦同口径），
            //   不再读技能卡上的旧版 KEY_COUNTER 印记（旧档残留由 extend() 消费兜底清掉）。
            return Counters.get(sp) > 0;
        }
        return def instanceof net.minecraft.world.entity.monster.Enemy;
    }

    /** 把双方牌面的浮动区间广播给两人（标示牌显示用） */
    private void broadcastCards() {
        ArenaBattleBroadcast.broadcastCards(player, defenderPlayer,
                sid, nextSeq(), attackerCards, defenderCards,
                usedPointsAtk, pointsAtkMax, usedPointsDef, pointsDefMax);
    }

    /** 双方出牌点数（能量）同步：自己看格子与数字，对手只看比例 */
    private void broadcastEnergy() {
        ArenaBattleBroadcast.broadcastEnergy(player, defenderPlayer,
                sid, nextSeq(), usedPointsAtk, pointsAtkMax, usedPointsDef, pointsDefMax);
    }

    /** 给攻守双方（或单体）发包 */
    private void broadcast(net.minecraft.network.protocol.common.custom.CustomPacketPayload payload) {
        ArenaBattleBroadcast.broadcast(player, defenderPlayer, payload);
    }

    // ------------------------------------------------------------------
    // 伤害
    // ------------------------------------------------------------------

    /**
     * 用服务端权威数据复刻客户端公式，算出最终伤害。
     *
     * <p>直接复用 {@link BattleState} + {@link BattleRules}，避免两套公式漂移。</p>
     */
    private int computeDamage(boolean defense) {
        forwardInput = prepareDirection(attackerEntity(), defenderEntity(), false);
        directedInput = forwardInput;
        originalDefense = forwardInput.defense();
        originalFormula = BattleRules.calculate(withBaseBonus(forwardInput, BattleRules.bakkaiPercent(koiBakkaiMode)));
        pendingFormula = originalFormula;
        return originalFormula.formulaDamage();
    }

    private static DamageInput withBaseBonus(DamageInput i, double extra) {
        return new DamageInput(i.rawBaseAttack(),i.cardAttack(),i.attackDice(),i.defense(),i.baseAttackPercent()+extra,
                i.attackTotalPercent(),i.fullPower(),i.normal(),i.immune());
    }

    /** One S4 dispatch per direction. CA reuses this immutable baseline; panels never dispatch. */
    private DamageInput prepareDirection(LivingEntity attacker, LivingEntity defender, boolean reverse) {
        BattleState st=new BattleState(); st.atkEntity=attacker; st.defEntity=defender;
        applyVitals(st); new BattleRules(st).readStats();
        int baseDefense=st.defDef;
        applyChipBuffs(st);
        DefenseOutcome outcome=reverse ? DefenseOutcome.DEFEND : koiAttackMode>0 && attackRanged
                ? DefenseOutcome.BAKKAI_RANGED_IMMUNITY : dodgeFailed ? DefenseOutcome.DODGE_FAIL
                : dodged ? DefenseOutcome.DODGE_SUCCESS : DefenseOutcome.DEFEND;
        boolean containment=com.besson.dice_game.data.role.ContainmentSkillAdapter.isDefenseBroken(attacker,atkDice);
        DefenseBreakdown d=new DefenseBreakdown(baseDefense,st.defDef-baseDefense,reverse?0:defCardBonus,
                defDice,outcome,containment);
        double basePct=reverse?0:Math.max(0,hackerPotentialMultiplier()-1)+BattleRules.throwPercent(throwStage);
        double totalPct=st.attackTotalPercent;
        if(attacker instanceof ServerPlayer sp) totalPct+=com.besson.dice_game.data.role.ChineseGirlSkillAdapter.yungongBonus(sp);
        boolean full=!reverse && attackerCards.stream().anyMatch(c->c.isBuiltin("blast"));
        NormalModifiers normal=BattleFormulaInputs.normalModifiers(defender,st.flatReduce,st.damageMultiplier,
                !reverse && koiCounterFailed?.20:0);
        return new DamageInput(st.atkAtk,reverse?0:atkCardBonus,atkDice,d,basePct,totalPct,full,normal,!reverse && dodged);
    }

    /**
     * role_18 网络骇客潜能「距离加伤」倍率（总倍率，含基础 1.0；非攻方 / 无该潜能时恒 1.0）。
     *
     * <p>倍率由 {@code NetHackerDuelDelay} / {@code NetHackerSkillAdapter} 在开战那一刻按距离
     * 写进攻方 persistentData（{@code KEY_MULT}），本场结束清键；仅当本轮攻方是网络骇客
     * （本场由其发起）时该键才存在，其他角色无此键 → 恒 ×1。</p>
     *
     * <p>★ 2026-12：按 3 窗口规则归入「1. 开战前」，在 {@link #computeDamage} 里以「额外百分比」
     * 并入 {@code st.baseAttackPercent}（只乘面板攻击 A），不再是最外层独立乘数。</p>
     */
    private double hackerPotentialMultiplier() {
        if (!playerIsAttacker() || player == null) {
            return 1.0D;
        }
        double mv = player.getPersistentData().getDouble(
                com.besson.dice_game.combat.NetHackerDuelDelay.KEY_MULT);
        return mv > 1.0D + 1.0E-6D ? mv : 1.0D;
    }

    /**
     * 面板预览：算出「含筹码加成的面板攻防」，随 {@link ArenaOpenPayload} 下发。
     *
     * <p>只跑静态部分（S0 已进快照的属性 + S4b/S4c 的攻防增减），不含骰点与卡牌浮动，
     * 那两项客户端本来就会自己叠。之所以必须由服务端算：遗物在进场时挂的是
     * <b>transient 属性修正器</b>，属性同步包比打开界面的包晚一个 tick 到，
     * 而旧面板只在 {@code init()} 读一次实体属性 —— 所以永远读不到这些加成。</p>
     *
     * <p>v30：{@code withChips=false} 时跳过筹码/技能加成，得到「局外面板」，
     * 界面入场动画期间先显示它，动画放完再切成含加成的那组（客户端自己播弹跳动画）。</p>
     */
    private int[] panelStats(boolean withChips) {
        BattleState st=new BattleState(); st.atkEntity=attackerEntity(); st.defEntity=defenderEntity();
        applyVitals(st); new BattleRules(st).readStats();
        if (withChips) {
            BattleFormulaInputs.RoleExtras a=BattleFormulaInputs.roleExtras(st.atkEntity),d=BattleFormulaInputs.roleExtras(st.defEntity);
            st.atkAtk+=a.attack(); st.atkDef+=a.armor(); st.defAtk+=d.attack(); st.defDef+=d.armor();
            if(st.atkEntity instanceof ServerPlayer sp) st.atkAtk+=ChipFormulaValues.preview(ChipPhase.S4B_ATTACK,sp,st.defEntity).attack();
            if(st.defEntity instanceof ServerPlayer sp) st.defAtk+=ChipFormulaValues.preview(ChipPhase.S4B_ATTACK,sp,st.atkEntity).attack();
        }
        return new int[]{Math.max(0,st.atkAtk),Math.max(0,st.atkDef),Math.max(0,st.defAtk),Math.max(0,st.defDef)};
    }

    /** 虚拟数值：整场只认进场统计的那份（战斗期间属性怎么变都不参与结算） */
    private void applyVitals(BattleState st) {
        ArenaStats.Vitals atkV = ArenaStats.get(st.atkEntity);
        if (atkV != null) {
            st.atkAtkOverride = atkV.atk;
            st.atkDefOverride = atkV.def;
            st.atkHpOverride = atkV.hp;
            st.atkMaxOverride = atkV.maxHp;
        }
        ArenaStats.Vitals defV = ArenaStats.get(st.defEntity);
        if (defV != null) {
            st.defAtkOverride = defV.atk;
            st.defDefOverride = defV.def;
            st.defHpOverride = defV.hp;
            st.defMaxOverride = defV.maxHp;
        }
    }

    /** S4b 攻方 / S4c 守方：把筹码的 percent / flat / attack / multiplier 汇总进战斗状态 */
    private void applyChipBuffs(BattleState st) {
        if (st.atkEntity instanceof ServerPlayer sp) {
            ChipContext c=ChipEngine.dispatch(ChipPhase.S4B_ATTACK,sp,st.defEntity);
            st.attackTotalPercent+=c.percent; st.flatReduce-=c.flat; st.atkAtk+=c.attack; st.damageMultiplier*=c.multiplier;
        }
        if (st.defEntity instanceof ServerPlayer sp) {
            ChipContext c=ChipEngine.dispatch(ChipPhase.S4C_DEFEND,sp,st.atkEntity);
            st.attackTotalPercent+=c.percent; st.flatReduce-=c.flat; st.damageMultiplier*=c.multiplier;
        }
        BattleFormulaInputs.RoleExtras a=BattleFormulaInputs.roleExtras(st.atkEntity),d=BattleFormulaInputs.roleExtras(st.defEntity);
        st.atkAtk+=a.attack(); st.atkDef+=a.armor(); st.defAtk+=d.attack(); st.defDef+=d.armor();
    }

    /**
     * 角色被动的「条件性攻击力加成」已迁出本类（2026-11-17）。
     *
     * <p>修女被动改为 {@code ATTACK_DAMAGE} 的属性修饰符，实现见
     * {@link com.besson.dice_game.data.role.NunPassiveAttribute}，
     * 挂/摘时机见 {@link com.besson.dice_game.data.role.NunPassiveEvents}。</p>
     *
     * <p><b>为什么不在本类做</b>：用户要求「原版近战也 +4」。只加 {@code st.atkAtk}
     * 影响不到原版左键伤害（那读的是实体 {@code ATTACK_DAMAGE}）。改成属性修饰符后，
     * 原版近战 / 星斗场面板 / 进场快照三处口径天然一致，本类不需要任何接线。</p>
     */

    /** 登记本轮待结算伤害（choose 时调用） */
    private void setPendingDamage(int dmg) {
        pendingDamage = dmg;
        pendingTarget = defenderEntity();
        pendingSource = attackerEntity();
        pendingApplied = false;
    }

    /**
     * ★ 2026-11-18 守方掉线挂起：只把「守方选择」定死并算出 pendingDamage，<b>不落地伤害</b>。
     *
     * <p>用于骇客决斗守方下线：伤害留到守方上线再由 {@code DefenderLogoutPending} 补 apply。
     * {@code forceDefense()} → {@code judge()} 只算 {@code pendingDamage} + 广播，
     * apply 在 {@code settle()}/{@code settleOnHitAck()} —— 本方法不调它们，所以不会落地。</p>
     *
     * <p>但 {@code judge()} 会把 {@code hitDeadlineTick} 设为「现在 + 6s」。若不管，
     * 6s 后 {@code ArenaBattles.onServerTick} 会走 {@code hitAckOverdue()} → {@code settleOnHitAck()}
     * → {@code settle()}，把伤害打在下线守方（已无实体）身上。故这里把 {@link #settleSuspended}
     * 置 true，让 {@link #awaitingHitAck()} 恒 false、{@link #settleOnHitAck()} 直接空操作。</p>
     */
    public void preparePendingWithoutSettle() {
        if (ended) {
            return;
        }
        forceDefense();   // 没抉择 → 按防御补判定（judge 内算出 pendingDamage，不 apply）
        // 挂起：禁用「等攻击回执自动落地」这条链路，防止 tick 兜底把伤害打在下线守方身上
        settleSuspended = true;
        hitDeadlineTick = 0L;
        animHoldUntilTick = 0L;
        animAwaitingTrigger = false;
    }

    /**
     * 挂起的伤害已由外部（上线补 apply）落地后调用：解除挂起标志，避免残留。
     * 幂等，无副作用。
     */
    public void clearSettleSuspension() {
        settleSuspended = false;
    }

    /**
     * 结算本轮伤害（幂等）。
     *
     * <p>由 ArenaBattles 在「反击轮开始」与「会话结束」两个时机调用。
     * 闪避成功（伤害 0）直接跳过。</p>
     */
    void settle() {
        if (pendingDamage < 0 || pendingApplied) {
            return;
        }
        pendingApplied = true;
        hitDeadlineTick = 0L;
        animHoldUntilTick = 0L;
        animAwaitingTrigger = false;
        settling = true;
        try {
            commitOriginalThrow();
            // 离线/停服时可能从准备阶段直接补算伤害，未出手不扣。正常出手不按段数或扣血量计。
            if ((!abnormalEnd || mainStartTick > 0) && (originalAttack.throwStage() == 0 || pendingSource != attackerEntity())) {
                durability.attack(pendingSource, pendingTarget);
            }
            settleInternal();
        } finally {
            settling = false;
        }
        // 致死轮：end() 在 hurt() 内部被触发，但电棍结算要等 dealtTotal 记账完成
        flushEndOnSettle();

    }

    /**
     * 爆回多段结算（服务端权威）。
     *
     * <ul>
     *   <li>段数与爆回动画击打段数严格一致（{@link #bakkaiHitCount()}）；</li>
     *   <li>每段都走星斗伤害出口（保底 1、增减伤、守方防御相减都在基准里）；</li>
     *   <li>守方选择防御且持有方块值时，<b>每段</b>可消耗 1 方块值把该段伤害压到 1%；</li>
     *   <li>每段结算前重置目标 {@code invulnerableTime = 0}，跳过受击无敌帧，保证连续多段全部生效。</li>
     * </ul>
     */
    private void settleMultiHit() {
        DiceGameMod.LOGGER.info("[星斗场] 爆回多段结算 目标={} 段数={} 合计={}",
                pendingTarget.getName().getString(), pendingSegments.size(), pendingDamage);
        // 攻方血量快照必须在 apply 之前取（致死段会在 hurt() 内部同步触发 end()）
        ArenaStats.Vitals atkSnap = pendingSource instanceof LivingEntity srcLe
                ? ArenaStats.get(srcLe) : null;
        int atkHpSnap = atkSnap == null ? -1 : atkSnap.hp;
        int atkMaxSnap = atkSnap == null ? -1 : atkSnap.maxHp;
        int totalCredited = 0;
        int hitCount = 0;
        for (int seg : pendingSegments) {
            if (!pendingTarget.isAlive()) {
                break;
            }
            int dmg = seg;
            // 守方防御 + 持有方块值：每段消耗 1 方块值，把该段伤害降低至 1%
            if (seg > 0 && defChoseDefense && pendingTarget instanceof ServerPlayer defSp
                    && com.besson.dice_game.chip.layer.LayerStore.canAfford(defSp,
                            com.besson.dice_game.chip.layer.LayerKind.BLOCK, 1)) {
                int spent = com.besson.dice_game.chip.layer.LayerStore.spend(defSp,
                        com.besson.dice_game.chip.layer.LayerKind.BLOCK, 1);
                if (spent > 0) {
                    dmg = Math.max(1, (int) Math.ceil(seg * BAKKAI_BLOCK_MITIGATION_PCT));
                }
            }
            // ★ 跳过受击无敌帧：每段结算前重置，保证连续多段伤害全部生效
            pendingTarget.invulnerableTime = 0;
            int applied = ArenaDamage.applyResolved(pendingTarget, pendingSource, pendingFormula.withFormulaDamage(dmg));
            boolean killed = !pendingTarget.isAlive();
            // 击杀时记账用公式值，非击杀时用实际扣血量（与单段结算同一口径）
            totalCredited += Math.max(0, killed ? dmg : applied);
            hitCount++;
            DiceGameMod.LOGGER.info("[星斗场] 爆回第 {}/{} 段 公式={} 实际={} 目标存活={}",
                    hitCount, pendingSegments.size(), dmg, applied, !killed);
            if (killed) {
                break;
            }
        }
        dealtTotal += totalCredited;
        if (pendingSource instanceof ServerPlayer atkSpPost) {
            com.besson.dice_game.chip.ability.ChipEngine.dispatchPost(
                    atkSpPost, pendingTarget, totalCredited);
        }
        if (!pendingTarget.isAlive()) {
            // 通过爆回击杀目标 → 战斗结束后立刻清空龙鳞层数
            koiKillBySpecial = true;
        }
        ArenaStats.Vitals leftV = ArenaStats.get(pendingTarget);
        int defHpNow = !pendingTarget.isAlive() ? 0 : (leftV == null ? -1 : leftV.hp);
        int defMaxNow = leftV == null ? -1 : leftV.maxHp;
        broadcastVitals(totalCredited, defHpNow, defMaxNow, atkHpSnap, atkMaxSnap);

    }

    /** {@link #settle()} 的主体（包一层 {@code settling} 标记，见 {@link #end}） */
    private void settleInternal() {
        // 命中判定：守方选择防御、或闪避失败 -> 算命中（0 伤害也算）；闪避成功不算
        if (pendingTarget != null && (!dodged || multiHitActive)
                && pendingSource instanceof net.minecraft.server.level.ServerPlayer atkHit) {
            com.besson.dice_game.chip.ability.ChipEngine.dispatchHit(atkHit, pendingTarget);
        }
        if (pendingTarget == null) return;
        if (pendingDamage <= 0) {
            ArenaStats.refreshHp(pendingTarget);
            ArenaStats.Vitals d=ArenaStats.get(pendingTarget), a=pendingSource instanceof LivingEntity le?ArenaStats.get(le):null;
            broadcastVitals(0,d==null?-1:d.hp,d==null?-1:d.maxHp,a==null?-1:a.hp,a==null?-1:a.maxHp);
            return;
        }
        if (multiHitActive && !pendingSegments.isEmpty()) {
            settleMultiHit();
            return;
        }
        DiceGameMod.LOGGER.info("[星斗场] 服务端结算 目标={} 伤害={}",
                pendingTarget.getName().getString(), pendingDamage);
        // 攻方血量快照必须在 apply 之前取：致死一击会在 hurt() 内部同步触发 end()，
        // 而 end() 会 ArenaStats.release() 掉双方，之后再 get() 就是 null 了。
        ArenaStats.Vitals atkSnap = ArenaStats.get(attackerEntity());
        int atkHpSnap = atkSnap == null ? -1 : atkSnap.hp;
        int atkMaxSnap = atkSnap == null ? -1 : atkSnap.maxHp;
        int applied = ArenaDamage.applyResolved(pendingTarget, pendingSource, pendingFormula.withFormulaDamage(pendingDamage));
        // ★ 用户 2026-11-17 裁定：<b>击杀时记账用公式值，非击杀时用实际扣血量</b>。
        //   理由：击杀时溢出伤害不影响结果（目标已经死了），而且筹码（电棍/吸血）
        //   能吃到完整的公式加成，不会因为「最后一击溢出」而少算。
        //
        //   口径表（credited = 显示值 = dealtTotal 增量 = dispatchPost 的 postDamage）：
        //     黄心吸收、未击杀 → 公式 6 / 实际 0  / credited 0
        //     打掉生命、未击杀 → 公式 6 / 实际 6  / credited 6
        //     溢出击杀        → 公式 30 / 实际 20 / credited 30
        //     黄心+溢出击杀   → 公式 30 / 实际 20 / credited 30
        //
        //   ⚠ killed 用 isAlive() 实测判定，不用预测：ArenaDamage.apply 内部在
        //   「isAlive() && health < 0.5」时会 setHealth(0) + die(dsrc)，
        //   所以正常致死路径返回时 isAlive() 已经是 false。
        boolean killed = !pendingTarget.isAlive();
        int credited = killed ? pendingDamage : applied;
        // ⚠ 致死一击的记账顺序（P1-2）：
        // hurt() 内部会同步触发 LivingDeathEvent → ArenaBattles.end() → end()。
        // 旧实现里 end() 当场跑完（含 ChipBaton.applyOnEnd(player, dealtTotal)），
        // 等回到这一行时 dealtTotal 还没加上 credited —— 电棍与 ArenaEndEvent
        // 永远漏掉最后一击（往往是最重的一击）。
        // 现在 end() 只做「摘标签 / 发事件 / 清属性」这些收尾，把依赖 dealtTotal 的
        // ChipBaton 结算挪到本方法末尾（见 flushEndOnSettle），保证顺序是
        // 「落地 → 记账 → 再结算电棍」。
        dealtTotal += Math.max(0, credited);
        // §B1 筹码 S4e：伤害已落地，按「记账值」结算（电棍/吸血/溢出治疗都挂这里）
        if (pendingSource instanceof net.minecraft.server.level.ServerPlayer atkSpPost) {
            com.besson.dice_game.chip.ability.ChipEngine.dispatchPost(atkSpPost, pendingTarget, credited);
        }
        // 挨打类筹码（S4E_TAKEN）统一由 LayerMechanics 的 LivingDamageEvent.Post 派发：
        // 星斗伤害也是走 target.hurt() 落地的，同一处覆盖即可，避免这里再派发一次造成双计。
        // 虚拟值刷新已下沉到 ArenaDamage.apply（覆盖全部调用点），这里不再重复调用，
        // 只把刷新后的值读出来下发。
        ArenaStats.Vitals leftV = ArenaStats.get(pendingTarget);
        // 致死一击时 refreshHp 是空操作（end() 已经把虚拟表里的条目 release 掉了），
        // 这里显式补一个 0：目标已死 ⇒ 血量必然是 0，不需要再去读实体。
        int defHpNow = !pendingTarget.isAlive() ? 0 : (leftV == null ? -1 : leftV.hp);
        int defMaxNow = leftV == null ? -1 : leftV.maxHp;
        DiceGameMod.LOGGER.info("[星斗场] 虚拟生命刷新 目标={} 剩余={}",
                pendingTarget.getName().getString(), defHpNow);
        broadcastVitals(credited, defHpNow, defMaxNow, atkHpSnap, atkMaxSnap);

    }

    /**
     * v37：下发「伤害落地之后的真实血量 + 本次实际伤害」。
     *
     * <p>与 {@link ArenaJudgePayload} 的分工：判定包在<b>落地之前</b>发出，带的是
     * 预测血量，只负责演出节奏；这个包在<b>落地之后</b>发出，带的是
     * {@code ArenaStats} 刷新后的真实值，是客户端显示的唯一权威源。</p>
     *
     * <p>攻守按<b>本轮的攻守</b>（{@link #attackerEntity()} / {@link #defenderEntity()}）填，
     * 反击轮换边后两端拿到的是同一组数，客户端直接覆盖即可，不需要自己换算。</p>
     */
    private void broadcastVitals(int applied, int defHp, int defMax, int atkHp, int atkMax) {
        broadcastVitals(applied, defHp, defMax, atkHp, atkMax, false);
    }

    /** v49：带 {@code caKill} 的重载 —— 仅 {@link #settleCa()} 击杀分支传 {@code true}。 */
    private void broadcastVitals(int applied, int defHp, int defMax, int atkHp, int atkMax,
                                 boolean caKill) {
        // H9：空安全回退，避免极端路径下 pendingCaSource/pendingSource/pendingCaTarget/pendingTarget 为空抛 NPE
        Entity src = caKillGuard ? pendingCaSource : pendingSource;
        if (src == null) {
            src = pendingSource != null ? pendingSource : attackerEntity();
        }
        if (src == null) {
            src = this.player;
        }
        Entity dst = caKillGuard ? pendingCaTarget : pendingTarget;
        if (dst == null) {
            dst = pendingTarget != null ? pendingTarget : defenderEntity();
        }
        if (dst == null) {
            dst = this.target;
        }
        if (src == null || dst == null) {
            DiceGameMod.LOGGER.warn("[星斗场] broadcastVitals 跳过：源或目标为空（sid={}, caKillGuard={}）",
                    sid, caKillGuard);
            return;
        }
        DamageResult result = caKillGuard ? caFormula : pendingFormula;
        if (result != null) {
            DiceGameMod.LOGGER.info("[星斗结算] sid={} 轮={} 源={} 目标={} 总攻={} 有效防={} 减防后={} 修正={} 公式={} 记账={} 剩余生命含黄心={}",
                    sid, rounds, src.getId(), dst.getId(), result.attackTotal(), result.effectiveDefense(),
                    result.panelDamage(), result.normal(), result.formulaDamage(), applied, defHp);
        }
        ArenaBattleBroadcast.broadcastVitals(player, defenderPlayer,
                sid, nextSeq(), rounds, applied, defHp, defMax, atkHp, atkMax, caKill,
                actionId, caKillGuard ? 2 : mainSegment,
                src.getUUID(), dst.getUUID());
    }

    /**
     * 补跑被延后的电棍结算（P1-2）。
     *
     * <p>致死一击会在 {@code hurt()} 内部同步触发 {@code end()}，那一刻
     * {@code dealtTotal} 还没记账。{@link #end} 检测到 {@code settling == true}
     * 就把电棍结算标记成「待补跑」，由这里在记账之后执行一次。</p>
     *
     * <p>幂等：{@code batonSettled} 保证只跑一次；非致死轮（{@code endDeferred == false}）
     * 直接返回，电棍仍在 {@code end()} 里正常结算。</p>
     */
    private void flushEndOnSettle() {
        if (!endDeferred || batonSettled) {
            return;
        }
        batonSettled = true;
        DiceGameMod.LOGGER.info("[星斗场] 致死轮补跑电棍结算 本场实际伤害={}", dealtTotal);
        com.besson.dice_game.chip.ChipBaton.applyOnEnd(player, dealtTotal);
    }

    /** 是否还在等「攻方攻击动画播完」的回执 */
    boolean awaitingHitAck() { return !ended && !settleSuspended && !koiCaDirect && mainStartTick>0 && !pendingApplied && GameClock.now()>=mainHitTick; }

    /**
     * 本次结束是不是「星斗伤害致死」在 {@code hurt()} 内部同步触发的（P1-2 / v37）。
     *
     * <p>这种结束必须<b>推迟关闭包</b>：客户端此刻正靠
     * {@link com.besson.dice_game.net.ArenaVitalsPayload} 判致死并播击飞动画，
     * 立刻关界面会把整段击飞演出掐掉（用户报过的「打死了但没看到击飞」）。
     * 客户端在 DEATH → FADE 演完会自己 {@code setScreen(null)}，不需要服务端催。</p>
     */
    boolean endDeferredForAnimation() {
        return endDeferred;
    }

    /** 回执超时（客户端卡住 / 改包不发）→ 由 ArenaBattles 每 tick 兜底落地 */
    boolean hitAckOverdue() {
        return awaitingHitAck() && GameClock.now() >= hitDeadlineTick;
    }

    /**
     * 把本轮待结算伤害落地（回执到达 / 回执超时 / 会话结束都走这里，幂等）。
     *
     * <p>只对「未击飞」的本轮生效：击飞轮的 {@code hitDeadlineTick} 一直是 0，
     * 伤害留给 {@link ArenaBattles#end} 在玩家退出星斗场后施加。</p>
     */
    void settleOnHitAck() {
        if (!awaitingHitAck()) {
            return;
        }
        settle();
    }

    /**
     * 一段投掷的力度：与原版 {@code Player#drop(stack, false, ...)} 完全一致 ——
     * 沿视线方向 0.3、竖直方向再 +0.1，外加原版那点随机抖动。
     */
    private static final double VANILLA_DROP_SPEED = 0.3D;
    private static final double VANILLA_DROP_UP = 0.1D;
    /** 二段蓄力投掷的力度：沿用改造前「一段投掷」的力度。 */
    private static final double CHARGED_THROW_SPEED = 0.55D;
    private static final double CHARGED_THROW_UP = 0.16D;

    private void commitOriginalThrow() {
        if(throwCommitted || originalAttack==null || originalAttack.throwStage()==0) return;
        throwCommitted=true;
        LivingEntity a=resolveOriginal(originalAttackerId);
        if(a instanceof ServerPlayer sp) throwHeldWeapon(sp,originalAttack.throwStage()==2);
    }

    /** 将攻方当前手持武器以实体物品形式向前丢出（charged=true 时动量更高）。 */
    private void throwHeldWeapon(ServerPlayer thrower, boolean charged) {
        ItemStack held = originalAttack.selectedHand()==net.minecraft.world.InteractionHand.OFF_HAND
                ? thrower.getOffhandItem() : throwSlot>=0 ? thrower.getInventory().getItem(throwSlot) : ItemStack.EMPTY;
        if (held != throwStack || held.isEmpty() || !ItemStack.isSameItemSameComponents(held, originalAttack.selectedWeapon())) {
            return;
        }
        // 先校验判定时的投掷对象，再扣耐久，最后分栈，避免掉落副本满耐久或复制已损坏道具。
        if (!abnormalEnd || mainStartTick > 0) durability.attack(thrower, defenderEntity());
        if (held.isEmpty()) return;
        ItemStack toDrop = held.split(1);
        thrower.getInventory().setChanged();
        net.minecraft.world.phys.Vec3 look = thrower.getLookAngle().normalize();
        net.minecraft.world.entity.item.ItemEntity itemEnt = new net.minecraft.world.entity.item.ItemEntity(
                thrower.serverLevel(),
                thrower.getX() + look.x * 0.4D,
                thrower.getEyeY() - 0.2D,
                thrower.getZ() + look.z * 0.4D,
                toDrop);
        itemEnt.setPickUpDelay(30);
        if (charged) {
            // 二段蓄力：沿用改造前「一段投掷」的力度
            itemEnt.setDeltaMovement(
                    look.x * CHARGED_THROW_SPEED,
                    look.y * CHARGED_THROW_SPEED + CHARGED_THROW_UP,
                    look.z * CHARGED_THROW_SPEED);
        } else {
            // 一段投掷：与玩家正常丢弃物品（原版 Player#drop）完全一致的力度（L8：使用 thrower.getRandom() 替代 level.random）
            var rand = thrower.getRandom();
            double jitterAngle = rand.nextDouble() * Math.PI * 2.0D;
            double jitterMag = 0.02D * rand.nextDouble();
            itemEnt.setDeltaMovement(
                    look.x * VANILLA_DROP_SPEED + Math.cos(jitterAngle) * jitterMag,
                    look.y * VANILLA_DROP_SPEED + VANILLA_DROP_UP
                            + (rand.nextDouble() - rand.nextDouble()) * 0.1D,
                    look.z * VANILLA_DROP_SPEED + Math.sin(jitterAngle) * jitterMag);
        }
        thrower.serverLevel().addFreshEntity(itemEnt);
        DiceGameMod.LOGGER.info("[星斗场] {} {}丢出武器 {}",
                thrower.getName().getString(), charged ? "蓄力" : "", toDrop.getDisplayName().getString());
    }

    boolean matches(int packetSid,int packetRound,long packetAction) {
        return !ended && Timing.token(sid,rounds,actionId,packetSid,packetRound,packetAction);
    }
    private LivingEntity resolveOriginal(UUID uuid) {
        if(uuid==null) return null;
        return uuid.equals(player.getUUID())?player:uuid.equals(target.getUUID())?target:null;
    }
    private boolean allowedActor(ServerPlayer who,int segment) {
        if(!participates(who)) return false;
        LivingEntity actor=segment==2 || segment==1?koiActor:attackerEntity();
        return actor instanceof ServerPlayer ? who==actor : who==player;
    }
    void acceptAnimation(ServerPlayer who,ArenaAnimStartPayload p) {
        if(!matches(p.sid(),p.round(),p.actionId()) || !defRolled || !allowedActor(who,p.segment())) return;
        if(p.segment()==2) startCaAnim(who);
        else if(p.segment()==mainSegment) startAttackAnim(who);
    }
    void acceptHit(ServerPlayer who,ArenaHitPayload p) {
        if(!matches(p.sid(),p.round(),p.actionId()) || !allowedActor(who,p.segment())) return;
        if(p.segment()==2) { if(caHitDue()) settleCa(); }
        else if(p.segment()==mainSegment && animHitDue()) settleOnHitAck();
    }
    private void startSegment(int segment,long now) {
        if(segment==2) {
            if(!koiCaQueued || caAnimStarted) return;
            caAnimStarted=true; caStartTick=now; caHoldUntilTick=now+KongfuTrigger.CA.hitTick();
            caDeadlineTick=caHoldUntilTick; caEndTick=Timing.endTick(now,2,0);
            if(koiCaDirect) { mainStartTick=now; mainHitTick=caHoldUntilTick; mainEndTick=caEndTick; animAwaitingTrigger=false; commitOriginalThrow(); }
            finalPresentationEndTick=Math.max(finalPresentationEndTick,caEndTick);
            publishFlow(ArenaRoundFlowPayload.Phase.CA,2,now,caHoldUntilTick,caEndTick);
        } else {
            if(mainStartTick>0 || !animAwaitingTrigger) return;
            mainStartTick=now; mainHitTick=now+attackAnimHitTick;
            mainEndTick=Timing.endTick(now,multiHitActive?1:0,attackAnimTotalTicks);
            animAwaitingTrigger=false; animHoldUntilTick=mainHitTick; hitDeadlineTick=mainHitTick;
            finalPresentationEndTick=Math.max(finalPresentationEndTick,mainEndTick);
            publishFlow(segment==1?ArenaRoundFlowPayload.Phase.COUNTER:ArenaRoundFlowPayload.Phase.MAIN,segment,now,mainHitTick,mainEndTick);
        }
    }
    private void publishFlow(ArenaRoundFlowPayload.Phase phase,int segment,long start,long hit,long end) {
        broadcast(new ArenaRoundFlowPayload(sid,nextSeq(),rounds,actionId,chainId,phase,segment,GameClock.now(),start,hit,end,finalPresentationEndTick));
    }
    void tryCompleteRoundMainAttack(long now) {
        if(ended || !Timing.mainComplete(now,mainStartTick,mainEndTick,caEndTick,caKillEndAtTick,
                defRolled,pendingApplied,koiCaQueued,caApplied,mainCompletionPublished)) return;
        mainCompletionPublished=true;
        chainId=actionId;
        publishFlow(ArenaRoundFlowPayload.Phase.WAIT_PURSUIT,mainSegment,mainStartTick,mainHitTick,Math.max(mainEndTick,caEndTick));
        LivingEntity a=resolveOriginal(originalAttackerId),k=resolveOriginal(originalDefenderId);
        if(!abnormalEnd && a!=null && k!=null && a.isAlive() && k.isAlive()) {
            PursuitRound round=new PursuitRound(id,sid,rounds,actionId,chainId,originalAttackerId,originalDefenderId,
                    originalDefense,koiAttackMode>0 && attackRanged,koiAttackMode>0 && attackRanged,now);
            pursuitStarted=true;
            if(ChaseEngine.begin(round,pursuitHost)) {
                publishFlow(ArenaRoundFlowPayload.Phase.PURSUIT,mainSegment,now,now,ChaseEngine.presentationEndTick(id,sid,rounds,actionId));
                return;
            }
        }
        markRoundComplete(now);
    }
    private void markRoundComplete(long now) {
        if(roundComplete) return;
        roundComplete=true; roundCompleteTick=now;
        finalPresentationEndTick=Math.max(finalPresentationEndTick,now);
        publishFlow(ArenaRoundFlowPayload.Phase.ROUND_COMPLETE,mainSegment,mainStartTick,mainHitTick,now);
    }
    /** /kill 或虚空等强制处决致死：标记立即无条件退出星斗场，防止任何未知状态机异常卡死。 */
    void markBypassDeathExit(End reason) {
        if (ended || reason == null) {
            return;
        }
        this.forcedBypassDeathEnd = reason;
        this.endDeferred = false;
    }

    boolean hasBypassDeathExit() {
        return this.forcedBypassDeathEnd != null;
    }

    void tickPresentation(long now) {
        if(ended) return;
        if (forcedBypassDeathEnd != null) {
            End reason = forcedBypassDeathEnd;
            forcedBypassDeathEnd = null;
            deferredExceptionalEnd = null;
            settling = false;
            authorizedSource = null;
            endDeferred = false;
            ArenaBattles.finishBypassDeath(this, reason);
            return;
        }
        if(deferredExceptionalEnd!=null && !settling && authorizedSource==null) {
            End reason=deferredExceptionalEnd; deferredExceptionalEnd=null;
            ArenaBattles.finishExceptional(this,reason); return;
        }
        // Death callbacks only record intent. This observes the final state after all cancellation handlers.
        if(!player.isAlive() || !target.isAlive()) {
            if(!deathObserved) { deathObserved=true; finalPresentationEndTick=Timing.deathEndTick(now,finalPresentationEndTick); }
            if(!defRolled || (!roundComplete && now >= finalPresentationEndTick)) { mainCompletionPublished=true; markRoundComplete(now); }
            pendingEndReason=!player.isAlive()?End.PLAYER_DEAD:End.TARGET_LOST;
            if(!settling && authorizedSource==null) ChaseEngine.cancelSession(id,sid,!player.isAlive()?"HOLDER_DEAD":"TARGET_DEAD");
        }
        if(defRolled && !settleSuspended) {
            if(animAwaitingTrigger && now>=judgeTick+HIT_ACK_TIMEOUT_TICKS) startSegment(mainSegment,now);
            if(koiCaQueued && !caAnimStarted && !koiCaDirect && mainStartTick>0 && now>=mainStartTick+41) {
                if(pendingCaTarget!=null && pendingCaTarget.isAlive()) startSegment(2,now);
                else { caApplied=true; refundKoiCa(); }
            }
            if(animHitDue()) settleOnHitAck();
            if(caHitDue()) settleCa();
            tryCompleteRoundMainAttack(now);
        }
        if(!Timing.readyToRelease(now,finalPresentationEndTick,roundComplete,settling,authorizedSource!=null)) return;
        if(pendingCancelRequester!=null) {
            ServerPlayer leaver=pendingCancelRequester; pendingCancelRequester=null;
            if(shouldForceCounterOnForfeit(leaver) && player.isAlive() && target.isAlive()) {
                forfeitRequesters.add(leaver.getUUID());
                pendingEndReason=End.FORFEIT;
                extend();
                if (isPvp() && attackerEntity() instanceof ServerPlayer counterAtk
                        && !forfeitRequesters.contains(counterAtk.getUUID())) {
                    // H3：PvP 反击轮保留原守方（现攻方）完整出牌/投掷/爆回/CA 权；仅自动锁定已逃跑的新守方准备就绪
                    defPrepReady = true;
                    defLocked = true;
                    defPrepDeadlineTick = 0L;
                    confirmDeadlineTick = atkPrepDeadlineTick;
                    broadcastTiming();
                } else {
                    // PvE（生物反击）或 PvP 反击轮双方均已主动放弃：直接补结反击轮，避免卡死
                    rollAttacker(false);
                    judge(true, true);
                }
                return;
            }
            if (pendingEndReason == null) pendingEndReason = End.CANCELLED;
        }
        boolean roundAdvanceReady = false;
        if(pendingEndReason==null && !roundReadyPlayers.isEmpty()) {
            if(!isPvp()) {
                roundAdvanceReady = true;
            } else {
                boolean bothReady = roundReadyPlayers.contains(player.getUUID())
                        && defenderPlayer != null && roundReadyPlayers.contains(defenderPlayer.getUUID());
                boolean graceExpired = firstRoundRequestTick > 0L && now >= firstRoundRequestTick + 60L;
                roundAdvanceReady = bothReady || graceExpired;
            }
        }
        if(pendingEndReason==null && roundAdvanceReady) {
            roundReadyPlayers.clear();
            firstRoundRequestTick = 0L;
            if(canStartCounter() && player.isAlive() && target.isAlive()) { extend(); return; }
            pendingEndReason=End.FINISHED;
        }
        if(pendingEndReason==null && now>=roundCompleteTick+100) {
            if(canStartCounter() && player.isAlive() && target.isAlive() && (isPvp() || !player.isCreative())) { extend(); return; }
            pendingEndReason=End.FINISHED;
        }
        if(pendingEndReason!=null) {
            if(exitReadyTick==0) {
                final long EXIT_FADE_TICKS = 7L;
                exitReadyTick=Math.max(now,finalPresentationEndTick)+EXIT_FADE_TICKS;
                publishFlow(ArenaRoundFlowPayload.Phase.EXIT_READY,mainSegment,now,now,exitReadyTick);
            }
            if(now>=exitReadyTick) ArenaBattles.finishPresentation(this,pendingEndReason);
        }
    }
    void requestRound(ServerPlayer who) {
        // L4：仅在 roundComplete 后受理反击轮就绪包，防止客户端提前抢跑跳过对手宽限期
        if(ended || !roundComplete || who==null || !participates(who)) return;
        if(roundReadyPlayers.add(who.getUUID()) && firstRoundRequestTick==0L) {
            firstRoundRequestTick=GameClock.now();
        }
    }
    void requestCancel(ServerPlayer who,boolean finished) {
        if (ended || who == null || !participates(who)) {
            return;
        }
        if (finished) {
            // 正常播放完成只表示本端就绪。即使客户端没预见反击，也要按服务端判定
            // 正常换边并开放新窗口，不能进入认输分支替守方直接掷骰、选防御。
            requestRound(who);
            return;
        }
        // H3：主动逃跑/认输/关闭，幂等锁防同一人重复或后发者覆盖先发 pendingCancelRequester
        if (!forfeitRequesters.add(who.getUUID())) {
            return;
        }
        if (pendingCancelRequester == null) {
            pendingCancelRequester = who;
        }
        if (roundComplete) {
            return;
        }
        applySideForfeit(who);
    }

    /** H3：仅针对已主动放弃的守方锁定无牌普通防御，不剥夺正常玩家的防御/闪避/爆回权。 */
    private void lockForfeitedDefenderChoice() {
        if (ended || defRolled || !atkRolled) {
            return;
        }
        defLocked = true;
        koiAttackMode = 0;
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                new com.besson.dice_game.combat.duel.ArenaReadyEvent(
                        com.besson.dice_game.combat.duel.ArenaReadyEvent.Side.DEFENDER,
                        sid, null, attackerEntity(), defenderEntity(), true));
        judge(true, false);
    }

    /** H3：仅锁定主动发取消包的一方自己放弃，绝不调用 forceDefense() 强锁对手，也不打断攻方准备阶段。 */
    private void applySideForfeit(ServerPlayer who) {
        LivingEntity atk = attackerEntity();
        LivingEntity def = defenderEntity();
        if (who == atk) {
            if (!atkRolled) {
                if (isPvp()) {
                    if (!atkPrepReady) {
                        atkPrepReady = true;
                        atkLocked = true;
                        atkPrepDeadlineTick = 0L;
                        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                                new com.besson.dice_game.combat.duel.ArenaReadyEvent(
                                        com.besson.dice_game.combat.duel.ArenaReadyEvent.Side.ATTACKER,
                                        sid, who, atk, def, true));
                        if (defPrepReady) {
                            rollAttacker(false);
                        } else {
                            confirmDeadlineTick = defPrepDeadlineTick;
                            broadcastTiming();
                        }
                    }
                } else {
                    // PvE：攻方玩家主动放弃，仅以当前牌自动确认并按生物权威规则完成抉择（不卡死，也不强迫生物防御）
                    net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                            new com.besson.dice_game.combat.duel.ArenaReadyEvent(
                                    com.besson.dice_game.combat.duel.ArenaReadyEvent.Side.ATTACKER,
                                    sid, who, atk, def, true));
                    rollAttacker(false);
                    if (!ended && atkRolled && !defRolled && !(def instanceof ServerPlayer)) {
                        judge(mobChoosesDefense(def), false);
                    }
                }
            } else if (!defRolled && !isPvp() && !(def instanceof ServerPlayer)) {
                judge(mobChoosesDefense(def), false);
            }
            return;
        }
        if (who == def) {
            defLocked = true;
            if (!atkRolled) {
                if (isPvp()) {
                    // 仅锁定守方准备就绪，绝不打断攻方准备阶段或压缩攻方选牌窗口
                    if (!defPrepReady) {
                        defPrepReady = true;
                        defPrepDeadlineTick = 0L;
                        if (atkPrepReady) {
                            rollAttacker(false);
                        } else {
                            confirmDeadlineTick = atkPrepDeadlineTick;
                            broadcastTiming();
                        }
                    }
                } else if (!(atk instanceof ServerPlayer)) {
                    // PvE 生物攻方无客户端，推进生物掷骰并由 rollAttacker 末尾自动锁定该认输守方普通防御
                    net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                            new com.besson.dice_game.combat.duel.ArenaReadyEvent(
                                    com.besson.dice_game.combat.duel.ArenaReadyEvent.Side.ATTACKER,
                                    sid, null, atk, def, true));
                    rollAttacker(false);
                }
            } else if (!defRolled) {
                lockForfeitedDefenderChoice();
            }
        }
    }
    boolean deferEnd(End reason) {
        if(ended) return false;
        if(reason==End.FINISHED || reason==End.CANCELLED || reason==End.FORFEIT || reason==End.TIMEOUT) {
            pendingEndReason=reason;
            if(!atkRolled) forceAutoConfirm(); forceDefense();
            return true;
        }
        if(reason==End.PLAYER_DEAD || (reason==End.TARGET_LOST && !targetUnloaded)) {
            // Synchronous hurt callback must not tear down the host before RESULT/bonus consumption.
            if(defRolled) { pendingEndReason=reason; return true; }
        }
        if(settling || authorizedSource!=null) { deferredExceptionalEnd=reason; return true; }
        return false;
    }
    void settleExceptionalExit() {
        if(!atkRolled) forceAutoConfirm(); forceDefense();
        settle();
        if(koiCaQueued && !caApplied) {
            caAnimStarted=true; caHoldUntilTick=GameClock.now();
            settleCa();
        }
    }
    void cancelPursuitForExit() {
        abnormalEnd=true;
        ChaseEngine.cancelSession(id,sid,"SESSION_CLOSED");
    }
    /** Only this DamageSource object and complete live tuple can authorize a third-party pursuit. */
    boolean permitsPursuit(LivingEntity victim,net.minecraft.world.damagesource.DamageSource source) {
        return source==authorizedSource && authorizedRound!=null && authorizedEntry>0 && authorizedRef!=null
                && pursuitHost.isCurrent(authorizedRound) && victim.getUUID().equals(authorizedRound.targetId())
                && source.getEntity()!=null && source.getEntity().getUUID().equals(authorizedRef.ownerId())
                && authorizedRef.holderId().equals(authorizedRound.holderId());
    }
    private final PursuitHost pursuitHost=new PursuitHost() {
        @Override public net.minecraft.server.MinecraftServer server() { return player.getServer(); }
        @Override public boolean isCurrent(PursuitRound r) {
            return !ended && !abnormalEnd && r.battleId().equals(id) && matches(r.sid(),r.round(),r.actionId())
                    && r.chainId()==chainId && r.holderId().equals(originalAttackerId) && r.targetId().equals(originalDefenderId);
        }
        @Override public LivingEntity resolveParticipant(UUID id) { return resolveOriginal(id); }
        @Override public ArenaActorSnapshot captureOwner(ServerPlayer owner) { return ArenaActorSnapshot.capture(owner); }
        @Override public Impact apply(PursuitRound r,long entryId,ChaseState.SourceRef ref,ServerPlayer owner,DamageResult damage) {
            if(!isCurrent(r) || entryId<=0 || !ref.ownerId().equals(owner.getUUID()) || !ref.holderId().equals(r.holderId())
                    || !PursuitLifecycle.isValid(resolveOriginal(r.holderId()),ref)) throw new IllegalStateException("Stale pursuit impact");
            LivingEntity victim=resolveOriginal(r.targetId());
            if(victim==null || !victim.isAlive() || !owner.isAlive() || owner.hasDisconnected()
                    || resolveOriginal(r.holderId())==null || !resolveOriginal(r.holderId()).isAlive()) throw new IllegalStateException("Unavailable pursuit actor");
            if(authorizedSource!=null) throw new IllegalStateException("Reentrant pursuit impact");
            if(!committedPursuitEntries.add(entryId)) throw new IllegalStateException("Duplicate pursuit impact");
            authorizedRound=r; authorizedEntry=entryId; authorizedRef=ref;
            try {
                authorizedSource=ArenaDamage.createSource(victim,owner);
                int actual=ArenaDamage.applyResolved(victim,owner,damage,authorizedSource);
                ArenaStats.Vitals v=ArenaStats.get(victim);
                return new Impact(actual,!victim.isAlive()?0:v==null?(int)Math.ceil(victim.getHealth()+victim.getAbsorptionAmount()):v.hp,
                        v==null?(int)Math.ceil(victim.getMaxHealth()):v.maxHp,victim.getHealth(),victim.getAbsorptionAmount(),!victim.isAlive());
            } finally { authorizedSource=null; authorizedRound=null; authorizedEntry=0; authorizedRef=null; }
        }
        @Override public void send(ArenaChasePayload payload) {
            if(ended || payload.sid()!=sid || payload.round()!=rounds || payload.actionId()!=actionId || !payload.battleId().equals(id)) return;
            if(payload.kind()==ArenaChasePayload.Kind.PLAN) finalPresentationEndTick=Math.max(finalPresentationEndTick,payload.plan().endTick());
            if(payload.kind()==ArenaChasePayload.Kind.RESULT) {
                long resultEnd=payload.result().dead()
                        ? Timing.deathEndTick(payload.result().serverTick(),payload.result().endTick()) : payload.result().endTick();
                finalPresentationEndTick=Math.max(finalPresentationEndTick,resultEnd);
                if(payload.result().dead()) pendingEndReason=End.TARGET_LOST;
            }
            if(payload.kind()==ArenaChasePayload.Kind.CANCEL) finalPresentationEndTick=Math.max(finalPresentationEndTick,payload.cancel().presentationEndTick());
            broadcast(payload.withSeq(nextSeq()));
        }
        @Override public void complete(PursuitRound r,long endTick) {
            if(!isCurrent(r)) return;
            finalPresentationEndTick=Math.max(finalPresentationEndTick,endTick);
            markRoundComplete(GameClock.now());
        }
    };

}
