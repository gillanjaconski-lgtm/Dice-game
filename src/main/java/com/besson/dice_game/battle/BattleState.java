package com.besson.dice_game.battle;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.besson.dice_game.combat.AttackSnapshot;

import com.besson.dice_game.card.CardDef;

import net.minecraft.world.entity.LivingEntity;

/**
 * 星斗场战斗状态（纯数据，不含逻辑）。
 *
 * <p>拆分自 ArenaScreen，便于后续把状态搬到服务端 / 做多人同步。</p>
 */
public final class BattleState {

    public enum Phase {
        INTRO, PLAY, READY, DICE_A, CHOOSE, CHOSEN, DICE_D, FAILED, DODGED,
        SECOND, RESOLVE, ATTACK, WAIT_CHAIN, CHASE, SETTLE, DEATH, FADE
    }

    // ---- 阶段 ----
    public Phase phase = Phase.INTRO;
    public long phaseStart = System.nanoTime();

    // ---- 角色 ----
    public LivingEntity atkEntity;
    public LivingEntity defEntity;
    /** 与玩家对战的生物（不随攻守互换变化） */
    public LivingEntity mobEntity;
    // ---- v35：跨维度对手显示（由 ArenaOpenPayload 下发，客户端专用） ----
    /** 对手显示名（服务端权威，跨维度时本维度拿不到实体也不至于显示空名/错名） */
    public String opponentName = "";
    /** 对手实体类型 ID（如 {@code minecraft:spider} / {@code minecraft:player}） */
    public String opponentTypeId = "";
    /** 对手与本地玩家是否不在同一维度（true 时本维度一定取不到实体，绝不回退到附近 Enemy） */
    public boolean crossDimension;
    /** 跨维度时客户端构造的「仅用于渲染」临时预览实体（玩家对手或创建失败时为 null） */
    public LivingEntity opponentPreview;
    /** true = 玩家为攻方；false = 玩家为守方（反击后） */
    public boolean playerIsAttacker = true;
    public boolean defeated;
    /** 进场时冻结的血量（<0 表示未冻结） */
    public float frozenAtk = -1f;
    public float frozenDef = -1f;

    // ---- 数值 ----
    public int atkHp = 1;
    public int atkMax = 1;
    public int atkAtk = 1;
    public int atkDef = 1;
    public int defHp = 1;
    public int defMax = 1;
    public int defAtk = 1;
    public int defDef = 1;

    // ---- 虚拟数值覆盖（-1 = 不覆盖，直接读实体属性） ----
    /** 服务端会话进场时统计的虚拟数值；战斗期间属性怎么变都不影响结算 */
    public int atkAtkOverride = -1;
    public int atkDefOverride = -1;
    public int defAtkOverride = -1;
    public int defDefOverride = -1;
    public int atkHpOverride = -1;
    public int atkMaxOverride = -1;
    public int defHpOverride = -1;
    public int defMaxOverride = -1;
    public int atkDice = 1;
    public int defDice = 1;
    public boolean lethal;
    /**
     * 是否已经用「服务端实际值」判定过致死（协议 v37）。
     *
     * <p>旧实现是在 SECOND 阶段用 {@code defHpAfter}（预测值）判的，预测与实际
     * 一旦错位就会出现「播了击飞但没死」或「死了却没播击飞」。
     * 现在改由 {@code ArenaVitalsPayload} 到达后置真，ATTACK 阶段等它。</p>
     */
    public boolean lethalDecided;
    /**
     * 服务端下发的<b>实际伤害</b>（造成伤害前后的血量差，不含黄心吸收的量）。
     * {@code -1} = 还没收到，渲染时回退到公式值 {@code damage()}。
     */
    public int srvAppliedDamage = -1;
    /**
     * ★ 2026-12-05：服务端权威的「本次实际值是否来自 <b>锦鲤 CA 月牙醉崩击杀守方</b>」。
     *
     * <p>由 {@code ArenaVitalsPayload.caKill} 写入，只有 {@code ArenaBattle#settleCa()} 的击杀分支
     * 会下发 {@code true}。客户端仅在它为真、且 CA 电影舞台正在播到 S15 最后一次扯喉主伤害节点时，
     * 才弹出超大号「剧终」终结演出 —— 普通 CA 未击杀 / 爆回 / 普攻一律不弹。</p>
     */
    public boolean caKill;
    // ---- 手牌加成 ----
    public int defCardBonus;
    public int defPlayedMin;
    public int defPlayedMax;
    public final List<CardDef> defPlayed = new ArrayList<>();
    public int atkCardBonus;
    public int playedMin;
    public int playedMax;
    public final List<CardDef> played = new ArrayList<>();
    public boolean cardsLocked;
    public boolean fullPower;

