package com.besson.dice_game.client;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.net.*;
import com.besson.dice_game.combat.AttackSnapshot;
import com.besson.dice_game.client.arena.ArenaChasePresentation;
import java.util.UUID;
import java.util.Map;
import java.util.HashMap;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;

import com.besson.dice_game.client.arena.ArenaFx;
import com.besson.dice_game.client.arena.ArenaGeometry;
import com.besson.dice_game.client.arena.ArenaMetrics;
import com.besson.dice_game.client.arena.ArenaHud;
import com.besson.dice_game.client.arena.ArenaPlatform;
import com.besson.dice_game.client.arena.ArenaView;
import com.besson.dice_game.client.arena.HandView;
import com.besson.dice_game.battle.BattleHand;
import com.besson.dice_game.battle.BattleRules;
import com.besson.dice_game.battle.BattleState;
import com.besson.dice_game.battle.BattleState.Phase;
import com.besson.dice_game.card.CardDef;
import com.besson.dice_game.card.CardItem;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.lwjgl.glfw.GLFW;

/**
 * 服务端会话驱动的星斗场战斗界面。
 *
 * <p>素材：{@code textures/gui/arena2/}；布局：{@link ArenaMetrics}（支持角色绑定）。</p>
 *
 * <p>本轮实现：入场星形 → 出牌/准备 → 骰点 → 结算 → 攻击 → 击飞 → 淡出。
 * 计数牌 / 战斗牌 / 第二次骰点 / 反击 留待下一步。</p>
 */
public class ArenaScreen extends Screen {

    private static final String BASE = "textures/gui/arena2/";
    public static final String BUILD = "arena2-a1";

    static final float INTRO_GROW = 0.35f;
    static final float INTRO_SHRINK = 0.45f;
    static final float DICE_ROLL = 0.50f;
    static final float T_READY = 0.30f;
    private static final float T_CHOOSE = 0.60f;
    static final float T_RESOLVE = 0.80f;
    static final float T_ATTACK = 0.75f;
    static final float T_DEATH = 2.70f;
    static final float T_FADE = 0.34f;

    /**
     * 致死判定等待「服务端实际值」的超时（ATTACK 阶段内的秒数，协议 v37）。
     *
     * <p>时间预算：回执在 ATTACK 起始（0s）发出 → 服务端同一 tick 落地并回发
     * {@code ArenaVitalsPayload} → 单机/同区服通常 0.05~0.15 秒到达。
     * ATTACK 全长 0.75 秒，留 0.20 秒给「击飞前摇 + 结果音效」，
     * 所以 0.55 秒是「正常网络必到、异常网络不卡演出」的分界点。</p>
     *
     * <p>超时后回退到 {@code srvDefHpAfter}（预测值）判定，与旧行为一致 ——
     * 宁可偶尔判错，也不能让界面卡在 ATTACK 不动。</p>
     */
    static final float LETHAL_DECIDE_TIMEOUT = 0.55f;

    private static final ResourceLocation T_STAR = tex("star");
    private static final ResourceLocation[] DICE = new ResourceLocation[7];

    static {
        for (int i = 1; i <= 6; i++) {
            DICE[i] = tex("dice/die_" + i);
        }
    }

