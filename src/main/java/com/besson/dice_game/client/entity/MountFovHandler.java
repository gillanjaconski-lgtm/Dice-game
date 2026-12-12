package com.besson.dice_game.client.entity;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.entity.YouthMountEntity;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ComputeFovModifierEvent;

/**
 * ★ 2026-11-18 摩托「速度感广角」客户端 FOV 处理器（用户需求）。
 *
 * <p><b>效果（两段式）</b>：玩家骑着 {@link YouthMountEntity} 时，视野随实时速度分两段拉大：
 * 第一段常规速度（v ≤ {@link YouthMountEntity#MAX_SPEED}）从 0 线性到 +30%；第二段冲刺速度
 * （v &gt; MAX_SPEED）从 +30% 线性到 +50%（v = 4.0，两次连续冲刺峰值，封顶）。冲刺瞬间速度跃升
 * → 广角猛拉，随后速度自然衰减 → 广角平滑回落 —— 表达「速度与激情」、冲刺质变。
 * 只有骑乘者本人加广角（{@link ComputeFovModifierEvent} 只在本地玩家计算 FOV 时触发）。</p>
 *
 * <p><b>为什么走 {@link ComputeFovModifierEvent} 而不是 mixin</b>：NeoForge 在
 * {@code ClientHooks.getFieldOfViewModifier(Player, float)} 里把「疾跑 / 迅捷 / 飞行 / 拉弓」
 * 已经算好的基础倍率交给本事件，我们只需在基础倍率上乘一个增量，天然与原版效果叠加；
 * 无需 mixin 进 {@code AbstractClientPlayer#getFieldOfViewModifier}，零侵入、可卸载。</p>
 *
 * <p><b>语义</b>：{@link ComputeFovModifierEvent#getFovModifier()} 是原版算好的基础倍率；
 * {@link ComputeFovModifierEvent#setNewFovModifier(float)} 设的是<b>最终倍率</b>。
 * 因此必须基于 {@code getFovModifier()} 再乘 {@code (1 + currentBonus)}，
 * 不能直接把最终值设成某个绝对值（否则会抹掉疾跑/迅捷等原版倍率）。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class MountFovHandler {

    /**
     * ★ 2026-11-18 分段分界速度：1.3（原为 MAX_SPEED=1.2）。
     *
     * <p>用户反馈：广角在 1.2（满速巡航点）处来回浮动。根因之一是 1.2 恰为两段斜率分界
     * （第一段斜率 0.25、第二段 0.0714），速度在 1.2 附近抖动时跨接缝两侧变化不对称。
     * 把分界挪到 1.3 后，**日常满速 1.2 落在第一段中间**，不再跨接缝，抖动大幅减轻
     * （速度噪声滤波已于 2026-11-19 移除——巡航不跨 1.3 分段已不抖，直接读真实速度）。</p>
     *
     * <p>数值保持不变：第一段斜率仍为 0.25（0.325/1.3 = 0.25），故 1.2 巡航时广角仍是
     * 1.2 × 0.25 = +30%，与改动前一致。</p>
     */
    /** 广角斜率（单段线性）：每 1.0 格/tick 速度 → +25% 倍率（1.2 巡航 → +30%）。 */
    public static final float FOV_COEF_NORMAL = 0.25F;

    /** 速度上限参考：到该速度封顶（3.6 × 0.25 = +90%）。 */
    public static final float FOV_DASH_CAP_SPEED = 3.6F;

    /** 额外倍率上限（单段，3.6 速度时 = 3.6 × 0.25 = +90%）。 */
    public static final float FOV_MAX_BONUS = FOV_DASH_CAP_SPEED * FOV_COEF_NORMAL;

    /** 平滑时长（tick），8 tick = 0.4 秒。 */
    public static final int FOV_SMOOTH_TICKS = 8;

    /**
     * 每帧插值系数（指数收敛）。
     *
     * <p><b>推导</b>：事件每帧触发（非每 tick），取 60fps。要求约 8 tick = 0.4s = 24 帧
     * 到达目标值的 95%：{@code (1 - alpha)^24 = 1 - 0.95 = 0.05}
     * → {@code alpha = 1 - 0.05^(1/24) ≈ 0.1173}。
     * 校验：{@code 1 - (1-0.1173)^24 ≈ 0.95}。</p>
     *
     * <p>注意：帧率不同则实际收敛时间略有差异（144fps 下收敛更快、30fps 下更慢），
     * 用固定每帧系数是本项目「不过度设计」的取舍，60fps 为目标手感基准。</p>
     */
    public static final float FOV_SMOOTH_ALPHA = 1.0F - (float) Math.pow(0.05, 1.0 / 24.0);

    /** 当前平滑后的额外倍率（0 = 无加成）。仅在渲染线程访问，无需加锁。 */
    private static float currentBonus = 0.0F;

    /**
     * ★ 2026-11-19 广角速度低通滤波（修复「骑摩托广角频繁突高突低」）。
     *
     * <p><b>根因</b>：{@code mount.getSpeed()} 读的是 {@code DATA_SPEED}（synced），服务端每 tick 用
     * 「位置差 / tick」反推速度写入，位置差本身有量化噪声，每 tick 上下跳；原实现直接
     * {@code target = rawSpeed * COEF}、再无平滑直赋 {@code currentBonus}，于是 FOV 跟着噪声每帧跳。</p>
     *
     * <p><b>方案</b>：对推入 FOV 用的速度读数做指数低通（每 tick 一次），α 取 {@link #SPEED_LP_ALPHA}。
     * 只平滑「速度读数」这一路，不动冲刺脉冲（dashPulse / attackLeft）的既有 2~3 帧渐入逻辑，
     * 因此冲刺拉广角的手感保持不变，巡航时噪声被抹平。</p>
     *
     * <p>每 tick 更新一次（而非每帧），与 DATA_SPEED 的更新频率一致；事件每帧读 {@link #smoothedSpeed}
     * 得到稳定值。在 {@link #onComputeFov} 里用 {@code lastFovSpeedTick} 去重，保证一 tick 只积分一次。</p>
     */
    private static float smoothedSpeed = 0.0F;

    /** 上次对 smoothedSpeed 积分时的载具 tick 计数（用 mount.tickCount 去重，多载具/换车自动重置）。 */
    private static int lastFovSpeedTick = Integer.MIN_VALUE;

    /** 上次积分的载具实体 id（换车时强制冷启，避免把上一辆车的遗留速度带过来）。 */
    private static int lastFovSpeedMountId = Integer.MIN_VALUE;

    /**
     * 速度低通系数 α：每 tick {@code smoothedSpeed += (raw - smoothedSpeed) * α}。
     *
     * <p><b>2026-11-21 重做</b>：速度源已改为 {@code YouthMountEntity#getDisplaySpeed()}
     * （驾驶者本地权威 {@code deltaMovement}，零网络噪声；服务端上报值也做了丢包保持+限幅+slew），
     * 且本层改为<b>每 tick 只积分一次</b>（此前注释声称去重、实际每帧积分，α=0.2 每帧 →
     * 等效时间常数只有 ~5 帧，压不住任何东西）。α=0.2 在「每 tick」口径下 ≈ 4~5 tick 到位。</p>
     */
    public static final float SPEED_LP_ALPHA = 0.2F;

    /**
     * ★ 2026-11-21 广角速度死区（格/tick）：读数变化小于此值视为噪声，不更新广角目标。
     *
     * <p>巡航到上限后读数若仍有 ±0.01 级抖动，死区直接吃掉，避免广角「呼吸式」微抖。</p>
     */
    public static final float FOV_SPEED_DEADBAND = 0.02F;

    /** ★ 2026-11-21 经过「低通 + 死区」后真正用于广角的速度（格/tick）。 */
    private static float heldSpeed = 0.0F;

    /**
     * ★ 2026-11-19 巡航广角的「帧间显示平滑」系数（每帧 {@code displayBase += (targetBase - displayBase) * α}）。
     *
     * <p><b>为什么要再加一层</b>：速度低通只在「每 tick」积分一次，但 FOV 事件<b>每帧</b>触发；同一 tick 内
     * 若 DATA_SPEED 尚未更新，各帧读到的目标相同——这没问题；但服务端 DATA_SPEED 跨 tick 的残余小跳仍会被
     * 逐帧直接赋值放大成肉眼可见的抖动。用固定每帧系数把「巡航基础广角」再帧间插值，把跨 tick 残留抹平。</p>
     *
     * <p><b>为何不与冲刺脉冲冲突</b>：本层只平滑<b>常规基础广角</b>（不含 dashPulse）。最终值 = 平滑后基础广角
     * + dashPulse，冲刺脉冲仍按原有 2 帧渐入 + 0.72 衰减路径逐帧直接叠加 → 冲刺拉广角手感不变。
     * 取 0.15（60fps 下约 0.2s 到 95%）既是巡航稳，又不至于让停车后广角「挂」太久。</p>
     */
    public static final float DISPLAY_SMOOTH_ALPHA = 0.25F;

    /** 巡航基础广角（不含冲刺脉冲）的帧间平滑状态。 */
    private static float displayBase = 0.0F;


    /** 冲刺广角脉冲峰值（每次冲刺叠加 +30%）。 */
    public static final float FOV_DASH_PULSE_PEAK = 0.30F;

    /** 冲刺广角脉冲硬上限（连冲叠加封顶，防严重鱼眼畸变）。 */
    public static final float FOV_DASH_PULSE_MAX = 0.60F;

    /** 总广角额外倍率硬上限（常规巡航 + 冲刺脉冲叠加后封顶，兼顾速度感与防畸变）。 */
    public static final float FOV_TOTAL_MAX_BONUS = 1.10F;

    /** 冲刺脉冲「渐入帧数」（以 60fps 为基准，约 33.3ms）。 */
    public static final int FOV_DASH_PULSE_ATTACK_FRAMES = 2;

    /** 冲刺脉冲渐入时长（秒，帧率无关）。 */
    private static final float FOV_DASH_PULSE_ATTACK_SEC = FOV_DASH_PULSE_ATTACK_FRAMES / 60.0F;

    /**
     * 冲刺脉冲回落系数（60fps 基准下的每帧衰减率 → 约 3 tick / 0.15s 回落到 5%）。
     * 运行时按真实帧间隔 {@code dt60 = dtSec * 60} 做幂次归一化，确保 30fps 与 240fps 手感一致。
     */
    public static final float FOV_DASH_PULSE_DECAY = 0.72F;

    /** 单帧最大时间步长（秒），防切屏/卡顿后一次跨过多帧。 */
    private static final float MAX_FRAME_DT_SEC = 0.10F;

    /** 当前冲刺脉冲值（0..FOV_DASH_PULSE_MAX），仅在触发冲刺后 >0，按真实时间衰减。 */
    private static float dashPulse = 0.0F;

    /** 冲刺渐入剩余时长（秒）：>0 时 currentBonus 朝峰值线性推进。 */
    private static float attackRemainSec = 0.0F;

    /** 上一次看到的冲刺序号，用于检测「刚冲刺」（-1 表示尚未见过）。 */
    private static int lastDashSeq = -1;

    /** 上一次记录冲刺序号的载具实体 ID（首次骑乘或换车时只同步基线、不触发脉冲）。 */
    private static int lastDashMountId = Integer.MIN_VALUE;

    /** 上一帧的纳秒时间戳（用于帧率归一化平滑与衰减）。 */
    private static long lastFrameNanos = 0L;

    private MountFovHandler() {
    }

    @SubscribeEvent
    public static void onComputeFov(ComputeFovModifierEvent event) {
        Player player = event.getPlayer();

        // 计算帧率归一化时间步（以 60fps 为 1.0 基准）
        long nowNanos = System.nanoTime();
        float dtSec;
        if (lastFrameNanos == 0L) {
            dtSec = 1.0F / 60.0F;
        } else {
            long elapsed = nowNanos - lastFrameNanos;
            dtSec = elapsed <= 0L ? 0.0F : Math.min(elapsed * 1.0E-9F, MAX_FRAME_DT_SEC);
        }
        lastFrameNanos = nowNanos;
        float dt60 = dtSec * 60.0F;

        // 冲刺脉冲：检测「刚冲刺」（DATA_DASH_SEQ 递增）。
        //   · 首次观测到骑乘该坐骑（含下车后重上车/换车）时，仅同步 lastDashSeq 基线而不触发脉冲；
        //   · 仅在同一坐骑上序号递增时直接触发脉冲（不再依赖滞后的 mount.getSpeed() > 0 门槛，
        //     修复原地首冲脉冲被吞的问题），并严格受 FOV_DASH_PULSE_MAX 封顶防鱼眼畸变。
        if (player.getVehicle() instanceof YouthMountEntity mount) {
            int mountId = mount.getId();
            int seq = mount.getDashSeq();
            if (mountId != lastDashMountId || lastDashSeq < 0) {
                lastDashMountId = mountId;
                lastDashSeq = seq;
            } else if (seq != lastDashSeq) {
                int delta = seq - lastDashSeq;
                lastDashSeq = seq;
                if (delta > 0) {
                    dashPulse = Math.min(dashPulse + FOV_DASH_PULSE_PEAK * delta, FOV_DASH_PULSE_MAX);
                    attackRemainSec = FOV_DASH_PULSE_ATTACK_SEC;
                }
            }
        } else {
            lastDashSeq = -1;
            lastDashMountId = Integer.MIN_VALUE;
            attackRemainSec = 0.0F;
        }

        // 计算常规 target（单段线性广角）。
        float target = 0.0F;
        if (player.getVehicle() instanceof YouthMountEntity mount) {
            if (mount.tickCount != lastFovSpeedTick || mount.getId() != lastFovSpeedMountId) {
                lastFovSpeedTick = mount.tickCount;
                lastFovSpeedMountId = mount.getId();
                float rawSpeed = mount.getDisplaySpeed();
                smoothedSpeed += (rawSpeed - smoothedSpeed) * SPEED_LP_ALPHA;
                float cap = (float) mount.getEffectiveMaxSpeed() * 2.5F;
                smoothedSpeed = Mth.clamp(smoothedSpeed, 0.0F, Math.max(cap, 1.0F));
                if (Math.abs(smoothedSpeed - heldSpeed) > FOV_SPEED_DEADBAND) {
                    heldSpeed = smoothedSpeed;
                }
            }
            target = Math.min(heldSpeed * FOV_COEF_NORMAL, FOV_MAX_BONUS);
        } else {
            smoothedSpeed = 0.0F;
            heldSpeed = 0.0F;
            lastFovSpeedTick = Integer.MIN_VALUE;
            lastFovSpeedMountId = Integer.MIN_VALUE;
        }

        // 巡航基础广角帧间平滑（帧率归一化：60fps 等效于原 DISPLAY_SMOOTH_ALPHA = 0.25）
        if (dt60 > 0.0F) {
            float displayAlpha = 1.0F - (float) Math.pow(1.0D - DISPLAY_SMOOTH_ALPHA, dt60);
            displayBase += (target - displayBase) * displayAlpha;
        }

        // 冲刺脉冲渐入（帧率归一化：约 33.3ms 拉到目标峰值，避免高刷瞬切/低刷拖沓）
        boolean attacking = attackRemainSec > 0.0F;
        if (attacking && dtSec > 0.0F) {
            float attackTarget = Math.min(displayBase + dashPulse, FOV_TOTAL_MAX_BONUS);
            float stepAlpha = dtSec >= attackRemainSec ? 1.0F : (dtSec / attackRemainSec);
            currentBonus += (attackTarget - currentBonus) * stepAlpha;
            attackRemainSec = Math.max(0.0F, attackRemainSec - dtSec);
        }

        // 冲刺脉冲衰减（帧率归一化：60fps 每帧乘 FOV_DASH_PULSE_DECAY，30fps/240fps 同时间常数）
        if (dashPulse > 0.0001F) {
            if (dt60 > 0.0F) {
                dashPulse *= (float) Math.pow(FOV_DASH_PULSE_DECAY, dt60);
            }
            if (dashPulse <= 0.0001F) {
                dashPulse = 0.0F;
            }
        } else {
            dashPulse = 0.0F;
        }

        // 最终目标 = 平滑后常规广角 + 冲刺脉冲（叠加并受总硬上限保护）
        float finalTarget = Math.min(displayBase + dashPulse, FOV_TOTAL_MAX_BONUS);
        if (!attacking) {
            currentBonus = finalTarget;
        }

        currentBonus = Mth.clamp(currentBonus, 0.0F, FOV_TOTAL_MAX_BONUS);

        // 极小值直接归零，避免无限逼近残留。
        if (currentBonus < 0.0001F) {
            currentBonus = 0.0F;
        }

        if (currentBonus > 0.0001F) {
            // 基于原版基础倍率再乘 (1 + bonus)，与原版疾跑/迅捷倍率叠加。
            event.setNewFovModifier(event.getFovModifier() * (1.0F + currentBonus));
        }
    }

    /** 玩家退出世界/断线时清零，防止下次进世界带着残留广角。 */
    public static void reset() {
        currentBonus = 0.0F;
        dashPulse = 0.0F;
        attackRemainSec = 0.0F;
        lastDashSeq = -1;
        lastDashMountId = Integer.MIN_VALUE;
        lastFrameNanos = 0L;
        smoothedSpeed = 0.0F;
        heldSpeed = 0.0F;
        lastFovSpeedTick = Integer.MIN_VALUE;
        lastFovSpeedMountId = Integer.MIN_VALUE;
        displayBase = 0.0F;
    }

    /** 断线/退出存档：清掉残留加成。 */
    @SubscribeEvent
    public static void onLoggingOut(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
        reset();
    }
}