    // ---- 三段公式：原始输入与显示结果分离 ----
    /** 未经①缩放的基础攻击；-1仅供未收到权威输入的本地预览回退至atkAtk。 */
    public int rawBaseAttack = -1;
    /** ① 投掷 / 骇客 / 本次爆回；同位置加算。 */
    public double baseAttackPercent;
    /** ② 运功 / CA / 筹码percent；全力只读fullPower，不能再加在这里。 */
    public double attackTotalPercent;
    /** ③ 命定与适用的爆回失败；独立减伤不进入这里。 */
    public double takenPercent;
    /** 面板保底之后的固定减伤，可把伤害压到0。 */
    public int flatReduce;
    /** 本次有向攻击的权威分项，显示攻击绝不能回写为rawBaseAttack。 */
    public BattleRules.DamageResult formulaResult;
    /** 原守方最终骰点/抉择确定后冻结的防御；反爆回不覆盖它。 */
    public BattleRules.DefenseBreakdown defenseBreakdown;
    public AttackSnapshot originalAttack;
    public long actionId;
    public UUID roundAttackerId;
    public UUID roundDefenderId;
    public int round;
    /**
     * 守方减伤的**独立乘数**（1.0 = 无减伤）。
     *
     * <p>锦鲤这类「最终伤害 ×(1−x)」走这里，不参与上面的 Σ百分比。</p>
     */
    public double damageMultiplier = 1.0D;
    /** 暗影突袭：本场无法被反击 */
    public boolean noCounter;

    // ---- 守方抉择 ----
    /** 守方抉择：true=防御 false=闪避 */
    public boolean choiceDefense = true;
    /** 锦鲤守方进攻模式（0=无，1=普通进攻，2=长按消耗2方块值强化+金色描边流光） */
    public int koiAttackMode;
    /** 协议 v48：服务端判定的「本轮攻方攻击是否按远程结算」（动画与锦鲤规避判定同源）。 */
    public boolean attackRanged;
    /** 锦鲤主动爆回准备状态（服务端权威）：0=未开启，1=爆回，2=金色强化爆回。 */
    public int koiBakkaiMode;
    /** 爆回期间是否已排队 CA（服务端已扣 18 方块值）。 */
    public boolean koiCaQueued;
    /** CA 动画 ID（服务端下发，爆回最后一击定格结束后无缝切换）。 */
    public String koiCaAnimId = "";
    /** CA 动画推进时长（秒）。 */
    public float koiCaFlowSeconds;
    /** 客户端是否已经把爆回动画切换成 CA 动画。 */
    public boolean koiCaChained;
    /** 攻方投掷状态（0=普通，1=投掷 115%，2=蓄力投掷 130%） */
    public int throwStage;
    /** 筹码特殊姿态位掩码常量：0=无，1=活版门（趴姿+头顶活版门），2=三高方块（3格泥土+潜行低头），3=三高方块+活版门组合（3格泥土顶趴姿+头顶活版门）。 */
    public static final byte CHIP_ANIM_NONE = 0;
    public static final byte CHIP_ANIM_TRAPDOOR = 1;
    public static final byte CHIP_ANIM_THREE_DIRT = 2;
    public static final byte CHIP_ANIM_BOTH = 3;
    /** 当前轮次攻方 / 守方的筹码特殊姿态（服务端权威下发，触发后整场保持）。 */
    public byte atkChipAnimMode;
    public byte defChipAnimMode;
    /**
     * ★ 2026-12：本轮是否为「守方锦鲤选『进攻』→ 反击爆回」。
     *
     * <p>为真时<b>不再对调攻/守槽位</b>：守方留在守方位置，爆回动画以<b>镜像（从右往左）</b>播放，
     * 与「自己作为攻方用爆回」时的从左往右完全对称。真正被打飞 / 掉血的是<b>攻方槽位</b>。</p>
     */
    public boolean koiCounterBakkai;
    /**
     * ★ 2026-12：<b>本地玩家本人</b>本场是否已经使用过爆回（服务端权威，整场有效、换边不重置）。
     *
     * <p>为真时客户端禁用再次触发（攻方长按准备按钮 / 守方长按闪避按钮）以及金色描边提示。</p>
     */
    public boolean koiBakkaiUsed;
    /** 服务端算出的最终伤害（-1 = 还没下发，回退本地公式） */
    public int finalDamage = -1;
    /** 服务端判定：守方是否还有反击资源 */
    public boolean counterAvailable;
    public boolean dodged;
    public boolean dodgeFailed;
    public int mobDisplayHp = -1;
    public boolean pendingDodgeSwitch;
    public boolean dodgeSwitched;
    public boolean awaitChoice;
    public long choiceStart;