    private static ResourceLocation tex(String p) {
        return ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, BASE + p + ".png");
    }

    final ArenaMetrics L = ArenaMetrics.STANDARD;

    /** 战斗状态（拆出后便于后续上服务端） */
    final BattleState S = new BattleState();

    // ---- 界面/输入状态（留在 Screen） ----
    private static final int POINTS_MAX = 6;
    /** 卡面有效区宽高比（素材 88x128 内容，左右各 20px 透明） */
    private static final float CARD_ASPECT = 88f / 128f;
    final BattleHand hand = new BattleHand(S);
    final ArenaFx fx = new ArenaFx(S);
    final ArenaGeometry geo = new ArenaGeometry(S, L);
    final ArenaView view = new ArenaView(S, geo);
    final ArenaChasePresentation chase = new ArenaChasePresentation();
    private final Map<String, Integer> channelSeq = new HashMap<>();
    private final Map<UUID, Integer> healthSeq = new HashMap<>();
    int activeSegment;
    long segmentEndTick;
    long finalEndTick;
    long exitReadyEndTick;
    boolean roundComplete;
    boolean exitReady;
    boolean pendingServerClose;
    private ArenaRoundFlowPayload pendingCaFlow;
    private UUID pendingDeferredDeathTarget;
    private boolean pendingDeferredVitals;
    private boolean pendingDeferredHitFx;
    private int pendingDeferredDamage;
    private long chainWaitStartNs;
    private long throwRequestSeq;
    private long throwAckSeq = -1;
    private boolean completionIntentSent;
    private ArenaActorSnapshot animationActorSnapshot;
    private UUID animationActorId;
    private UUID animationTargetId;
    private UUID pursuitDeadTarget;
    private long pursuitHitNs;
    private int pursuitDamage = -1;
    final HandView handView = new HandView(S, hand, fx);
    private final BattleRules rules = new BattleRules(S);
    final ArenaHud hud = new ArenaHud(S, hand, this::rect);
    boolean pressed;
    long pressTime;
    boolean pressHandled;

    // ---- 拆分局：绘制 / 输入委托（纯搬移，状态仍在本类） ----
    private final ArenaBattleRenderer renderer = new ArenaBattleRenderer(this);
    final ArenaInput input = new ArenaInput(this);
    private final ArenaPhaseController phaseController = new ArenaPhaseController(this);

    // ---- 按钮按下比例：原作风格，无过渡动画，按下即到位 ----
    /** 按下时缩到的比例 */
    static final float PRESS_SHRINK = 0.75f;

    /** 正被按住的守方按钮：0=防御 1=闪避 -1=无（两个按钮各自独立） */
    int choiceHeld = -1;

    // ---- 步骤 A：服务端下发时指定的对手（-1 = 未指定） ----
    private static int pendingTargetId = -1;

    /** 服务端下发的点数槽上限（3 + 星级） */
    private static int pendingPointsMax = 3;

    /** 服务端指定的角色：0 = 攻方，1 = 守方（PvP） */
    private static int pendingRole = 0;
    /**
     * v35：跨维度对手显示三要素（由 {@code ArenaOpenPayload} 下发）。
     *
     * <p>跨维度开战时客户端 {@code mc.level.getEntity(pendingTargetId)} 必然取不到实体；
     * 此时<b>绝不回退</b>到「附近最近的 Enemy」，而是用服务端下发的名字 + 类型 ID 走跨维度占位表现。</p>
     */
    private static String pendingOpponentName = "";
    private static String pendingOpponentTypeId = "";
    private static UUID pendingOpponentUuid;
    private static boolean pendingCrossDimension;
    /** 本界面实例是否已上报结束（避免重复发包） */
    private boolean cancelSent;

    /**
     * 当前活跃实例（可能被暂停界面盖住）。
     *
     * <p>服务端包以前用 {@code mc.screen instanceof ArenaScreen} 路由，
     * 一开暂停界面就全部丢失 —— 判定永远到不了，界面只能等超时。</p>
     */
    private static ArenaScreen instance;
    /** 正在切到暂停界面：此时 {@link #removed()} 不能当成「退出战斗」 */
    private boolean switchingToPause;

    // ---- 协议 v2 ----
    /** 服务端下发的会话号（-1 = 没有） */
    static int activeSid = -1;
    /** 已应用的最大序号：小于等于它的包直接丢 */
    private static int lastSeq = -1;
    /** 服务端下发的初始血量 {atkHp, atkMax, defHp, defMax} */
    private static int[] pendingHp;
    /**
     * 服务端下发的面板攻防 {atkAtk, atkDef, defAtk, defDef}（协议 v24）。
     *
     * <p>面板以前在 {@code init()} 里读本地实体属性，而遗物的进场攻击是 transient
     * 属性修正器、同步包比打开界面晚一 tick —— 破损金币袋 +30%、九全大补丸、
     * 危险刀刃的 +标记×2 全都显示不出来。现在一律以服务端算好的数为准。</p>
     */
    private static int[] pendingPanel;
    /** v30：不含筹码/技能加成的「局外面板」，入场动画期间先用它 */
    private static int[] pendingPanelBase;
    /** A3 · v34：服务端下发的攻方确认截止时间戳（0 = 无窗口） */
    private static long pendingConfirmDeadline;
    /** A3 · v34：服务端下发的挂机惩罚层数（0..3） */
    private static int pendingIdlePenalty;
    /** 本实例拿到的面板攻防（null = 没有，回退到本地属性） */
    int[] panel;
    /** 本实例的局外面板（入场动画结束时切到 {@link #panel}） */
    private int[] panelBase;
    /** 是否已经把「额外攻击」叠上去（入场动画结束置 true） */
    boolean panelBoosted;
    /** ★ 2026-12（本次）：面板基础攻击上一次的值（用于检测「投掷 / 骇客增伤」引起的变化）。 */
    private int lastPanelAtk = -1;
    /** ★ 2026-12（本次）：基础攻击数值变化 → 放大缩小弹跳动画起点（nanoTime；0 = 无）。 */
    private long panelAtkPopStartNs;
    /** 弹跳动画总时长（秒）：0.16s 冲到峰值 + 0.40s 平滑回弹落定。 */
    private static final float PANEL_POP_TOTAL_SEC = 0.56f;
    /** 弹跳峰值倍率（+34%）。 */
    private static final float PANEL_POP_PEAK = 0.34f;
    /** 冲到峰值所用时长（秒）。 */
    private static final float PANEL_POP_RISE_SEC = 0.16f;
    /** 入场动画结束后延迟多久再叠额外攻击（毫秒时间戳，0 = 无待办） */
    long boostAtMillis;
    /** 服务端逐张下发的攻方牌值（原串） */
    private String srvAtkRolls = "";
    /** 服务端算出的「本轮结算后守方血量」 */
    int srvDefHpAfter = -1;
    /** 服务端本轮下发的轮次（ArenaVitalsPayload.round），用于丢弃上一轮的迟到包 */
    private int srvVitalsRound = -1;

    // ---- B2a：服务端骰点与判定 ----
    /** 服务端给出的攻方骰点（-1 = 还没到） */
    int srvAtkDice = -1;
    /** 服务端 roll 好的战斗牌牌值合计 */
    int srvCardBonus;
    /** 服务端给出的守方骰点 */
    int srvDefDice = -1;
    /** A3 · v34：攻方确认截止（客户端游戏 tick，0 = 无窗口） */
    long srvConfirmDeadline;
    /** 本次确认窗口总时长（tick，供右上角青色圆环计算剩余比例；遇 3s 加速时保持原总长） */
    float srvConfirmTotalTicks = com.besson.dice_game.combat.ArenaBattle.AUTO_CONFIRM_TICKS;
    /** A3 · v34：守方抉择截止（客户端游戏 tick，0 = 无窗口） */
    long srvChoiceDeadline;
    /** 本次抉择窗口总时长（tick，按挂机惩罚折减后基准记录） */
    float srvChoiceTotalTicks = com.besson.dice_game.combat.ArenaBattle.CHOICE_WINDOW_TICKS;
    /** A3 · v34：挂机惩罚层数（0..3） */
    int srvIdlePenalty;
    boolean srvDodged;
    boolean srvDodgeFailed;
    boolean srvJudgeReady;
    /** 本轮是否已经发过「攻击动画播完」回执（每轮只发一次） */
    boolean hitAcked;
    boolean confirmSent;
    boolean choiceSent;
    /** ★ 2026-11-23：本轮是否已请求「开始攻击动画」（每轮一次）。 */
    boolean animStartSent;
    /** CA 演出原版音效时间轴已播索引与当前 TNT 引信音效句柄（S11 启动、S13 衔接骷髅受伤时精准切断）。 */
    private int caAudioCueIndex;
    private net.minecraft.client.resources.sounds.SoundInstance activeCaFuseSound;
    /** 等待服务端回包的起点 */
    long waitStart;

    /** 当前活跃的星斗场实例（被暂停界面盖住时也算） */
    static ArenaScreen active() {
        return instance;
    }

    /** 供 Iris 全程世界光影舞台在 Camera#setup 头部零延迟读取当前星斗场全阶段状态的只读快照。 */
    public record ArenaWorldSnapshot(
            int sessionKey,
            LivingEntity anchor,
            @javax.annotation.Nullable LivingEntity attacker,
            @javax.annotation.Nullable LivingEntity defender,
            boolean caCinema,
            @javax.annotation.Nullable String customAnimId,
            float customElapsedSec,
            boolean customIdlePose,
            @javax.annotation.Nullable String mobAnimId,
            float mobElapsedSec,
            long mobAnimStartMs,
            float atkYOffsetBlocks,
            boolean defHurtFlash,
            float shakePx,
            float atkXNorm,
            float atkAnchorXNorm,
            float defXNorm,
            float focusK,
            boolean defFlying,
            boolean defHidden,
            float defFlyDxNorm,
            float defFlyDyNorm,
            float defFlyRoll,
            float vanillaAtkSwing, AttackSnapshot originalAttack,
            @javax.annotation.Nullable ArenaChasePresentation.Frame chaseFrame, boolean counterActor,
            @javax.annotation.Nullable ArenaActorSnapshot animationActor,
            byte atkChipAnimMode, byte defChipAnimMode,
            boolean throwActive, float throwElapsedSec, boolean dodged) {
    }

    /** 若当前正处于星斗场界面内（从 INTRO 到 FADE 全程），返回本帧只读世界舞台快照；否则返回 {@code null}。 */
    @javax.annotation.Nullable
    public static ArenaWorldSnapshot snapshotActiveArena() {
        ArenaScreen s = instance;
        if (s == null) {
            return null;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.screen != s) {
            return null;
        }
        BattleState st = s.S;
        LivingEntity anchor = st.atkEntity != null ? st.atkEntity : mc.player;
        if (anchor == null) {
            return null;
        }
        int w = Math.max(1, s.width);
        int h = Math.max(1, s.height);
        if (s.geo.width <= 0 || s.geo.height <= 0) {
            s.geo.width = w;
            s.geo.height = h;
        }

        boolean inCombatAnim = ArenaView.KONGFU_LINE
                && (!st.dodged || st.koiCounterBakkai
                        || (!com.besson.dice_game.combat.KongfuTrigger.BAKKAI.id().equals(st.attackAnimId)
                                && !com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.isCaAnim(st.attackAnimId)))
                && st.kongfuStartMs != 0L
                && (st.phase == Phase.ATTACK || st.phase == Phase.WAIT_CHAIN || st.phase == Phase.CHASE
                        || st.phase == Phase.SETTLE || st.phase == Phase.DEATH || st.phase == Phase.FADE)
                && s.animationActor() instanceof net.minecraft.client.player.AbstractClientPlayer
                && com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.isAvailable();

        boolean caCinema = inCombatAnim
                && com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.isCaAnim(st.attackAnimId)
                && com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.isCaReady();

        String customAnimId = null;
        float customElapsed = 0f;
        boolean customIdlePose = false;
        if (caCinema) {
            customAnimId = st.attackAnimId;
            customElapsed = Math.max(0f, (System.currentTimeMillis() - st.kongfuStartMs) / 1000f);
        } else if (inCombatAnim && st.hasPlayerCustomAttackAnim()
                && !com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.isCaAnim(st.attackAnimId)) {
            float e = Math.max(0f, (System.currentTimeMillis() - st.kongfuStartMs) / 1000f);
            float total = com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge
                    .resolveTotalDurationSec(st.attackAnimId);
            customAnimId = st.attackAnimId;
            customElapsed = Math.min(e, total);
        } else if (ArenaView.KONGFU_LINE
                && st.phase.compareTo(Phase.ATTACK) < 0
                && st.atkChipAnimMode == BattleState.CHIP_ANIM_NONE
                && s.animationActor() instanceof net.minecraft.client.player.AbstractClientPlayer atkPl
                && com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.isAvailable()) {
            // 进星斗场备战期间（或闪避后未播攻击时）：攻方手持武器直接定格在对应武器动画第 0 帧起手架势
            com.besson.dice_game.combat.KongfuTrigger.AttackAnimSpec wSpec =
                    com.besson.dice_game.combat.KongfuTrigger.resolveWeaponAnim(atkPl.getMainHandItem());
            if (wSpec != null && com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.hasAnimation(wSpec.id())) {
                customAnimId = wSpec.id();
                customElapsed = 0f;
                customIdlePose = true;
            }
        }
        float mobElapsed = -1f;

        String mobAnimId = null;
        long mobAnimStartMs = 0L;
        if (!caCinema && com.besson.dice_game.client.arena.ArenaMobAttackAnimator.isMobAttackWindow(st)) {
            mobAnimId = st.attackAnimId;
            mobElapsed = com.besson.dice_game.client.arena.ArenaMobAttackAnimator.activeElapsedSec(st);
            mobAnimStartMs = st.kongfuStartMs;
        }

        boolean defHurtFlash;
        if (caCinema) {
            defHurtFlash = ArenaBattleRenderer.isCaDefenderHurtFlashing(st, customElapsed);
        } else {
            defHurtFlash = isStandardDefenderHurtFlashing(st);
        }

        float[] atkBase = s.geo.entityBase("atk");
        float[] atkAnchor = s.geo.entityBase("atk", false);
        float[] defBase = s.geo.entityBase("def");
        float[] fly = s.geo.defFly();
        boolean defFlying = st.phase == Phase.DEATH;
        boolean defHidden = st.defeated && st.phase != Phase.DEATH;

        float vanillaSwing = -1f;
        float sat = st.attackElapsedSec();
        if (!caCinema && customAnimId == null && mobAnimId == null
                && (st.phase == Phase.ATTACK || st.phase == Phase.WAIT_CHAIN || st.phase == Phase.DEATH)
                && sat >= 0f && sat < 0.35f) {
            vanillaSwing = Math.max(0f, Math.min(1f, sat / 0.35f));
        }
        float throwElapsed = st.attackElapsedSec();
        boolean throwActive = com.besson.dice_game.client.arena.ArenaThrownWeaponRenderer.isActive(
                st.originalAttack, s.isThrowPhase(), throwElapsed,
                caCinema || (customAnimId != null && !customIdlePose), st.koiCounterBakkai);

        return new ArenaWorldSnapshot(
                System.identityHashCode(s),
                anchor,
                caCinema ? s.animationActor() : st.atkEntity,
                caCinema ? s.animationVictim() : st.defEntity,
                caCinema,
                customAnimId,
                customElapsed,
                customIdlePose,
                mobAnimId,
                mobElapsed,
                mobAnimStartMs,
                s.geo.mobAtkLiftBlocks(),
                defHurtFlash || s.pursuitHurtFlash(st.roundDefenderId),
                s.shakeStrength(),
                atkBase[0] / (float) w,
                atkAnchor[0] / (float) w,
                defBase[0] / (float) w,
                s.geo.focusK(),
                defFlying,
                defHidden,
                fly[0] / (float) w,
                fly[1] / (float) h,
                fly[2],
                vanillaSwing, st.originalAttack, s.chaseFrame(), st.koiCounterBakkai, s.animationActorSnapshot,
                st.atkChipAnimMode, st.defChipAnimMode, throwActive, throwElapsed, st.dodged);
    }

    private static boolean isStandardDefenderHurtFlashing(BattleState st) {
        long now = System.nanoTime();
        if (st.hitFxStart != 0L) {
            float e = (now - st.hitFxStart) / 1_000_000_000f;
            if (e >= 0f && e < 0.40f) {
                return true;
            }
        }
        if ((!st.dodged || st.koiCounterBakkai) && st.phase == Phase.ATTACK && st.subHitFlashStartNs != 0L) {
            float se = (now - st.subHitFlashStartNs) / 1_000_000_000f;
            if (se >= 0f && se < 0.11f) {
                return true;
            }
        }
        return false;
    }

    /**
     * 「回到星斗场」待办标记。
     *
     * <p>原版暂停界面的「返回游戏」是直接 {@code setScreen(null)}，不走 {@code onClose()}，
     * 而且那一刻还在 {@code setScreen} 内部（新界面尚未落定），当场再 setScreen 会被外层覆盖掉。
     * 所以只记一个标记，交给客户端 tick 在下一帧把星斗场界面放回去。</p>
     */
    private static boolean reopenPending;

    static void markReopen() {
        reopenPending = true;
    }

    static boolean reopenPending() {
        return reopenPending;
    }

    static void clearReopen() {
        reopenPending = false;
    }

    /** 协议 v2：校验会话号与序号，避免旧包/乱序包污染界面 */
    private static boolean accept(int sid, int seq) {
        if (sid != activeSid) {
            DiceGameMod.LOGGER.warn("[星斗场] 丢弃非本会话的包 sid={}（当前 {}）", sid, activeSid);
            return false;
        }
        if (seq <= lastSeq) {
            return false;
        }
        lastSeq = seq;
        return true;
    }

    private boolean current(int sid, int round, long action) {
        return sid == activeSid && round == S.round && action == S.actionId;
    }
    private boolean acceptChannel(String channel, int seq) {
        if (seq <= channelSeq.getOrDefault(channel, -1)) return false;
        channelSeq.put(channel, seq);
        lastSeq = Math.max(lastSeq, seq); // diagnostic only; never gates independent channels
        return true;
    }
    private boolean applyHp(UUID id, int hp, int max, int seq) {
        if (id == null || seq <= healthSeq.getOrDefault(id, -1)) return false;
        boolean atk = id.equals(S.roundAttackerId), def = id.equals(S.roundDefenderId);
        if (!atk && !def) return false;
        healthSeq.put(id, seq);
        if (atk) { if (hp >= 0) S.atkHp = hp; if (max >= 0) S.atkMax = max; }
        else { if (hp >= 0) S.defHp = hp; if (max >= 0) S.defMax = max; }
        return true;
    }
    public static void openFromServer(ArenaOpenPayload p) {
        if (active() != null) return;
        pendingOpponentUuid = p.role() == 0 ? p.originalDefenderId() : p.originalAttackerId();
        openFromServer(p.sid(), p.targetId(), p.pointsMax(), p.role(), p.atkHp(), p.atkMax(),
                p.defHp(), p.defMax(), p.panelAtk(), p.panelAtkDef(), p.panelDefAtk(), p.panelDefDef(),
                p.baseAtk(), p.baseAtkDef(), p.baseDefAtk(), p.baseDefDef(), p.confirmDeadlineTick(),
                p.idlePenaltyStacks(), p.opponentName(), p.opponentEntityTypeId(), p.crossDimension());
        ArenaScreen s = active();
        if (s != null) {
            s.S.round = p.round(); s.S.actionId = p.actionId(); s.S.rawBaseAttack = p.rawBaseAttack();
            s.S.roundAttackerId = p.originalAttackerId(); s.S.roundDefenderId = p.originalDefenderId();
            s.S.atkChipAnimMode = p.atkChipAnimMode(); s.S.defChipAnimMode = p.defChipAnimMode();
        }
    }
    public static void applyPanel(ArenaPanelPayload p) {
        ArenaScreen s = active();
        if (s == null || p.sid() != activeSid || p.round() < s.S.round || p.actionId() < s.S.actionId
                || !s.acceptChannel("panel", p.seq())) return;
        boolean advancingRound = p.round() > s.S.round;
        if (advancingRound && !s.counterDone && s.S.phase != Phase.FADE) {
            // H3：PvP 慢端尚未自行 startCounter() 即收到新轮面板，显式完成旧轮收口并推进到新轮
            s.resetForNextRound(false, true);
        } else if (p.actionId() != s.S.actionId) {
            s.chase.close(); s.roundComplete = false; s.exitReady = false; s.exitReadyEndTick = 0L; s.completionIntentSent = false;
            s.segmentEndTick = s.finalEndTick = 0; s.pursuitDeadTarget = null;
            s.S.originalAttack = null; s.S.formulaResult = null; s.S.defenseBreakdown = null;
            s.animationActorSnapshot = null; s.view.setAnimationActor(null);
            s.pursuitHitNs = 0; s.pursuitDamage = -1;
            s.pendingCaFlow = null; s.clearDeferredVitals();
        }
        s.S.round = p.round(); s.S.actionId = p.actionId(); s.S.rawBaseAttack = p.rawBaseAttack();
        s.panel = new int[]{p.atk(), p.atkDef(), p.defAtk(), p.defDef()};
        s.panelBase = null; s.panelBoosted = true;
        s.S.atkAtk = p.atk(); s.S.atkDef = p.atkDef(); s.S.defAtk = p.defAtk(); s.S.defDef = p.defDef();
        s.S.atkChipAnimMode = p.atkChipAnimMode(); s.S.defChipAnimMode = p.defChipAnimMode();
    }
    public static void sessionJudge(ArenaJudgePayload p) {
        ArenaScreen s = active();
        if (s == null || !s.current(p.sid(), p.round(), p.actionId()) || !s.acceptChannel("judge", p.seq())) return;
        s.S.roundAttackerId = p.originalAttackerId(); s.S.roundDefenderId = p.originalDefenderId();
        s.S.originalAttack = p.originalAttack(); s.S.formulaResult = p.formula(); s.S.defenseBreakdown = p.defense();
        s.S.rawBaseAttack = p.originalAttack().actorId().equals(p.actorId()) ? p.formula().rawBaseAttack() : s.S.rawBaseAttack;
        s.animationActorId = p.actorId(); s.animationTargetId = p.targetId(); s.activeSegment = p.segment();
        s.animationActorSnapshot = p.animationActor(); s.view.setAnimationActor(p.animationActor());
        applyJudgeValues(p.sid(), p.seq(), p.defDice(), p.dodged(), p.dodgeFailed(), p.damage(), p.defRolls(),
                p.counterAvailable(), p.defHpAfter(), p.attackAnimDuration(), p.attackAnimId(), p.koiAttackMode(), p.attackRanged());
        s.S.koiCounterBakkai = p.actorId().equals(p.originalDefenderId());
    }
    public static void sessionKoiState(ArenaKoiStatePayload p) {
        ArenaScreen s = active();
        if (s == null || !s.current(p.sid(), p.round(), p.actionId()) || !s.acceptChannel("koi", p.seq())) return;
        applyKoiValues(p.sid(), p.seq(), p.bakkaiMode(), p.caQueued(), p.caAnimId(), p.caFlowSeconds(), p.bakkaiUsed());
    }
    public static void sessionPursuit(ArenaChasePayload p) {
        ArenaScreen s = active();
        if (s == null || !s.current(p.sid(), p.round(), p.actionId())
                || !p.holderId().equals(s.S.roundAttackerId) || !p.targetId().equals(s.S.roundDefenderId)) return;
        boolean result = s.chase.accept(p);
        if (p.kind() == ArenaChasePayload.Kind.RESULT
                && s.applyHp(p.targetId(), p.result().targetPanelHp(), p.result().targetPanelMax(), p.seq())) {
            s.pursuitDamage = p.result().actualDamage(); s.pursuitHitNs = System.nanoTime();
            if (p.result().dead()) {
                s.pursuitDeadTarget = p.targetId(); s.S.lethal = true; s.S.lethalDecided = true;
                s.S.koiCounterBakkai = false;
                s.beginDeathPresentation(p.targetId(), Math.max(0, s.chase.now() - p.result().serverTick()));
            }
            if (result && p.result().actualDamage() > 0) ArenaSound.play(p.result().actualDamage() >= BattleRules.HIT_HEAVY_THRESHOLD
                    ? ArenaSound.Sfx.HIT_HEAVY : ArenaSound.Sfx.HIT_LIGHT);
        }
    }
    public static void sessionRoundFlow(ArenaRoundFlowPayload p) {
        ArenaScreen s = active();
        if (s == null || !s.current(p.sid(), p.round(), p.actionId()) || !s.acceptChannel("flow", p.seq())) return;
        s.chase.anchor(p.serverTick());
        s.segmentEndTick = Math.max(s.segmentEndTick, p.segmentEndTick());
        s.finalEndTick = Math.max(s.finalEndTick, p.finalPresentationEndTick());
        switch (p.phase()) {
            case MAIN, COUNTER, CA -> {
                boolean inCombatFlow = s.S.phase == Phase.ATTACK || s.S.phase == Phase.WAIT_CHAIN || s.S.phase == Phase.CHASE;
                if (p.phase() == ArenaRoundFlowPayload.Phase.CA) {
                    boolean alreadyCa = com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge
                            .isCaAnim(s.S.attackAnimId);
                    if (!inCombatFlow) {
                        if (!alreadyCa) {
                            s.pendingCaFlow = p;
                        }
                        s.activeSegment = p.segment();
                        break;
                    }
                    if (p.startTick() > s.chase.now() && !alreadyCa) {
                        // H1：未来排期的 CA 先暂存，等到达 startTick 再切，绝不提前腰斩爆回
                        s.pendingCaFlow = p;
                        break;
                    }
                    s.pendingCaFlow = null;
                    s.applyCaFlow(p);
                    break;
                }
                if (!inCombatFlow) {
                    // H3：PvP 慢端尚在 DICE_D/SECOND/RESOLVE 等前置阶段，仅记录 segment，待本端进入 ATTACK 再起播
                    s.activeSegment = p.segment();
                    break;
                }
                // H6：本端已发 animStartSent 且正在播同一 segment 时不无条件重置 kongfuStartMs，消除 RTT 倒带
                boolean sameSegmentPlaying = s.animStartSent && s.activeSegment == p.segment() && s.S.kongfuStartMs != 0L;
                s.activeSegment = p.segment();
                if (!sameSegmentPlaying) {
                    long elapsedTicks = Math.max(0L, (long) Math.floor(s.chase.now() - p.startTick()));
                    long boundedTicks = s.S.kongfuStartMs == 0L ? Math.min(elapsedTicks, 2L) : Math.min(elapsedTicks, 6L);
                    s.S.kongfuStartMs = System.currentTimeMillis() - boundedTicks * 50L;
                }
                s.animStartSent = true;
                if (s.S.phase == Phase.WAIT_CHAIN || s.S.phase == Phase.CHASE) s.go(Phase.ATTACK);
            }
            case WAIT_PURSUIT, PURSUIT -> { }
            case ROUND_COMPLETE -> s.roundComplete = true;
            case EXIT_READY -> { s.roundComplete = true; s.exitReady = true; s.exitReadyEndTick = p.segmentEndTick(); }
        }
    }
    private void applyCaFlow(ArenaRoundFlowPayload p) {
        boolean alreadyPlayingCa = animStartSent && activeSegment == p.segment()
                && com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.isCaAnim(S.attackAnimId)
                && S.kongfuStartMs != 0L;
        activeSegment = p.segment();
        S.attackAnimId = com.besson.dice_game.combat.KongfuTrigger.CA.id();
        S.attackAnimDuration = 10.9f;
        S.koiCaChained = true;
        if (!alreadyPlayingCa) {
            S.lethalDecided = false;
            S.srvAppliedDamage = -1;
            S.kongfuSubHitIndex = 0;
            caAudioCueIndex = 0;
            stopCaFuseSound();
            S.subHitShakeStartNs = 0L;
            S.subHitFlashStartNs = 0L;
            S.subHitShakeDir = 1;
            long elapsedTicks = Math.max(0L, (long) Math.floor(chase.now() - p.startTick()));
            S.kongfuStartMs = System.currentTimeMillis() - elapsedTicks * 50L;
        }
        animStartSent = true;
        if (S.phase == Phase.WAIT_CHAIN || S.phase == Phase.CHASE) go(Phase.ATTACK);
    }
    private void tickPendingCaFlow() {
        if (pendingCaFlow == null) return;
        if (S.lethal || S.phase == Phase.DEATH || S.phase == Phase.FADE) {
            pendingCaFlow = null;
            return;
        }
        if ((S.phase == Phase.ATTACK || S.phase == Phase.WAIT_CHAIN || S.phase == Phase.CHASE)
                && chase.now() >= pendingCaFlow.startTick()) {
            ArenaRoundFlowPayload p = pendingCaFlow;
            pendingCaFlow = null;
            applyCaFlow(p);
        }
    }
    private void clearDeferredVitals() {
        pendingDeferredVitals = false;
        pendingDeferredHitFx = false;
        pendingDeferredDamage = 0;
        pendingDeferredDeathTarget = null;
    }
    private float resolveClientHitSeconds() {
        com.besson.dice_game.combat.MobAttackStyle mob =
                com.besson.dice_game.combat.MobAttackStyle.byId(S.attackAnimId);
        if (mob != null) return mob.hitTick() / 20f;
        com.besson.dice_game.combat.KongfuTrigger.AttackAnimSpec spec =
                com.besson.dice_game.combat.KongfuTrigger.byId(S.attackAnimId);
        if (spec != null) return spec.hitSeconds();
        return 0.30f;
    }
    void tickDeferredVitals() {
        if (!pendingDeferredVitals || S.phase != Phase.ATTACK) return;
        float hitSec = resolveClientHitSeconds();
        float elapsed = (S.hasCustomAttackAnim() && S.kongfuStartMs != 0L)
                ? Math.max(0f, (System.currentTimeMillis() - S.kongfuStartMs) / 1000f)
                : Math.max(0f, S.attackElapsedSec());
        if (elapsed < hitSec) return;
        boolean doHitFx = pendingDeferredHitFx;
        int dmg = pendingDeferredDamage;
        UUID deathTarget = pendingDeferredDeathTarget;
        clearDeferredVitals();
        if (S.hitFxStart == 0L && doHitFx) {
            S.hitFxStart = System.nanoTime();
            S.atkLunged = true;
            ArenaSound.play(dmg >= BattleRules.HIT_HEAVY_THRESHOLD
                    ? ArenaSound.Sfx.HIT_HEAVY : ArenaSound.Sfx.HIT_LIGHT);
        }
        if (deathTarget != null) {
            beginDeathPresentation(deathTarget, 0);
        }
    }
    boolean isThrowPhase() {
        return S.phase == Phase.ATTACK || S.phase == Phase.WAIT_CHAIN
                || S.phase == Phase.SETTLE || S.phase == Phase.DEATH;
    }
    public static void sessionThrowAck(ArenaThrowAckPayload p) {
        ArenaScreen s = active();
        if (s == null || !s.current(p.sid(), p.round(), p.actionId()) || p.requestSeq() < s.throwAckSeq
                || !s.acceptChannel("throw", p.seq())) return;
        s.throwAckSeq = p.requestSeq(); s.S.throwStage = p.actualStage(); s.S.koiBakkaiMode = p.koiBakkaiMode();
    }
    void requestThrowStage(int stage) {
        ClientNet.send(new ArenaThrowStatePayload(activeSid, S.round, S.actionId, ++throwRequestSeq, stage));
    }
    boolean mainPresentationFinished() {
        if (pendingDeferredVitals || pendingCaFlow != null) return false;
        if (segmentEndTick <= 0 || chase.now() < segmentEndTick) return false;
        float minPlay = Math.min(S.attackAnimDuration > 0f ? S.attackAnimDuration : T_ATTACK,
                Math.max(resolveClientHitSeconds() + 0.25f, 0.55f));
        float atkElapsed = S.attackElapsedSec();
        return atkElapsed < 0f || atkElapsed >= minPlay;
    }
    void enterChainWait() {
        // H2：保留 S.atkLunged、S.kongfuStartMs、S.attackAnimId 与反击槽位姿态直至真正换边或 FADE
        stopCaFuseSound();
        chainWaitStartNs = System.nanoTime();
        go(Phase.WAIT_CHAIN);
    }
    private boolean settleDisplayWindowReady() {
        long nowNs = System.nanoTime();
        if (S.hitFxStart != 0L && (!S.dodged || S.koiCounterBakkai) && S.srvAppliedDamage > 0) {
            boolean heavy = shownDamage() >= BattleRules.HIT_HEAVY_THRESHOLD;
            float need = heavy ? 1.10f : 0.90f;
            float age = (nowNs - S.hitFxStart) / 1_000_000_000f;
            if (age >= 0f && age < need) return false;
        }
        if (pursuitHitNs != 0L && pursuitDamage > 0) {
            float age = (nowNs - pursuitHitNs) / 1_000_000_000f;
            if (age >= 0f && age < 0.90f) return false;
        }
        if (chainWaitStartNs != 0L) {
            float waitAge = (nowNs - chainWaitStartNs) / 1_000_000_000f;
            if (waitAge >= 0f && waitAge < 0.35f) return false;
        }
        return true;
    }
    void tickChainWait() {
        if (chaseFrame() != null && S.phase != Phase.CHASE) go(Phase.CHASE);
        if (!roundComplete || chase.busy() || chase.now() < finalEndTick) return;
        if (pursuitDeadTarget != null) { S.lethal = true; S.koiCounterBakkai = false; }
        if (S.lethal) { go(Phase.DEATH); return; }
        if (!settleDisplayWindowReady()) return;
        if (!counterDone && canCounter()) { startCounter(); return; }
        if (!completionIntentSent) {
            completionIntentSent = true;
            ClientNet.send(new ArenaCancelPayload(activeSid, S.round, S.actionId, true));
        }
        if (exitReady) go(Phase.FADE);
    }
    private void beginDeathPresentation(UUID victim, double ageTicks) {
        if (S.phase == Phase.DEATH || S.phase == Phase.FADE) return;
        S.koiCounterBakkai = victim.equals(S.roundAttackerId);
        go(Phase.DEATH);
        S.phaseStart -= (long) (Math.min(54, ageTicks) * 50_000_000D);
    }
    LivingEntity animationActor() { return S.koiCounterBakkai ? S.defEntity : S.atkEntity; }
    LivingEntity animationVictim() { return S.koiCounterBakkai ? S.atkEntity : S.defEntity; }
    boolean pursuitHurtFlash(UUID id) {
        return pursuitHitNs != 0 && id != null && id.equals(S.roundDefenderId)
                && (System.nanoTime() - pursuitHitNs) < 400_000_000L && pursuitDamage > 0;
    }
    void drawPursuitResult(net.minecraft.client.gui.GuiGraphics g) {
        if (pursuitHitNs == 0 || pursuitDamage < 0) return;
        float age = (System.nanoTime() - pursuitHitNs) / 1_000_000_000f;
        if (age > 1.1f) return;
        float alpha = age > 0.75f ? Math.max(0f, 1f - (age - 0.75f) / 0.35f) : 1f;
        int aVal = (int) (255 * alpha);
        if (aVal <= 2) return;
        float[] point = geo.entityBase("def", false);
        float drawH = Math.max(12f, geo.height * 0.042f);
        BitmapFont.DMG.drawOutlined(g, "-" + pursuitDamage, point[0],
                point[1] - geo.entityHeight("def") * 0.6f - age * 30f - drawH * 0.5f,
                drawH, (aVal << 24) | 0xFF8F55, (aVal << 24) | 0x000000, true);
    }
    @javax.annotation.Nullable ArenaChasePresentation.Frame chaseFrame() {
        if (S.phase != Phase.WAIT_CHAIN && S.phase != Phase.CHASE && S.phase != Phase.DEATH) return null;
        ArenaChasePresentation.Frame frame = chase.sample();
        return frame == null ? null : geo.placeChase(frame);
    }

    /** "attack_mid:2|attack_big:5" → 2+5（与服务端共用同一份解析，见 BattleMath） */
    private static int sumRolls(String rolls) {
        return com.besson.dice_game.combat.BattleMath.sumRolls(rolls);
    }

    /**
     * 服务端刷新面板攻防（每轮开始前重算，见 {@code ArenaPanelPayload}）。
     *
     * <p>反击轮换边、战斗中途叠标记改生命都会改这组数，开场包里那份会过期。</p>
     */
    public static void applyPanel(int sid, int seq, int atk, int atkDef, int defAtk, int defDef) {
        ArenaScreen s = active();
        if (s == null || !accept(sid, seq)) {
            return;
        }
        s.panel = new int[]{atk, atkDef, defAtk, defDef};
        // 中途刷新的是「含加成」的权威值：局外面板作废，避免下一帧又退回旧基数
        s.panelBase = null;
        s.panelBoosted = true;
        s.S.atkAtk = atk;
        s.S.atkDef = atkDef;
        s.S.defAtk = defAtk;
        s.S.defDef = defDef;
    }

    /** 服务端同步双方出牌点数：自己看格子与数字，对手只看占比 */
    public static void applyEnergy(int sid, int seq, int atkUsed, int atkMax, int defUsed, int defMax) {
        ArenaScreen s = active();
        if (s == null || !accept(sid, seq)) {
            return;
        }
        s.S.atkUsedPts = atkUsed;
        s.S.atkMaxPts = atkMax;
        s.S.defUsedPts = defUsed;
        s.S.defMaxPts = defMax;
        if (s.S.playerIsAttacker) {
            s.S.pointsMax = Math.max(1, atkMax);
            s.S.usedPoints = Math.max(0, atkUsed);
        } else {
            s.S.pointsMax = Math.max(1, defMax);
            s.S.usedPoints = Math.max(0, defUsed);
        }
    }

    /** 释放当前实例及所有星斗场渲染/音频资源（幂等、空安全）。 */
    private static void releaseClientResources(@javax.annotation.Nullable ArenaScreen target) {
        if (target != null) {
            target.switchingToPause = false;
            target.chase.close();
            target.stopCaFuseSound();
            com.besson.dice_game.client.arena.ArenaMobAttackAnimator.resetSession(
                    target.S != null ? target.S.atkEntity : null);
        }
        com.besson.dice_game.client.arena.ArenaMobProjectileRenderer.clearCache();
        com.besson.dice_game.client.arena.ArenaCaPostFx.close();
        com.besson.dice_game.client.compat.iris.ArenaIrisBridge.resetSession();
        com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.resetSession();
        ArenaSound.stopBgm();
    }

    /** 丢掉实例指针并释放挂起的客户端资源（会话结束 / 暂停页直退时调用） */
    static void clearInstance() {
        ArenaScreen prev = instance;
        instance = null;
        releaseClientResources(prev);
    }

    /**
     * 客户端登出 / 断线时的星斗场全链路无条件清理。
     *
     * <p>即便当时处于 {@link ArenaPauseScreen}（含 {@code switchingToPause == true} 窗口），
     * 亦强制复位暂停切换标记、停止引信音与 BGM、清空实例与待重开标记，并释放 CA 后处理、
     * Iris/GeckoLib 会话与投射物缓存，同时清空协议静态残留以防切服污染。</p>
     */
    public static void onClientLogout() {
        reopenPending = false;
        ArenaScreen prev = instance;
        instance = null;
        if (prev != null) {
            prev.cancelSent = true;
        }
        releaseClientResources(prev);
        activeSid = -1;
        lastSeq = -1;
        pendingHp = null;
        pendingPanel = null;
        pendingPanelBase = null;
        pendingConfirmDeadline = 0L;
        pendingIdlePenalty = 0;
    }

    /**
     * 服务端请求打开星斗场（由 {@code ArenaOpenPayload} 在客户端主线程调用）。
     *
     * <p>只负责「打开 + 记录目标」，阶段机与数值保持原样；
     * 已有别的界面打开时忽略，避免打断玩家。</p>
     */
    public static void openFromServer(int sid, int targetId, int pointsMax, int role,
                                      int atkHp, int atkMax, int defHp, int defMax,
                                      int panelAtk, int panelAtkDef,
                                      int panelDefAtk, int panelDefDef,
                                      int baseAtk, int baseAtkDef,
                                      int baseDefAtk, int baseDefDef,
                                      long confirmDeadlineTick, int idlePenaltyStacks,
                                      String opponentName, String opponentEntityTypeId,
                                      boolean crossDimension) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return;
        }
        if (active() != null) {
            // 已经在星斗场（或它的暂停界面）里：重复打开请求直接忽略
            DiceGameMod.LOGGER.warn("[星斗场] 已在星斗场界面，忽略重复打开请求 target={}",
                    targetId);
            return;
        }
        if (mc.screen != null) {
            // 关键修复：守方可能正开着背包/聊天。以前这里直接 return，
            // 导致守方拉不起界面、也永远不会抉择，攻方只能伪造判定、服务端收不到结果。
            DiceGameMod.LOGGER.info("[星斗场] 关闭当前界面 {} 以打开星斗场",
                    mc.screen.getClass().getSimpleName());
            mc.setScreen(null);
        }
        activeSid = sid;
        lastSeq = -1;
        pendingHp = new int[]{atkHp, atkMax, defHp, defMax};
        pendingPanel = new int[]{panelAtk, panelAtkDef, panelDefAtk, panelDefDef};
        pendingPanelBase = new int[]{baseAtk, baseAtkDef, baseDefAtk, baseDefDef};
        // A3 · v34：确认截止时间戳 + 挂机惩罚层数（开局就有确认窗口）
        pendingConfirmDeadline = confirmDeadlineTick;
        pendingIdlePenalty = idlePenaltyStacks;
        pendingTargetId = targetId;
        pendingPointsMax = pointsMax;
        pendingRole = role;
        // v35：跨维度对手信息（名字 / 实体类型 / 是否跨维度）
        pendingOpponentName = opponentName == null ? "" : opponentName;
        pendingOpponentTypeId = opponentEntityTypeId == null ? "" : opponentEntityTypeId;
        pendingCrossDimension = crossDimension;
        DiceGameMod.LOGGER.info(
                "[星斗场] 客户端收到打开请求 target={} 点数槽={} 角色={} 对手={} ({}) 跨维度={}",
                targetId, pointsMax, role == 0 ? "攻方" : "守方",
                pendingOpponentName, pendingOpponentTypeId, crossDimension);
        mc.setScreen(new ArenaScreen());
        // 阶段三：把网络骇客科幻显示屏绑到本场会话号（延迟阶段 sid=0 → 进星斗场后无缝接续，
        // 决斗结束时 ArenaClosePayload(sid) 能精确关掉它）。
        com.besson.dice_game.client.arena.NetHackerFrameHud.bindArena(sid);
    }

    /** 服务端下发攻方骰点（ArenaRollPayload，A3 · v34 起带抉择截止与挂机惩罚） */
    public static void sessionRoll(int sid, int seq, int atkDice, String rolls,
                                   long choiceDeadlineTick, int idlePenaltyStacks) {
        ArenaScreen s = active();
        if (s == null || !accept(sid, seq)) {
            return;
        }
        s.srvAtkDice = atkDice;
        s.srvAtkRolls = rolls == null ? "" : rolls;
        s.srvCardBonus = sumRolls(s.srvAtkRolls);
        s.srvIdlePenalty = idlePenaltyStacks;
        s.updateChoiceWindow(choiceDeadlineTick, idlePenaltyStacks);
    }

    /**
     * 服务端刷新决斗计时（ArenaTimingPayload，A3 · v34）。
     *
     * <p>加速机制把某一方的截止夹到 3 秒后会推一次；客户端倒计时只认这里的绝对时间戳。</p>
     */
    public static void sessionTiming(int sid, int seq, long confirmDeadlineTick,
                                     long choiceDeadlineTick, int idlePenaltyStacks) {
        ArenaScreen s = active();
        if (s == null || !accept(sid, seq)) {
            return;
        }
        s.srvIdlePenalty = idlePenaltyStacks;
        s.updateConfirmWindow(confirmDeadlineTick);
        s.updateChoiceWindow(choiceDeadlineTick, idlePenaltyStacks);
    }

    /** 更新确认窗口截止与基准总时长：新开/顺延窗口重置总长，3s 加速压缩同一窗口时保留原总长。 */
    void updateConfirmWindow(long newDeadline) {
        if (newDeadline <= 0L) {
            srvConfirmDeadline = 0L;
            return;
        }
        boolean isNewOrExtended = srvConfirmDeadline <= 0L || newDeadline > srvConfirmDeadline;
        srvConfirmDeadline = newDeadline;
        if (isNewOrExtended) {
            long remain = Math.max(0L, newDeadline - ClientClock.now());
            srvConfirmTotalTicks = Math.max(
                    com.besson.dice_game.combat.ArenaBattle.AUTO_CONFIRM_TICKS,
                    (float) remain);
        }
    }

    /** 更新抉择窗口截止与基准总时长（挂机惩罚折减后满环仍从 100% 起跑，3s 加速时按占比缩短）。 */
    void updateChoiceWindow(long newDeadline, int idleStacks) {
        if (newDeadline <= 0L) {
            srvChoiceDeadline = 0L;
            return;
        }
        boolean isNewOrExtended = srvChoiceDeadline <= 0L || newDeadline > srvChoiceDeadline;
        srvChoiceDeadline = newDeadline;
        if (isNewOrExtended) {
            int clamped = Math.max(0, Math.min(
                    com.besson.dice_game.combat.ArenaBattle.IDLE_PENALTY_MAX_STACKS, idleStacks));
            float expected = Math.max(20f,
                    (float) (com.besson.dice_game.combat.ArenaBattle.CHOICE_WINDOW_TICKS
                            * (1.0D - com.besson.dice_game.combat.ArenaBattle.IDLE_PENALTY_PER_STACK * clamped)));
            long remain = Math.max(0L, newDeadline - ClientClock.now());
            srvChoiceTotalTicks = Math.max(expected, (float) remain);
        }
    }

    /** 服务端下发双方牌面浮动区间（ArenaCardsPayload） */
    public static void sessionCards(int sid, int seq, int atkMin, int atkMax,
                                    int defMin, int defMax) {
        ArenaScreen s = active();
        if (s != null && accept(sid, seq)) {
            // 直接覆盖：服务端权威，客户端不再自己累加对手的牌
            s.S.playedMin = atkMin;
            s.S.playedMax = atkMax;
            s.S.defPlayedMin = defMin;
            s.S.defPlayedMax = defMax;
        }
    }

    /**
     * 服务端下发<b>伤害落地之后</b>的真实血量与真实伤害（{@code ArenaVitalsPayload}，协议 v37）。
     *
     * <h3>为什么它比判定包更权威</h3>
     * <p>{@code ArenaJudgePayload.defHpAfter} 是「当前血量 − 公式伤害」的<b>预测</b>，
     * 它不知道保护附魔 / 抗性提升 / 无敌帧 / 图腾会让实际掉血变少甚至变多。
     * 用户 2026-11-17 裁定：伤害数字显示<b>实际值</b>（造成伤害前后的血量差，黄心不计入），
     * 且致死判定也以实际值为准 —— 两者都来自这个包。</p>
     *
     * <h3>三件事</h3>
     * <ol>
     *   <li>覆盖血量与上限：{@code -1} 表示服务端也拿不到，保留旧值；</li>
     *   <li>记下实际伤害 {@code srvAppliedDamage}，渲染伤害数字时优先用它；</li>
     *   <li><b>用实际血量判致死</b>并置 {@code lethalDecided}，ATTACK 阶段等这个标记。</li>
     * </ol>
     */
    public static void sessionVitals(ArenaVitalsPayload p) {
        ArenaScreen s = active();
        if (s == null || !s.current(p.sid(), p.round(), p.actionId())
                || !s.acceptChannel("vitals:" + p.segment(), p.seq())) return;
        s.applyHp(p.sourceId(), p.atkHp(), p.atkMaxHp(), p.seq());
        if (!s.applyHp(p.targetId(), p.defHp(), p.defMaxHp(), p.seq())) return;
        s.S.srvAppliedDamage = Math.max(0, p.appliedDamage());
        s.S.caKill = p.caKill();
        s.S.lethal = p.defHp() == 0;
        s.S.lethalDecided = p.defHp() >= 0;
        boolean triggerHitFx = (!s.S.dodged || s.S.koiCounterBakkai) && p.appliedDamage() > 0;
        boolean inAttackOrLater = s.S.phase == Phase.ATTACK || s.S.phase == Phase.WAIT_CHAIN
                || s.S.phase == Phase.CHASE || s.S.phase == Phase.SETTLE
                || s.S.phase == Phase.DEATH || s.S.phase == Phase.FADE;
        if (!inAttackOrLater) {
            // H3：本端尚未进入 ATTACK 时只暂存致死与受击反馈，等进入 ATTACK 播到命中点再切 DEATH
            s.pendingDeferredVitals = true;
            s.pendingDeferredHitFx = triggerHitFx;
            s.pendingDeferredDamage = p.appliedDamage();
            s.pendingDeferredDeathTarget = s.S.lethal ? p.targetId() : null;
            return;
        }
        if (s.S.lethal) s.beginDeathPresentation(p.targetId(), 0);
        // M1：仅在非闪避（或反击爆回）且实际造成伤害 > 0 时触发 hitFxStart、atkLunged 与打击音效
        if (s.S.hitFxStart == 0L && triggerHitFx) {
            s.S.hitFxStart = System.nanoTime();
            s.S.atkLunged = true;
            ArenaSound.play(p.appliedDamage() >= BattleRules.HIT_HEAVY_THRESHOLD
                    ? ArenaSound.Sfx.HIT_HEAVY : ArenaSound.Sfx.HIT_LIGHT);
        }
    }
    /** 服务端下发守方骰点与判定（ArenaJudgePayload，v45 含 attackAnimId，v47 含 koiAttackMode） */
    private static void applyJudgeValues(int sid, int seq, int defDice, boolean dodged,
                                    boolean dodgeFailed, int damage, String defRolls,
                                    boolean counterAvailable, int defHpAfter,
                                    float attackAnimDuration, String attackAnimId,
                                    int koiAttackMode, boolean attackRanged) {
        ArenaScreen s = active();
        if (s != null) {
            s.srvDefDice = defDice;
            s.srvDodged = dodged;
            s.srvDodgeFailed = dodgeFailed;
            s.srvJudgeReady = true;
            // ★ 字幕对齐：顶部字幕「XX 选择了防御/闪避！」只在 CHOSEN 阶段播，而 S.dodged /
            //   S.dodgeFailed 原本要等 DICE_D 骰点播完才从服务端结果抄过来（见 ArenaPhaseController
            //   的 DICE_D 分支）→ 字幕窗口内恒为 false，守方选「闪避」也永远播「选择了防御！」。
            //   判定包到达即写回，让 CHOSEN 字幕与守方实际抉择一致；DICE_D 之后仍会再赋一次同值，
            //   且所有读 S.dodged / S.dodgeFailed 的演出分支都锁在 ATTACK / SECOND 之后，不受影响。
            s.S.dodged = dodged;
            s.S.dodgeFailed = dodgeFailed;
            s.S.finalDamage = damage;           // 服务端算出的最终伤害
            s.S.defCardBonus = sumRolls(defRolls);   // 逐张下发，客户端求和
            s.S.counterAvailable = counterAvailable; // 服务端判定的反击资源
            s.srvDefHpAfter = defHpAfter;            // 结算后血量（服务端权威）
            s.S.attackAnimId = attackAnimId == null ? "" : attackAnimId;
            s.S.attackAnimDuration = attackAnimDuration > 0f
                    ? attackAnimDuration : ArenaScreen.T_ATTACK;
            s.S.koiAttackMode = koiAttackMode;
            s.S.attackRanged = attackRanged;         // v48：服务端判定的远/近战形态
            s.S.kongfuSubHitIndex = 0;
            s.S.mobAudioCueMask = 0;
            s.caAudioCueIndex = 0;
            s.stopCaFuseSound();
            s.S.subHitShakeStartNs = 0L;
            s.S.subHitFlashStartNs = 0L;
            s.S.subHitShakeDir = 1;
            s.hitAcked = false;                      // 新一轮判定到达，允许再发一次动画回执
            s.S.caKill = false;                       // 2026-12-05：新一轮判定 → 上一轮的「CA 击杀」标记作废
        }
    }

    /**
     * 服务端同步锦鲤「爆回准备状态 / CA 衔接」（{@code ArenaKoiStatePayload}）。
     *
     * <p>{@code caQueued = true} 时：客户端在爆回最后一击定格结束后无缝切换到 CA 动画，
     * 并重新发一次「动画起播」包让服务端对齐 CA 命中点。</p>
     */
    private static void applyKoiValues(int sid, int seq, int bakkaiMode, boolean caQueued,
                                       String caAnimId, float caFlowSeconds, boolean bakkaiUsed) {
        ArenaScreen s = active();
        if (s == null) {
            return;
        }
        s.S.koiBakkaiMode = Math.max(0, Math.min(2, bakkaiMode));
        s.S.koiCaQueued = caQueued;
        s.S.koiCaAnimId = caAnimId == null ? "" : caAnimId;
        s.S.koiCaFlowSeconds = caFlowSeconds;
        // ★ 2026-12：服务端权威的「本人本场是否已用过爆回」——整场有效，换边不重置
        s.S.koiBakkaiUsed = bakkaiUsed;
        if (!caQueued) {
            s.S.koiCaChained = false;
        }
        DiceGameMod.LOGGER.info("[星斗场] 锦鲤状态同步：爆回={} CA 排队={} 本场已用={}",
                s.S.koiBakkaiMode, caQueued, bakkaiUsed);
    }

    /**
     * 攻方攻击动画播完 → 请服务端结算本轮伤害。
     *
     * <p>只发一次；服务端另有 6 秒超时兜底，所以丢包也不会让伤害丢账。</p>
     */
    void requestHitSettle() {
        if (hitAcked) {
            return;
        }
        if (activeSid <= 0 || lastSeq < 0) {
            return;
        }
        hitAcked = true;
        com.besson.dice_game.net.ClientNet.send(
                new com.besson.dice_game.net.ArenaHitPayload(activeSid, S.round, S.actionId, activeSegment));
    }

    /** 服务端主动结束会话（超时 / 目标消失 / 玩家死亡 / 换维度） */
    public static void closeFromServer(int sid, String reason) {
        if (activeSid != -1 && sid != activeSid) {
            return;   // 旧会话的关闭包，别误关新界面
        }
        Minecraft mc = Minecraft.getInstance();
        ArenaScreen current = active();
        // M3：若本端已进入 FADE 且最后 0.34s 渐黑尚未播完，允许平滑播完再关闭
        if (current != null && mc.level != null && mc.screen == current
                && current.S.phase == Phase.FADE && current.pt() < T_FADE) {
            current.pendingServerClose = true;
            current.exitReady = true;
            DiceGameMod.LOGGER.info("[星斗场] 服务端会话已收尾，等待 FADE 渐黑播完关闭：{}", reason);
            return;
        }
        DiceGameMod.LOGGER.warn("[星斗场] 服务端要求关闭界面：{}", reason);
        // ★ 2026-12：关闭界面时无条件停 BGM（界面实例可能已经不在 mc.screen 上，
        //   那样 removed() 不会被调用，BGM 就会一直泄漏到死亡重生之后）。
        ArenaSound.stopBgm();
        clearReopen();
        clearInstance();
        // 阶段三：关场同时清掉网络骇客显示屏（避免决斗结束后 HUD 残留）
        com.besson.dice_game.client.arena.NetHackerFrameHud.stop(sid);
        if (mc.screen instanceof ArenaScreen || mc.screen instanceof ArenaPauseScreen) {
            mc.setScreen(null);
        }
        // 不往聊天栏发提示：星斗场有自己的演出，聊天栏消息会打断击飞/结算的表现
    }

    /** FADE 渐黑播完后的统一收尾（兼容 M3 延迟关闭与 M6 暂停界面下后台收尾）。 */
    void finishFromFade() {
        Minecraft mc = Minecraft.getInstance();
        if (pendingServerClose) {
            cancelSent = true;
            com.besson.dice_game.client.arena.NetHackerFrameHud.stop(activeSid);
        } else {
            scheduleFinishBattle();
        }
        ArenaSound.stopBgm();
        clearReopen();
        ArenaFadeIn.begin();
        if (mc.screen == this) {
            mc.setScreen(null);
        } else {
            if (!cancelSent) {
                cancelSent = true;
                ClientNet.send(new ArenaCancelPayload(activeSid, S.round, S.actionId, true));
            }
            stopCaFuseSound();
            com.besson.dice_game.client.arena.ArenaMobAttackAnimator.resetSession(S.atkEntity);
            com.besson.dice_game.client.arena.ArenaMobProjectileRenderer.clearCache();
            com.besson.dice_game.client.arena.ArenaCaPostFx.close();
            com.besson.dice_game.client.compat.iris.ArenaIrisBridge.resetSession();
            com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.resetSession();
            clearInstance();
            com.besson.dice_game.client.arena.NetHackerFrameHud.stop(activeSid);
            if (mc.screen instanceof ArenaPauseScreen) {
                mc.setScreen(null);
            }
        }
    }

    private int targetId() {
        return S.mobEntity == null ? -1 : S.mobEntity.getId();
    }

    /** 等包超时（只影响演出；伤害由服务端算） */
    boolean waitExpired() {
        // 30 秒：服务端 9 秒就会替攻方代掷、25 秒会强制结束，
        // 正常情况轮不到这里；它只负责「服务端整个没了」的最后兜底。
        return waitStart != 0L && System.nanoTime() - waitStart > 30_000_000_000L;
    }

    /** 上报守方抉择，服务端才会掷 B */
    void sendChoice() {
        sendChoice(0);
    }

    void sendChoice(int koiMode) {
        if (choiceSent) {
            return;
        }
        choiceSent = true;
        waitStart = System.nanoTime();
        com.besson.dice_game.net.ClientNet.send(
                new com.besson.dice_game.net.ArenaChoicePayload(activeSid, S.choiceDefense, koiMode));
    }
    public ArenaScreen() {
        super(Component.literal(com.besson.dice_game.data.Lang.t("text.dice_game.arenascreen.1")));
        instance = this;
    }


    // ==================================================================
    // 生命周期
    // ==================================================================

    /** init 会在窗口尺寸变化时被重复调用，这里保证初始化只执行一次 */
    private boolean bootstrapped;
    /** 服务端驱动模式 */
    /** 本场是否已把出牌发给服务端 */
    /** 已发送给服务端的出牌数量 */
    /** 本轮服务端数值是否已套用 */
    /** 是否按住「搞定!」按钮 */
    boolean btnHeld;
    /** 准备按钮长按起点（ns，0 = 未按住） */
    long btnHoldStartNs;
    /** 本次按住准备按钮是否已触发过一次 1.0s 长按状态切换（防松手重复确认） */
    boolean btnHoldTriggered;
    /** 继续按住到 2.0s：锦鲤爆回升级为金色强化（消耗 2 方块值） */
    boolean btnHoldGoldTriggered;
    /** 锦鲤守方「长按闪避按钮」触发反攻（爆回）的长按起点（ns，0 = 未按住） */
    long koiAttackHoldStartNs;
    /** 锦鲤守方「长按闪避按钮」是否已触发 1.0s 反攻 */
    boolean koiAttackHoldTriggered;
    /** 本场是否已经进入过反击轮（客户端侧防重复） */
    boolean counterDone;

    /**
     * 本地玩家是否为锦鲤且龙鳞层数 ≥ 3 且本轮是攻方且<b>本场尚未用过爆回</b>（满足爆回条件）。
     *
     * <p>★ 2026-12 操作方式调整：满足条件时<b>长按准备按钮</b>开启爆回（原「爆回小按钮」已删除），
     * 开启后无法取消，并替换掉投掷功能。</p>
     */
    boolean isKoiThreePlusAttacker() {
        return S.playerIsAttacker
                && !S.koiBakkaiUsed
                && com.besson.dice_game.client.chip.ChipClientState.roleId
                        == com.besson.dice_game.data.RoleSeals.ROLE_KOI
                && com.besson.dice_game.client.chip.LayerClientState.seal(
                        com.besson.dice_game.data.RoleSeals.KEY_KOI) >= 3;
    }
    /** 本轮是否正在播爆回动画（攻方主动爆回 / 守方反击爆回）。 */
    boolean isBakkaiAnim() {
        return com.besson.dice_game.combat.KongfuTrigger.BAKKAI.id().equals(S.attackAnimId);
    }

    /**
     * 爆回动画期间是否该显示「衔接 CA」的无文案按钮（方块值 ≥ 18 且尚未排队）。
     *
     * <p>★ 2026-12：<b>只有守方反击爆回</b>期间才允许「爆回 → 点按钮衔接 CA」；
     * 攻方走的是「准备阶段连续长按预约 CA → 判定直接播 CA」，攻方普通爆回期间按钮一律不显示
     * （服务端 {@code ArenaBattle#requestKoiCa} 同样会拒收）。</p>
     *
     * <p>★ 2026-12 防浪费：爆回已经击杀守方时不再显示（服务端同样会拒收并退还方块值）。</p>
     */
    boolean canRequestKoiCa() {
        return isBakkaiAnim() && S.koiCounterBakkai
                && !S.koiCaQueued && !S.koiCaChained
                && S.phase == Phase.ATTACK && !S.lethal
                && com.besson.dice_game.client.chip.LayerClientState.canAffordBlock(
                        com.besson.dice_game.combat.ArenaBattle.KOI_CA_BLOCK_COST);
    }

    /** 上报锦鲤按钮意图（服务端权威校验）。 */
    void sendKoiAction(int action) {
        if (activeSid <= 0) {
            return;
        }
        com.besson.dice_game.net.ClientNet.send(
                new com.besson.dice_game.net.ArenaKoiActionPayload(activeSid, action));
    }

    /**
     * 爆回 → CA 无缝衔接：把攻击动画切成 CA 并重新起播（服务端据此对齐 CA 命中点）。
     *
     * <p>只在「爆回最后一击定格结束后」调用（见 {@code ArenaPhaseController}）。</p>
     */
    /**
     * 本地玩家是否为锦鲤且龙鳞层数 ≥ 3 且本轮是守方且<b>本场尚未用过爆回</b>。
     *
     * <p>★ 2026-12：为真时闪避按钮画<b>金色描边</b>，并允许<b>长按闪避按钮 1.0s</b> 触发守方反攻（爆回）；
     * 原来的下半圆「进攻」已删除。</p>
     */
    boolean isKoiThreePlusDefender() {
        return !S.playerIsAttacker
                && !S.koiBakkaiUsed
                && com.besson.dice_game.client.chip.ChipClientState.roleId
                        == com.besson.dice_game.data.RoleSeals.ROLE_KOI
                && com.besson.dice_game.client.chip.LayerClientState.seal(
                        com.besson.dice_game.data.RoleSeals.KEY_KOI) >= 3;
    }

    /** 本地玩家是否手持武器且作为攻方（允许长按准备按钮进入投掷/蓄力投掷）。 */
    boolean canAttackerThrow() {
        Minecraft mc = Minecraft.getInstance();
        return S.playerIsAttacker && mc.player != null
                && com.besson.dice_game.combat.WeaponCategory.isArenaEngageWeapon(
                        mc.player.getMainHandItem());
    }

    /** 播放长按 1.0s 达成瞬间的原版「叮」音效。 */
    static void playLongPressDing() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getSoundManager() != null) {
            mc.getSoundManager().play(
                    net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                            net.minecraft.sounds.SoundEvents.EXPERIENCE_ORB_PICKUP, 1.35f, 0.9f));
        }
    }

    @Override
    protected void init() {
        if (bootstrapped) {
            return;
        }
        bootstrapped = true;
        Minecraft mc = Minecraft.getInstance();
        // v35：接手服务端下发的对手信息（跨维度时本维度取不到实体，靠名字 + 类型 ID 走占位表现）
        S.opponentName = pendingOpponentName;
        S.opponentTypeId = pendingOpponentTypeId;
        S.crossDimension = pendingCrossDimension;
        S.mobEntity = findDefender();
        S.opponentPreview = (S.mobEntity == null) ? createCrossDimensionPreview() : null;
        // 角色由服务端指定：0 = 攻方（发起者），1 = 守方（PvP 被拉入的一方）
        S.playerIsAttacker = pendingRole == 0;
        // 点数槽上限由服务端下发：客户端读不到服务端玩家 NBT 里的星级
        S.pointsMax = pendingPointsMax;
        // 面板攻防：服务端下发过就用它（含筹码加成）；未收到时回退本地属性
        // 复制一份：反击轮换边要就地交换，不能改到静态的 pendingPanel
        panel = (pendingPanel == null) ? null : pendingPanel.clone();
        panelBase = (pendingPanelBase == null) ? null : pendingPanelBase.clone();
        // A3 · v34：接手服务端下发的确认截止与挂机惩罚层数
        srvIdlePenalty = pendingIdlePenalty;
        updateConfirmWindow(pendingConfirmDeadline);
        panelBoosted = false;
        hud.resetRings();
        UUID priorAttacker = S.roundAttackerId; S.roundAttackerId = S.roundDefenderId; S.roundDefenderId = priorAttacker;
        byte priorAtkChipMode = S.atkChipAnimMode; S.atkChipAnimMode = S.defChipAnimMode; S.defChipAnimMode = priorAtkChipMode;
        assignRoles();
        readStats();
        applyServerStats();
        // B1：冻结由服务端会话（ArenaBattle）负责，客户端不再自行 start/release
        hand.build(Minecraft.getInstance().player, S.playerIsAttacker);
        freezeHealth();
        ArenaSound.bindReal();
        ArenaSound.startBgm();
        ArenaSound.play(ArenaSound.Sfx.INTRO);
        DiceGameMod.LOGGER.info(
                "[星斗场] 界面初始化 build={} 对手={} (#{}) 预览实体={} 攻方生命={} 守方防御={}", BUILD,
                opponentName(), S.mobEntity == null ? -1 : S.mobEntity.getId(),
                S.opponentPreview == null ? "无" : S.opponentPreview.getType().toString(),
                S.atkHp, S.defDef);
    }

    /** 根据玩家攻/守分配双方实体（跨维度时对手位用临时预览实体，没有预览就留空给剪影占位）。 */
    private void assignRoles() {
        Minecraft mc = Minecraft.getInstance();
        LivingEntity opponent = S.mobEntity != null ? S.mobEntity : S.opponentPreview;
        if (S.playerIsAttacker) {
            S.atkEntity = mc.player;
            S.defEntity = opponent;
        } else {
            S.atkEntity = opponent;
            S.defEntity = mc.player;
        }
    }

    /**
     * 查找本维度的对手实体。
     *
     * <p><b>v35 关键规则</b>：只要服务端明确指定了对手（{@code pendingTargetId >= 0}）或标记了跨维度，
     * 本维度取不到就<b>直接返回 {@code null}</b>，<b>绝不回退到「附近最近的敌对生物」</b> ——
     * 旧实现会随手把身边的野怪当成对手显示，跨维度 PvP/PvE 时整场对手都是错的。</p>
     */
    private LivingEntity findDefender() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            return null;
        }
        // 步骤 A：优先使用服务端指定的对手
        int wanted = pendingTargetId;
        pendingTargetId = -1;
        if (wanted >= 0) {
            net.minecraft.world.entity.Entity picked = mc.level.getEntity(wanted);
            if (picked instanceof LivingEntity living && living.isAlive()) {
                DiceGameMod.LOGGER.info("[星斗场] 对手按服务端指定：{} (#{})",
                        living.getName().getString(), wanted);
                return living;
            }
            // 跨维度 / 尚未同步到本客户端：不回退，改用跨维度占位（名字 + 类型 ID）
            DiceGameMod.LOGGER.warn(
                    "[星斗场] 服务端指定的对手 #{} 不在本维度（跨维度={} 名称={} 类型={}），改用跨维度占位表现",
                    wanted, pendingCrossDimension, pendingOpponentName, pendingOpponentTypeId);
            return null;
        }
        if (pendingCrossDimension) {
            DiceGameMod.LOGGER.warn("[星斗场] 跨维度对手（名称={} 类型={}）未下发实体 ID，改用占位表现",
                    pendingOpponentName, pendingOpponentTypeId);
            return null;
        }

        // 正式界面只展示服务端指定的对手；缺少信息时由跨维度占位路径处理。
        return null;
    }

    /**
     * 跨维度临时预览实体：用服务端下发的实体类型 ID 在客户端新建一个<b>只用于渲染</b>的 {@link LivingEntity}。
     *
     * <p>绝不加入世界、绝不参与结算（不 tick、不发包）。玩家对手与一切创建失败/异常情况返回 {@code null}，
     * 由 {@code ArenaView} 的跨维度剪影占位接管，保证任何情况下都不 NPE、不崩溃。</p>
     */
    @javax.annotation.Nullable
    private LivingEntity createCrossDimensionPreview() {
        String typeId = pendingOpponentTypeId;
        if (typeId == null || typeId.isBlank() || "minecraft:player".equals(typeId)) {
            // 玩家对手无法在客户端合法构造（皮肤/档案来自 PlayerInfo），交给剪影占位
            return null;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            return null;
        }
        try {
            net.minecraft.resources.ResourceLocation rl =
                    net.minecraft.resources.ResourceLocation.tryParse(typeId);
            if (rl == null) {
                return null;
            }
            net.minecraft.world.entity.EntityType<?> type =
                    net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getOptional(rl).orElse(null);
            if (type == null || type == net.minecraft.world.entity.EntityType.PLAYER) {
                return null;
            }
            net.minecraft.world.entity.Entity created = type.create(mc.level);
            if (!(created instanceof LivingEntity living)) {
                return null;
            }
            if (pendingOpponentUuid != null) {
                living.setUUID(pendingOpponentUuid);
            }
            // 位置/朝向初始化：贴着本地玩家（仅用于渲染器的局部空间计算），朝向星斗场镜头
            living.setPos(mc.player.getX(), mc.player.getY(), mc.player.getZ());
            living.setYRot(0f);
            living.yRotO = 0f;
            living.setYHeadRot(0f);
            living.yHeadRotO = 0f;
            living.yBodyRot = 0f;
            living.yBodyRotO = 0f;
            living.xRotO = 0f;
            living.setDeltaMovement(0.0, 0.0, 0.0);
            living.hurtTime = 0;
            living.hurtDuration = 0;
            if (living instanceof net.minecraft.world.entity.Mob mob) {
                mob.setNoAi(true);
            }
            living.fallDistance = 0f;
            DiceGameMod.LOGGER.info("[星斗场] 跨维度对手预览实体已创建：{} ({})",
                    living.getName().getString(), rl);
            return living;
        } catch (Throwable t) {
            DiceGameMod.LOGGER.warn("[星斗场] 跨维度对手预览实体创建失败（{}），回退剪影占位", typeId, t);
            return null;
        }
    }

    /** 对手显示名：优先用服务端下发的名字（跨维度时本维度拿不到实体，旧实现会退化成「对方」或错的怪名）。 */
    String opponentName() {
        if (S.opponentName != null && !S.opponentName.isBlank()) {
            return S.opponentName;
        }
        if (S.mobEntity != null) {
            return S.mobEntity.getDisplayName().getString();
        }
        if (S.opponentPreview != null) {
            return S.opponentPreview.getDisplayName().getString();
        }
        return "对方";
    }

    /** 对手是否为玩家（跨维度时本维度没有实体，只能靠服务端下发的类型 ID 判断）。 */
    boolean opponentIsPlayer() {
        return S.mobEntity instanceof net.minecraft.world.entity.player.Player
                || "minecraft:player".equals(S.opponentTypeId)
                || S.opponentPreview instanceof net.minecraft.world.entity.player.Player;
    }

    /** MC 数值 → 星斗场数值：ceil(/2)，保底 1 */
    void readStats() {
        rules.readStats();
        // 协议 v24：面板攻防以服务端为准。本地属性读到的是「基础 + 武器」，
        // 遗物的进场攻击是 transient 修正器，属性同步比界面打开晚一 tick，读不到。
        // v30：入场动画期间先显示「局外面板」（不含筹码/技能），动画结束再切到含加成的那组，
        // 两段数值的差值就是额外攻击 —— 切换时 ArenaView 的数值弹跳动画会自动触发。
        int[] use = (!panelBoosted && panelBase != null && panelBase.length == 4) ? panelBase : panel;
        if (use != null && use.length == 4) {
            S.atkAtk = use[0];
            S.atkDef = use[1];
            S.defAtk = use[2];
            S.defDef = use[3];
        }
    }

    /**
     * 用服务端下发的血量覆盖本地同步值（避免残血浮点导致「演判死、服务端判活」）。
     *
     * <p>P1-1：<b>只覆盖攻/防四项不覆盖血量</b>是不行的 ——
     * {@code BattleRules.readStats()} 只读 {@code getHealth()}、不含黄心，
     * 所以每次 {@code readStats()} 之后都必须把它盖回来。</p>
     *
     * <p>v37：但一旦收到过 {@code ArenaVitalsPayload}（{@code srvAppliedDamage >= 0}），
     * 血量就<b>以落地后的实际值为准</b>，不能再退回进场的 {@code pendingHp}
     * —— 否则反击轮换边、或入场 boost 晚于第一次伤害时会「血量倒流」。</p>
     */
    void applyServerStats() {
        if (pendingHp == null) {
            return;
        }
        if (S.srvAppliedDamage >= 0) {
            // 已经进入「实际值」阶段：血量由 ArenaVitalsPayload 维护，这里只补上限
            if (S.atkMax < 1) {
                S.atkMax = pendingHp[1];
            }
            if (S.defMax < 1) {
                S.defMax = pendingHp[3];
            }
            return;
        }
        S.atkHp = pendingHp[0];
        S.atkMax = pendingHp[1];
        S.defHp = pendingHp[2];
        S.defMax = pendingHp[3];
        DiceGameMod.LOGGER.info("[星斗场] 血量以服务端为准 攻={}/{} 守={}/{}",
                S.atkHp, S.atkMax, S.defHp, S.defMax);
    }


    /** 部分生物的固定下限（攻击 / 防御） */


    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /** ESC 不再退出战斗：改成打开游戏设置（暂停）界面 */
    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    /** 打开原版暂停/设置界面；关闭后回到星斗场，战斗继续 */
    void openPauseMenu() {
        switchingToPause = true;
        Minecraft.getInstance().setScreen(new ArenaPauseScreen(this));
    }

    @Override
    public void removed() {
        if (switchingToPause) {
            // 只是切到暂停界面：会话继续、BGM 继续，等玩家关掉设置再回来
            switchingToPause = false;
            super.removed();
            return;
        }
        ArenaScreen prev = instance;
        instance = null;
        switchingToPause = false;
        if (prev != null && prev != this) {
            prev.chase.close();
        }
        chase.close();
        stopCaFuseSound();
        com.besson.dice_game.client.arena.ArenaMobAttackAnimator.resetSession(S.atkEntity);
        com.besson.dice_game.client.arena.ArenaMobProjectileRenderer.clearCache();
        com.besson.dice_game.client.arena.ArenaCaPostFx.close();
        com.besson.dice_game.client.compat.iris.ArenaIrisBridge.resetSession();
        com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.resetSession();
        // 解冻/恢复由服务端会话负责，这里只上报「本场结束 / 玩家退出」
        if (!cancelSent) {
            cancelSent = true;
            boolean finished = S.phase == Phase.FADE;
            com.besson.dice_game.net.ClientNet.send(
                    new com.besson.dice_game.net.ArenaCancelPayload(activeSid, S.round, S.actionId, finished));
        }
        ArenaSound.stopBgm();
        super.removed();
    }

    @Override
    public void onClose() {
        stopCaFuseSound();
        com.besson.dice_game.client.arena.ArenaMobAttackAnimator.resetSession(S.atkEntity);
        com.besson.dice_game.client.arena.ArenaMobProjectileRenderer.clearCache();
        com.besson.dice_game.client.arena.ArenaCaPostFx.close();
        com.besson.dice_game.client.compat.iris.ArenaIrisBridge.resetSession();
        com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.resetSession();
        ArenaSound.stopBgm();
        super.onClose();
    }

    /**
     * CHOSEN 阶段最多等多久。
     *
     * <p>PvP 里攻方先进入 CHOSEN，等的是「守方做出抉择」——守方有自己的 7.7 秒选牌窗口。
     * 以前统一按 1.5 秒算，攻方会把整场直接 cancel 掉：
     * 守方刚点完防御/闪避就被弹出星斗场，既没有战斗演出，也走不到反击轮。</p>
     *
     * <p>守方等的是自己这次抉择的回执，正常 1 tick 就到，3 秒已经非常宽松。</p>
     */
    float judgeWaitLimit() {
        return S.playerIsAttacker ? 20.0f : 3.0f;
    }

    /** 切换阶段 + 对应音效 */
    void go(Phase p) {
        if (p == Phase.FADE && !exitReady) {
            if (!completionIntentSent) {
                completionIntentSent = true;
                ClientNet.send(new ArenaCancelPayload(activeSid, S.round, S.actionId, true));
            }
            return;
        }
        if (p == Phase.PLAY && S.dealStart == 0L) {
            S.dealStart = System.nanoTime();
        }
        if (p == Phase.PLAY || p == Phase.CHOOSE) {
            S.pickStart = System.nanoTime();
        }
        switch (p) {
            case READY -> {
                hand.lockCards();   // 牌值由服务端 roll，这里只锁定
                ArenaSound.play(ArenaSound.Sfx.READY);
            }
            case DICE_A -> {
                S.sixPlayed = false;
                ArenaSound.play(ArenaSound.Sfx.DICE_ROLL);
            }
            case DICE_D -> {
                S.sixPlayed = false;
                S.defDice = srvDefDice;   // B2a：骰面由服务端给出
                ArenaSound.play(ArenaSound.Sfx.DICE_ROLL);
            }
            case SECOND -> ArenaSound.play(ArenaSound.Sfx.DICE_ROLL);
            case ATTACK -> {
                S.attackStartNs = System.nanoTime();
                if (pendingDeferredVitals) {
                    S.kongfuStartMs = System.currentTimeMillis();
                }
                beginCustomAttackAnim();
                // 攻方挥臂（怪物原版攻击动画由 ArenaMobAttackAnimator 按节奏控制，不在此处第 0 帧提前挥臂）
                if (S.atkEntity != null && !S.hasMobAttackAnim()) {
                    S.atkEntity.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                }
                // 自定义多骨招式 / 怪物定时攻击：主命中音效改在 sessionVitals 真伤害到达时播；原版 0.3s 攻击维持即刻发声。
                if (S.dodged && !S.koiCounterBakkai) {
                    ArenaSound.play(ArenaSound.Sfx.DODGE);
                } else if (!S.hasCustomAttackAnim()) {
                    if (damage() >= com.besson.dice_game.battle.BattleRules.HIT_HEAVY_THRESHOLD) {
                        ArenaSound.play(ArenaSound.Sfx.HIT_HEAVY);
                    } else {
                        ArenaSound.play(ArenaSound.Sfx.HIT_LIGHT);
                    }
                } else {
                    // 自定义招式 / 怪物攻击：进入 ATTACK 第 0 帧即刻启动动画并通知服务端对齐命中 tick，消除 1 tick 切模闪烁（幂等）
                    beginCustomAttackAnim();
                }
            }
            case DEATH -> {
                S.defeated = true;
                if (!com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.isCaAnim(S.attackAnimId)
                        || (S.dodged && !S.koiCounterBakkai) || !com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.isCaReady()) {
                    ArenaSound.play(ArenaSound.Sfx.KNOCKBACK);
                }
            }
            default -> {
            }
        }
        setPhase(p);
    }

    private void setPhase(Phase p) {
        S.phase = p;
        S.phaseStart = System.nanoTime();
        S.landPlayed = false;
        S.resultPlayed = false;
    }

    float pt() {
        return (System.nanoTime() - S.phaseStart) / 1_000_000_000f;
    }
    @Override
    public void tick() {
        super.tick();
        ArenaSound.tickBgmGuard();
        tickPendingCaFlow();
        com.besson.dice_game.client.arena.ArenaMobAttackAnimator.tickClient(S);
        phaseController.tick();
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        return input.keyPressed(keyCode, scanCode, modifiers);
    }

    /** 直接透传 Screen 默认实现（供输入委托回退调用） */
    boolean superKeyPressed(int keyCode, int scanCode, int modifiers) {
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        return input.mouseClicked(mx, my, button);
    }

    boolean superMouseClicked(double mx, double my, int button) {
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        return input.mouseDragged(mx, my, button, dx, dy);
    }

    boolean superMouseDragged(double mx, double my, int button, double dx, double dy) {
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        return input.mouseReleased(mx, my, button);
    }

    boolean superMouseReleased(double mx, double my, int button) {
        return super.mouseReleased(mx, my, button);
    }

    /** 守方抉择按钮：{defX, defY, dodgeX, dodgeY, size} */
    float[] choiceButtons() {
        return hud.choiceButtons(width, height);
    }

    /** 手牌第 idx 张的中心位置（扇形布局，按卡面有效区） */
    float[] cardCenter(int idx, int n) {
        return handView.cardCenter(idx, n);
    }



    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        renderer.render(g, mx, my, partial);
    }

    /**
     * 网络骇客科幻框：在框<b>之上</b>重绘星斗场双圆环（左下攻防环 + 右上倒计时环）。
     *
     * <p>由 {@link com.besson.dice_game.client.arena.NetHackerFrameHud} 稳态段
     * （{@code ScreenEvent.Render.Post}，位于 Screen 自身渲染之后）回调 —— 只有画在框之上，
     * 才不会被右上 {@code ring_tr} 的实心图案盖住。</p>
     *
     * <p>圆环位置/尺寸走 {@code ArenaHud} 的骇客分支（已搬进框的左下 / 右上圆环内）；
     * {@code ArenaBattleRenderer} 在 {@code NetHackerFrameHud.isActive()} 时跳过原位绘制，
     * 所以同一帧只会画这一份，非骇客对局根本不走这里。</p>
     */
    public void renderHackerRings(GuiGraphics g, float partial) {
        hud.renderEnergyRing(g, width, height);
        renderer.drawCountdownRing(g, width, height, partial);
    }

    // ------------------------------------------------------------------ 布局

    float[] entityBase(String who, boolean applyFocus) {
        return geo.entityBase(who, applyFocus);
    }

    float[] rect(String id) {
        return geo.rect(id);
    }

    private float currentSeparation() {
        return geo.currentSeparation();
    }

    private float entityHeight(String who) {
        return geo.entityHeight(who);
    }

    /** 守方击飞参数：{dx, dy, rot} */
    private float[] defFly() {
        return geo.defFly();
    }

    float focusK() {
        return geo.focusK();
    }

    // ---- 拆分局访问器：提供 Screen 的 protected / private 成员给委托类 ----

    Font font() {
        return this.font;
    }

    Minecraft minecraft() {
        return this.minecraft;
    }


    // ------------------------------------------------------------------ 数值

    /** 记录双方当前血量（进场时冻结） */
    private void freezeHealth() {
        S.frozenAtk = S.atkEntity == null ? -1f : S.atkEntity.getHealth();
        S.frozenDef = S.defEntity == null ? -1f : S.defEntity.getHealth();
        // 伤害结算全部在服务端（ArenaBattle.settle），客户端不再上报/兜底
        DiceGameMod.LOGGER.info("[星斗场] 血量冻结 攻={} 守={}", S.frozenAtk, S.frozenDef);
    }

    /** 解除血量冻结（退出星斗场后调用，之后伤害才会生效） */
    private void unfreezeHealth() {
        S.frozenAtk = -1f;
        S.frozenDef = -1f;
    }

    /** 生物守方的自动抉择 */
    boolean mobChoosesDefense() {
        return rules.mobChoosesDefense();
    }

    /** 是否可以反击：玩家攻方未击飞、非创造、生物还活着 */
    boolean canCounter() {
        Minecraft mc = Minecraft.getInstance();
        // 创造模式屏蔽反击只针对 PvE（创造玩家不会被怪反击）。
        // PvP 里守方是不是创造不该影响反击轮，否则一方开创造整场就进行不下去。
        boolean creative = mc.player != null && mc.player.isCreative();
        boolean oppIsPlayer = opponentIsPlayer();
        return rules.canCounter(creative && !oppIsPlayer);
    }

    /** 反击：换边并重播入场动画 */
    void startCounter() {
        resetForNextRound(true, false);
    }

    /** 换边/新轮状态统一收口（支持本端主动 startCounter 与 H3 服务端新轮推送自动推进）。 */
    private void resetForNextRound(boolean notifyServer, boolean preserveConfirmWindow) {
        counterDone = true;
        // 换边前先记下「服务端权威」的血量：
        // 本轮只有守方掉血 → 新攻方（原守方）的血量 = 服务端下发的实际血量，
        // 新守方（原攻方）的血量 = 本轮的 atkHp，全程没有被任何人碰过。
        // v37：优先用 ArenaVitalsPayload 落地的实际值（S.defHp / S.atkHp 已被它覆盖），
        // 只有没收到实际值时才退回判定包的预测值。
        // ★ 2026-12：守方锦鲤反击爆回时掉血的是<b>攻方槽位</b>（原攻方），不是守方。
        boolean counterBakkai = S.koiCounterBakkai;
        int oldAtkHp = S.atkHp;
        int oldAtkMax = S.atkMax;
        int oldDefMax = S.defMax;
        int oldDefHp = S.defHp;
        int damagedHpAfter = counterBakkai ? oldAtkHp : oldDefHp;
        int oldDefHpAfter = oldDefHp;
        S.mobDisplayHp = oldDefHp;
        // 换边：PvE 里第二轮玩家必然是守方（原来是写死 false），
        // 但 PvP 里双方都会进第二轮，必须真正交换身份。
        S.playerIsAttacker = !S.playerIsAttacker;
        S.defeated = false;
        S.dodged = false;
        S.lethal = false;
        S.choiceDefense = true;
        S.cardsLocked = false;
        S.sepStart = 0L;
        S.dealStart = 0L;
        // v24：换边＝换面板。原守方成为新攻方，四个数跟着对调。
        if (panel != null && panel.length == 4) {
            int t = panel[0];
            panel[0] = panel[2];
            panel[2] = t;
            int u = panel[1];
            panel[1] = panel[3];
            panel[3] = u;
        }
        if (panelBase != null && panelBase.length == 4) {
            int t = panelBase[0];
            panelBase[0] = panelBase[2];
            panelBase[2] = t;
            int u = panelBase[1];
            panelBase[1] = panelBase[3];
            panelBase[3] = u;
        }
        UUID priorAttacker = S.roundAttackerId; S.roundAttackerId = S.roundDefenderId; S.roundDefenderId = priorAttacker;
        byte priorAtkChipMode = S.atkChipAnimMode; S.atkChipAnimMode = S.defChipAnimMode; S.defChipAnimMode = priorAtkChipMode;
        assignRoles();
        readStats();
        // 反击轮的血量必须两端一致：一律用上面的服务端数值覆盖本地同步值。
        // PvP 里对手是玩家：血量同步有 1 tick 时差、属性根本不同步，
        // 若沿用 readStats() 的本地值，两边会算出不同的剩余血量 ——
        // 实测就是「一边判击飞、一边判未击飞，最后双方都活着」。
        if (counterBakkai) {
            // 反击爆回：掉血的是原攻方 → 换边后它成为新守方；新攻方是锦鲤（血量没被动过）
            S.atkHp = oldDefHp;
            S.atkMax = oldDefMax;
            S.defHp = damagedHpAfter;
            S.defMax = oldAtkMax;
        } else {
            S.atkHp = oldDefHpAfter;
            S.atkMax = oldDefMax;
            S.defHp = oldAtkHp;
            S.defMax = oldAtkMax;
        }
        hand.build(Minecraft.getInstance().player, S.playerIsAttacker);
        S.mobDisplayHp = -1;   // 换算完毕，避免再次参与 readStats() 的下限逻辑
        // B1：反击轮属于同一场战斗，服务端会话的冻结持续有效，不再重复冻结
        freezeHealth();
        // B2a：新一轮的骰点与判定重新等服务端
        chase.close();
        roundComplete = false; exitReady = false; exitReadyEndTick = 0L; completionIntentSent = false;
        segmentEndTick = 0; finalEndTick = 0; pursuitDeadTarget = null;
        S.originalAttack = null; S.formulaResult = null; S.defenseBreakdown = null;
        animationActorSnapshot = null; view.setAnimationActor(null);
        pursuitHitNs = 0; pursuitDamage = -1;
        srvAtkDice = -1;
        srvCardBonus = 0;
        S.finalDamage = -1;
        srvDefDice = -1;
        srvDodged = false;
        srvDodgeFailed = false;
        srvJudgeReady = false;
        // v37：上一轮的实际值与本轮标记全部作废 —— 否则新一轮会用上一轮的
        // srvAppliedDamage / lethalDecided 提前分流，判定直接错位。
        srvDefHpAfter = -1;
        S.srvAppliedDamage = -1;
        S.lethalDecided = false;
        S.caKill = false;   // 2026-12-05：换边新一轮 → 上一轮的「CA 击杀」标记作废
        // 新一轮 → 动画时长与 ID 回默认、「拉近」状态复位并重新「拉开」
        S.attackAnimDuration = ArenaScreen.T_ATTACK;
        S.attackAnimId = "";
        S.koiAttackMode = 0;
        S.koiBakkaiMode = 0;
        S.koiCaQueued = false;
        S.koiCaChained = false;
        S.koiCaAnimId = "";
        S.koiCaFlowSeconds = 0f;
        S.koiCounterBakkai = false;   // ★ 2026-12：新一轮不再有「守方反击爆回」
        S.throwStage = 0;
        // 换边后不能沿用上一轮的准备按键或未松开的防御/闪避按钮。
        pressed = pressHandled = btnHeld = false;
        choiceHeld = -1;
        btnHoldStartNs = 0L;
        btnHoldTriggered = false;
        btnHoldGoldTriggered = false;
        koiAttackHoldStartNs = 0L;
        koiAttackHoldTriggered = false;
        S.contractStart = 0L;
        S.sepStart = System.nanoTime();
        animStartSent = false;
        S.hitFxStart = 0L;
        S.attackStartNs = 0L;
        chainWaitStartNs = 0L;
        pendingCaFlow = null;
        pendingServerClose = false;
        clearDeferredVitals();
        S.caKill = false;
        S.kongfuStartMs = 0L;
        S.kongfuSubHitIndex = 0;
        S.mobAudioCueMask = 0;
        caAudioCueIndex = 0;
        stopCaFuseSound();
        S.subHitShakeStartNs = 0L;
        S.subHitFlashStartNs = 0L;
        com.besson.dice_game.client.arena.ArenaMobAttackAnimator.resetSession(S.atkEntity);
        S.subHitShakeDir = 1;
        S.atkLunged = false;
        com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.resetSession();
        // 轮次守卫只在收到本轮包后才生效：服务端 rounds 从 1 起，换边后是 2，
        // 这里不预设 srvVitalsRound，让下一包（round=2）直接通过。
        confirmSent = false;
        choiceSent = false;
        waitStart = 0L;
        // A3 · v34：换边后旧窗口作废；若由服务端先发来新轮 timing，则保留有效的新轮确认截止
        if (!preserveConfirmWindow || srvConfirmDeadline <= ClientClock.now()) {
            srvConfirmDeadline = 0L;
            srvConfirmTotalTicks = com.besson.dice_game.combat.ArenaBattle.AUTO_CONFIRM_TICKS;
        }
        srvChoiceDeadline = 0L;
        srvChoiceTotalTicks = com.besson.dice_game.combat.ArenaBattle.CHOICE_WINDOW_TICKS;
        hud.resetRings();
        if (notifyServer) {
            com.besson.dice_game.net.ClientNet.send(
                    new com.besson.dice_game.net.ArenaRoundPayload(activeSid, S.round, S.actionId));
        }
        ArenaSound.play(ArenaSound.Sfx.INTRO);
        setPhase(Phase.INTRO);
    }

    /** 关闭界面后 0.8 秒做客户端收尾（伤害已由服务端结算） */
    void scheduleFinishBattle() {
        Minecraft mc = Minecraft.getInstance();
        var server = mc.getSingleplayerServer();
        // 玩家守方且被击飞：退出后立刻结算；其余情况延迟 0.8s
        int delay = (S.playerIsAttacker || S.lethal) ? 0 : 16;
        if (server != null) {
            // A12b：一次性延迟（0~16 tick 演出收尾），回调不重排，无 TickTask 递归风险（编码规范禁止的是递归重排）
            server.tell(new net.minecraft.server.TickTask(delay, this::finishBattle));
        } else {
            finishBattle();
        }
    }

    /**
     * 客户端收尾：回滚药水时长。
     *
     * <p>伤害已由服务端在会话结束时结算（B3-2），客户端不再碰血量与红温。</p>
     */
    private void finishBattle() {
        unfreezeHealth();
    }

    int damage() {
        // 优先用服务端下发的最终伤害；没有（兜底/早期阶段）才本地算
        return S.finalDamage >= 0 ? S.finalDamage : rules.damage();
    }

    /**
     * 伤害数字要显示的数值（协议 v37）。
     *
     * <p>用户 2026-11-17 裁定：「星斗场造成的伤害数值显示为实际数值，即造成伤害前后的血量差，
     * 黄心不计入。」所以<b>服务端实际值 {@code srvAppliedDamage} 一到就用它</b>，
     * 没到之前才回退到公式值 {@code damage()}。</p>
     *
     * <p>时序上：回执在 ATTACK 起始发出（{@link #requestHitSettle()} 由 RESOLVE 触发），
     * 而伤害数字在 ATTACK 的 0.60s 才弹 —— 正常网络下实际值早已到达，
     * 所以玩家看到的就是实际伤害，不会出现「先显示预测值再修正」。</p>
     */
    int shownDamage() {
        return S.srvAppliedDamage >= 0 ? S.srvAppliedDamage : damage();
    }

    /**
     * 守方血条该显示的值（协议 v37）。
     *
     * <p>收到服务端实际值后 {@code S.defHp} 就是「落地后的真实血量」，直接画即可；
     * 还没收到时仍按「进场血量 − 公式伤害」预览，保持原有演出观感。</p>
     */
    /**
     * 幂等启动本轮自定义攻击动画：记录客户端本地起始时刻、重置前段打击索引并通知服务端对齐命中 tick。
     */
    void beginCustomAttackAnim() {
        if (animStartSent || S.actionId <= 0) {
            return;
        }
        animStartSent = true;
        S.kongfuStartMs = System.currentTimeMillis();
        S.kongfuSubHitIndex = 0;
        S.mobAudioCueMask = 0;
        caAudioCueIndex = 0;
        stopCaFuseSound();
        S.subHitShakeStartNs = 0L;
        S.subHitFlashStartNs = 0L;
        S.subHitShakeDir = 1;
        net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                new com.besson.dice_game.net.ArenaAnimStartPayload(activeSid, S.round, S.actionId, activeSegment));
    }

    /** 当前自定义攻击动画的完整总时长（秒，用于保障 SETTLE/DEATH 不截断收招）。 */
    float customAttackAnimTotalSec() {
        return com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge
                .resolveTotalDurationSec(S.attackAnimId);
    }

    /**
     * 客户端帧级推进前段轻量打击感（如爆回前 6 击：0.48 / 0.64 / 0.80 / 0.98 / 1.24 / 1.48s）。
     *
     * <p>纯客户端演出（轻震屏 + 守方短暂闪红/微抖 + 递增音高轻击音效），<b>绝不修改血条、伤害字或服务端伤害逻辑</b>；
     * 所有真实扣血、浮字与击飞严格保留到主命中点（Hit 7 = 1.78s）统一结算。</p>
     */
    void tickCustomSubHits() {
        if (S.hasMobAttackAnim() && (!S.dodged || S.koiCounterBakkai) && S.kongfuStartMs != 0L) {
            com.besson.dice_game.client.arena.ArenaMobAttackAnimator.tickAudioCues(S);
            return;
        }
        boolean isCa = com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.isCaAnim(S.attackAnimId);
        // H5：CA 致死切入 DEATH 后继续跑完音效时间轴（含 9.18s 第 3 次爆气），不被 S.defeated/phase 截断
        boolean allowCaTailAudio = isCa && (S.phase == Phase.DEATH || S.phase == Phase.WAIT_CHAIN || S.phase == Phase.SETTLE);
        if ((S.phase != Phase.ATTACK && !allowCaTailAudio)
                || (S.dodged && !S.koiCounterBakkai)
                || (S.defeated && !allowCaTailAudio)
                || !S.hasCustomAttackAnim() || S.kongfuStartMs == 0L) {
            return;
        }
        // H4：检查真正出手的角色 animationActor()，修复 PvE 守方反击爆回/CA 静音与无子打击
        if (!(animationActor() instanceof net.minecraft.client.player.AbstractClientPlayer)) {
            return;
        }
        if (!com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.isAvailable()) {
            return;
        }
        float elapsedSec = (System.currentTimeMillis() - S.kongfuStartMs) / 1000f;
        if (isCa && com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.isCaReady()) {
            tickCaAudioCues(elapsedSec);
        }
        if (S.phase != Phase.ATTACK || S.defeated) {
            return;
        }
        com.besson.dice_game.combat.KongfuTrigger.AttackAnimSpec spec =
                com.besson.dice_game.combat.KongfuTrigger.byId(S.attackAnimId);
        if (spec == null) {
            return;
        }
        if (spec.showHeldItems()) {
            tickWeaponAudioCues(spec, elapsedSec);
        }
        float[] subHits = spec.subHitSeconds();
        if (subHits == null || subHits.length == 0 || S.kongfuSubHitIndex >= subHits.length) {
            return;
        }
        int triggeredIdx = -1;
        while (S.kongfuSubHitIndex < subHits.length && elapsedSec >= subHits[S.kongfuSubHitIndex]) {
            triggeredIdx = S.kongfuSubHitIndex++;
        }
        if (triggeredIdx < 0) {
            return;
        }
        long nowNs = System.nanoTime();
        S.subHitShakeStartNs = nowNs;
        // CA 第 3 项（5.00s）为守方格挡：不触发守方受击红闪
        if (!(isCa && triggeredIdx == 2)) {
            S.subHitFlashStartNs = nowNs;
        }
        S.subHitShakeDir = (triggeredIdx % 2 == 0) ? 1 : -1;
        // CA 音频已由 tickCaAudioCues 按镜头逐拍全原版音效驱动；爆回等其它招式走原版普通攻击子打击音
        if (!isCa) {
            playSubHitSfx(triggeredIdx);
        }
    }

    /** 单个 CA 音效节点：触发时刻（秒）+ 该时刻要执行的音效动作（自描述，增删节点不再依赖下标编号）。 */
    private record CaAudioCue(float time, CaAudioAction action) {
    }

    /**
     * CA 音效节点动作：{@code screen} 用于访问实例状态（TNT 引信句柄），{@code mc} 为已取到的客户端实例。
     */
    @FunctionalInterface
    private interface CaAudioAction {
        void play(ArenaScreen screen, Minecraft mc);
    }

    /**
     * CA 专属全原版音效时间轴（秒，均直接调用 MC 原版 {@code SoundEvents}，不复制资源）：
     * <ul>
     *   <li>0.56s S01 转身展臂瞬间：三叉戟投掷</li>
     *   <li>S02 (1.32..1.52s)：无音效</li>
     *   <li>1.62s S03 右拳击腹：普通攻击</li>
     *   <li>1.84s S04 左腿扫脚：击退攻击</li>
     *   <li>2.28s S05 守方摔倒趴地：高处落地</li>
     *   <li>S06~S08 (2.70..4.62s)：无音效</li>
     *   <li>4.82s S09 守方右推掌：击退攻击</li>
     *   <li>5.00s S10a1 格挡：盾牌格挡；5.40s 第1击上撩下巴：击退攻击</li>
     *   <li>5.64s S10a2 第2击转身右肘：普通攻击；5.82s 第3击直掌：暴击</li>
     *   <li>5.96s S10b 低蹲寸劲起手：剑横扫；6.08s 命中：暴击</li>
     *   <li>6.32s S11 开始：TNT 激活嘶嘶声（2.83s 原声持续至 S13）</li>
     *   <li>8.26s S13 亮峰1 震喉：切断 TNT 嘶嘶声并无缝衔接骷髅受伤</li>
     *   <li>8.56s S14a / 8.78s S14b / 9.18s S15 三次扯喉爆气：工具损坏，之后结束</li>
     * </ul>
     *
     * <p>★ 自描述节点表：每个时间点直接绑定自己的音效动作，音效 / 音高 / 音量全部写在同一行，
     * 增删节点只需改这张表，不再需要同步「时间数组下标 ↔ switch 分支编号」。</p>
     */
    private static final CaAudioCue[] CA_AUDIO_CUES = {
            // 0.38s S01 转身展臂：三叉戟投掷
            new CaAudioCue(0.38f, (s, mc) -> playVanillaUiSfx(mc,
                    net.minecraft.sounds.SoundEvents.TRIDENT_THROW.value(), 1.0f, 1.35f)),
            // 1.62s S03 右拳击腹：普通攻击 + 受伤
            new CaAudioCue(1.62f, (s, mc) -> {
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_STRONG, 1.0f, 1.25f);
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.PLAYER_HURT, 1.0f, 1.00f);
            }),
            // 1.84s S04 左腿扫脚：击退攻击 + 受伤
            new CaAudioCue(1.84f, (s, mc) -> {
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_KNOCKBACK, 1.0f, 1.30f);
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.PLAYER_HURT, 1.0f, 1.05f);
            }),
            // 2.28s S05 守方摔倒趴地：高处落地
            new CaAudioCue(2.28f, (s, mc) -> playVanillaUiSfx(mc,
                    net.minecraft.sounds.SoundEvents.PLAYER_BIG_FALL, 1.0f, 1.35f)),
            // 4.82s S09 守方右推掌：击退攻击
            new CaAudioCue(4.82f, (s, mc) -> playVanillaUiSfx(mc,
                    net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_KNOCKBACK, 1.0f, 1.25f)),
            // 5.00s S10a1 格挡：盾牌格挡
            new CaAudioCue(5.00f, (s, mc) -> playVanillaUiSfx(mc,
                    net.minecraft.sounds.SoundEvents.SHIELD_BLOCK, 1.0f, 1.30f)),
            // 5.40s S10a1 第1击上撩下巴：击退攻击 + 受伤
            new CaAudioCue(5.40f, (s, mc) -> {
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_KNOCKBACK, 1.0f, 1.30f);
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.PLAYER_HURT, 1.0f, 1.05f);
            }),
            // 5.64s S10a2 第2击转身右肘：普通攻击 + 受伤
            new CaAudioCue(5.64f, (s, mc) -> {
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_STRONG, 1.0f, 1.25f);
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.PLAYER_HURT, 1.0f, 1.00f);
            }),
            // 5.82s S10a2 第3击直掌：暴击 + 受伤
            new CaAudioCue(5.82f, (s, mc) -> {
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_CRIT, 1.0f, 1.35f);
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.PLAYER_HURT, 1.0f, 1.10f);
            }),
            // 5.96s S10b 低蹲寸劲起手：剑横扫
            new CaAudioCue(5.96f, (s, mc) -> playVanillaUiSfx(mc,
                    net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_SWEEP, 1.0f, 1.30f)),
            // 6.08s S10b 命中：暴击 + 受伤
            new CaAudioCue(6.08f, (s, mc) -> {
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_CRIT, 1.0f, 1.40f);
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.PLAYER_HURT, 1.0f, 1.15f);
            }),
            // 6.32s S11 开始：TNT 激活嘶嘶声（句柄留在 screen 上，供 S13 精准切断）
            new CaAudioCue(6.32f, (s, mc) -> {
                s.stopCaFuseSound();
                net.minecraft.client.resources.sounds.SimpleSoundInstance fuse =
                        net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                                net.minecraft.sounds.SoundEvents.TNT_PRIMED,
                                1.0f, 1.45f * ArenaSound.MASTER_VOLUME);
                s.activeCaFuseSound = fuse;
                mc.getSoundManager().play(fuse);
            }),
            // 8.26s S13 亮峰1 震喉：切断 TNT 嘶嘶声并无缝衔接骷髅受伤
            new CaAudioCue(8.26f, (s, mc) -> {
                s.stopCaFuseSound();
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.SKELETON_HURT, 1.0f, 1.45f);
            }),
            // 8.58s S14a 第1次扯喉爆气：工具损坏 + 受伤
            new CaAudioCue(8.58f, (s, mc) -> {
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.ITEM_BREAK, 1.0f, 1.40f);
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.PLAYER_HURT, 1.0f, 1.10f);
            }),
            // 8.82s S14b 第2次扯喉爆气：工具损坏 + 受伤
            new CaAudioCue(8.82f, (s, mc) -> {
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.ITEM_BREAK, 1.0f, 1.45f);
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.PLAYER_HURT, 1.0f, 1.15f);
            }),
            // 9.18s S15 第3次扯喉爆气（主伤害）：工具损坏 + 受伤
            new CaAudioCue(9.18f, (s, mc) -> {
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.ITEM_BREAK, 1.0f, 1.50f);
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.PLAYER_HURT, 1.0f, 1.20f);
            })
    };

    private void tickCaAudioCues(float elapsedSec) {
        while (caAudioCueIndex < CA_AUDIO_CUES.length && elapsedSec >= CA_AUDIO_CUES[caAudioCueIndex].time()) {
            CaAudioCue cue = CA_AUDIO_CUES[caAudioCueIndex++];
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.getSoundManager() == null) {
                continue;
            }
            cue.action().play(this, mc);
        }
    }

    private static void playVanillaUiSfx(Minecraft mc, net.minecraft.sounds.SoundEvent event,
                                         float pitch, float volumeScale) {
        if (event == null) {
            return;
        }
        mc.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                event, pitch, volumeScale * ArenaSound.MASTER_VOLUME));
    }

    private void stopCaFuseSound() {
        if (activeCaFuseSound != null) {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.getSoundManager() != null) {
                mc.getSoundManager().stop(activeCaFuseSound);
            }
            activeCaFuseSound = null;
        }
    }

    /** 播放前段轻击音效（爆回等）：直接调用 MC 原版普通攻击音效 + 原版受伤音效。 */
    private static void playSubHitSfx(int hitIdx) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getSoundManager() == null) {
            return;
        }
        float pitch = 0.92f + hitIdx * 0.05f;
        playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_STRONG, pitch, 0.95f);
        playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.PLAYER_HURT, 0.96f + hitIdx * 0.03f, 0.85f);
    }

    /** 常规武器普攻原版挥舞/破空/重砸音效时间轴（复用 mobAudioCueMask 位图确保每拍仅播一次）。 */
    private void tickWeaponAudioCues(com.besson.dice_game.combat.KongfuTrigger.AttackAnimSpec spec, float t) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getSoundManager() == null) {
            return;
        }
        if (spec == com.besson.dice_game.combat.KongfuTrigger.WEAPON_SWORD) {
            if (t >= 0.11f && (S.mobAudioCueMask & 1) == 0) {
                S.mobAudioCueMask |= 1;
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_SWEEP, 1.12f, 1.05f);
            }
        } else if (spec == com.besson.dice_game.combat.KongfuTrigger.WEAPON_AXE) {
            if (t >= 0.25f && (S.mobAudioCueMask & 1) == 0) {
                S.mobAudioCueMask |= 1;
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_STRONG, 0.78f, 1.15f);
            }
        } else if (spec == com.besson.dice_game.combat.KongfuTrigger.WEAPON_MACE) {
            if (t >= 0.32f && (S.mobAudioCueMask & 1) == 0) {
                S.mobAudioCueMask |= 1;
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_SWEEP, 0.68f, 1.05f);
            }
            if (t >= 0.43f && (S.mobAudioCueMask & 2) == 0) {
                S.mobAudioCueMask |= 2;
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.MACE_SMASH_GROUND, 1.0f, 1.25f);
            }
        } else if (spec == com.besson.dice_game.combat.KongfuTrigger.WEAPON_TRIDENT) {
            if (t >= 0.04f && (S.mobAudioCueMask & 1) == 0) {
                S.mobAudioCueMask |= 1;
                playVanillaUiSfx(mc, net.minecraft.sounds.SoundEvents.TRIDENT_THROW.value(), 1.12f, 1.10f);
            }
        }
    }

    int defHpShown() { return Math.max(0, S.defHp); }

    float shakeStrength() {
        if (S.dodged && !S.koiCounterBakkai) {
            return 0f;
        }
        float shake = 0f;
        boolean isCa = com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.isCaAnim(S.attackAnimId);
        // H2：主命中震屏覆盖 WAIT_CHAIN / CHASE / SETTLE / DEATH，不被阶段切换提前掐断
        if (S.hasCustomAttackAnim() || S.attackAnimDuration > 0.8f) {
            if ((S.phase == Phase.ATTACK || S.phase == Phase.WAIT_CHAIN || S.phase == Phase.CHASE
                    || S.phase == Phase.SETTLE || S.phase == Phase.DEATH) && S.hitFxStart != 0L) {
                float e = (System.nanoTime() - S.hitFxStart) / 1_000_000_000f;
                boolean isWardenBoom = com.besson.dice_game.combat.MobAttackStyle.WARDEN.id().equals(S.attackAnimId);
                boolean isMaceSmash = com.besson.dice_game.combat.KongfuTrigger.WEAPON_MACE.id().equals(S.attackAnimId);
                float mainDur = (isCa || isWardenBoom) ? 0.30f : (isMaceSmash ? 0.26f : 0.22f);
                if (e >= 0f && e < mainDur) {
                    // 轻击（< 7）主命中不再震屏：非 CA / 非坚守者音爆 / 非重锤时返回 0（旧值 12 属于误配）
                    float base = (isCa || isWardenBoom) ? 24f
                            : (isMaceSmash ? 22f
                                    : (shownDamage() >= com.besson.dice_game.battle.BattleRules.HIT_HEAVY_THRESHOLD
                                            ? 22f : 0f));
                    shake = Math.max(shake, base * (1f - e / mainDur));
                }
            }
            // 2. 前段子打击轻震屏（仅在重击时生效：CA 亮峰1 8.26s / 6.08s 适当加强，其余短促干脆 0.11s）
            if (S.phase == Phase.ATTACK && S.subHitShakeStartNs != 0L
                    && shownDamage() >= com.besson.dice_game.battle.BattleRules.HIT_HEAVY_THRESHOLD) {
                float se = (System.nanoTime() - S.subHitShakeStartNs) / 1_000_000_000f;
                float dur = (isCa && S.kongfuSubHitIndex >= 8) ? 0.18f
                        : ((isCa && S.kongfuSubHitIndex == 7) ? 0.14f : 0.11f);
                float amp = (isCa && S.kongfuSubHitIndex >= 8) ? 15.5f
                        : ((isCa && S.kongfuSubHitIndex == 7) ? 11.5f : 8.5f);
                if (se >= 0f && se < dur) {
                    shake = Math.max(shake, amp * (1f - se / dur));
                }
            }
            // 3. CA S16 守方趴倒砸地震动（10.54..10.76s，精准对齐 ground_thud 与落尘粒子）
            if (isCa && S.kongfuStartMs != 0L) {
                float caT = (System.currentTimeMillis() - S.kongfuStartMs) / 1000f;
                if (caT >= 10.54f && caT < 10.76f) {
                    shake = Math.max(shake, 13.5f * (1f - (caT - 10.54f) / 0.22f));
                }
            }
        } else if (S.phase == Phase.ATTACK || S.phase == Phase.WAIT_CHAIN || S.phase == Phase.CHASE) {
            float t = S.hitFxStart != 0L
                    ? (System.nanoTime() - S.hitFxStart) / 1_000_000_000f + 0.09f
                    : (S.phase == Phase.ATTACK ? pt() : -1f);
            if (t >= 0.09f && t < 0.31f) {
                // 轻击（< 7）无震屏，重击保持 22；CA / 坚守者 / 重锤走上面的自定义分支
                float base = damage() >= com.besson.dice_game.battle.BattleRules.HIT_HEAVY_THRESHOLD
                        ? 22f : 0f;
                shake = Math.max(shake, base * (1f - (t - 0.09f) / 0.22f));
            }
        }
        if (S.phase == Phase.DEATH && !isCa && pt() < 0.5f) {
            // 击飞后全屏震动：0.5 秒，强度 20 → 7（CA 由 S16 砸地震动接管）
            shake = Math.max(shake, 20f - 13f * (pt() / 0.5f));
        }
        return shake;
    }

}