    // ---- 时间 ----
    public long sepStart;
    public long dealStart;
    public long pickStart;
    /**
     * ★ 2026-11-23（用户要求 3）：守方抉择完成后「双方拉近」动画的起始时刻（nanoTime）。
     *
     * <p>0 = 未开始。一旦置位，{@code ArenaGeometry#currentSeparation()} 会把
     * 「拉开位移」按 1→0 回放（位移方向与开场相反），即回到刚进场时的距离。</p>
     */
    public long contractStart;
    /**
     * 本轮攻击动画推进结算时长（秒）。0.75 = 原版挥手；自定义招式时由服务端下发
     * （如爆回 = 1.78s 命中后即推进后续结算，动画本体则继续播满 3.10s）。
     */
    public float attackAnimDuration = 0.75f;
    /**
     * 协议 v45：本轮攻击动画 ID（空串 {@code ""} = 普通 0.3s 原版平移攻击；
     * 非空 = 具体 Bedrock 动画名，如 {@code "animation.dice_game.bakkai"}）。
     */
    public String attackAnimId = "";
    /** 本轮是否使用服务端下发的自定义/怪物定时攻击动画（非空 ID 即为是）。 */
    public boolean hasCustomAttackAnim() {
        return attackAnimId != null && !attackAnimId.isEmpty();
    }

    /** 本轮是否为怪物原版攻击演出（ID 带 {@code "mob:"} 前缀，零 GeckoLib 依赖）。 */
    public boolean hasMobAttackAnim() {
        return com.besson.dice_game.combat.MobAttackStyle.isMobAnimId(attackAnimId);
    }

    /** 本轮是否为玩家 GeckoLib 自定义招式（如爆回 / CA）。 */
    public boolean hasPlayerCustomAttackAnim() {
        return hasCustomAttackAnim() && !hasMobAttackAnim();
    }
    /**
     * ★ 2026-11-23（用户要求 3）：真实伤害到达时刻（nanoTime）。
     *
     * <p>伤害数字从这一刻开始播（`ArenaView#drawHitFx` 用它当相位时间），
     * 保证「数字出现的时刻 = 实际掉血的时刻」，且数值用真实前后血量差。0 = 未到达。</p>
     */
    public long hitFxStart;
    /** 自定义招式动画的本地开始时刻（ms）；0 = 未开始。 */
    public long kongfuStartMs;
    /** H5：本轮进入 ATTACK 阶段的独立起始时刻（nanoTime，不因致死切 DEATH/WAIT_CHAIN 被覆盖）；0 = 未开始。 */
    public long attackStartNs;

    /** 返回自本轮进入 ATTACK 起的已过秒数（未开始时返回 {@code -1f}）。 */
    public float attackElapsedSec() {
        return attackStartNs == 0L ? -1f : Math.max(0f, (System.nanoTime() - attackStartNs) / 1_000_000_000f);
    }
    /** 多段子打击点已触发索引（确保每个前置打击时刻每轮精确触发一次，不改伤害逻辑）。 */
    public int kongfuSubHitIndex;
    /** 怪物攻击音效提示已播位图（每轮复位，防止同一音效重复播放）。 */
    public int mobAudioCueMask;
    public long subHitShakeStartNs;
    /** 客户端守方前段短暂受击红闪/轻抖起始时刻（nanoTime，0 = 无）。 */
    public long subHitFlashStartNs;
    /** 客户端守方前段受击微抖方向（+1 / -1 交替）。 */
    public int subHitShakeDir = 1;
    /**
     * ★ 2026-11-23（用户要求 3）：攻方是否已经「贴到守方身前」。
     *
     * <p>伤害落地后置 true，之后**不再瞬移回原位**（未击杀也留在贴身位），直到下一轮重置。</p>
     */
    public boolean atkLunged;

    // ---- 标志位 ----
    public boolean sixPlayed;
    public boolean damageApplied;
    /** 已排队结算（防止重复排队） */
    public boolean damageScheduled;
    public boolean landPlayed;
    public boolean resultPlayed;
    public boolean confettiSpawned;

    // ---- 点数 / 拖拽 ----
    /** 本场可用点数槽上限（基础 3，每星 +1） */
    public int pointsMax = 3;
    public int usedPoints;
    /** 双方能量（出牌点数）快照，由服务端 ArenaEnergyPayload 下发；-1 表示还没收到 */
    public int atkMaxPts = -1;
    public int atkUsedPts = -1;
    public int defMaxPts = -1;
    public int defUsedPts = -1;
    public int dragIdx = -1;
    public double dragX;
    public double dragY;

    // ---- 标示牌数值动画 ----
    public int lastMin = -1;
    public int lastMax = -1;
    public long bannerAnim;
    public int lastDefMin = -1;
    public int lastDefMax = -1;
    public long bannerAnimDef;

    // ---- 特效 ----
    /** 点数消耗动画：{slotIndex, startNanos} */
    public final List<float[]> pipFx = new ArrayList<>();
    /** 星光粒子：{x0, y0, vx, vy, startNanos, size} */
    public final List<float[]> sparks = new ArrayList<>();
    /** 胜利彩带：{x0, y0, vx, vy, startNanos, size, colorIndex} */
    public final List<float[]> confetti = new ArrayList<>();
    /** 白色反冲粒子：{x0, y0, vx, vy, start, size, life} */
    public final List<float[]> shockFx = new ArrayList<>();
    public float[] smokePos;
    public long smokeStart;
}
