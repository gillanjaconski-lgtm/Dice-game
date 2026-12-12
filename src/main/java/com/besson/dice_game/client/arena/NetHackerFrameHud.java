package com.besson.dice_game.client.arena;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.client.ArenaPauseScreen;
import com.besson.dice_game.client.ArenaScreen;
import com.besson.dice_game.net.NetHackerFxPayload;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;

/**
 * 网络骇客「科幻显示屏」客户端 HUD（阶段三）。
 *
 * <p>服务端在选完目标后下发 {@link NetHackerFxPayload}，本 HUD 在<b>攻方与守方各自</b>的客户端
 * 叠加一份像素风显示屏。它<b>纯表现、不拦截任何鼠标/键盘操作</b>。</p>
 *
 * <h2>两段动画</h2>
 * <ol>
 *   <li><b>过渡出现段</b>（{@code elapsed < delaySec}）：播 {@code frames_*.png}，
 *       8 列 × 5 行精灵表，单帧 480×270，共 40 帧。速率 = 40 帧 / delaySec，
 *       {@code frame = clamp((int)(progress * 40), 0, 39)}。</li>
 *   <li><b>稳态段</b>（{@code elapsed >= delaySec}）：全屏 {@code steady_*.png} 底框
 *       + 左下 {@code ring_bl_*.png}（顺时针 +20°/s）+ 右上 {@code ring_tr_*.png}（逆时针 -12°/s）。
 *       旋转速度从 0 缓入 0.3 秒（角度积分保证角速度连续、线性加速到目标值）。</li>
 * </ol>
 *
 * <h2>渲染时机（两处，缺一不可）</h2>
 * <ul>
 *   <li>世界里等待延迟时（还没开星斗场）：{@link RenderGuiEvent.Post}；
 *       {@code mc.screen instanceof ArenaScreen} 时这一层不画，交给下面那条，避免双画。</li>
 *   <li>进了星斗场之后：{@code RenderGuiEvent.Post} 会被 Screen 自身的渲染遮住，
 *       所以额外监听 {@link ScreenEvent.Render.Post}，在最顶层画同一份显示屏 ——
 *       对玩家是「世界 HUD 里播完 40 帧 → 进星斗场后无缝维持稳态旋转」；
 *       对非玩家生物目标是「打开 ArenaScreen 的同时开始播 0.80s 过渡，与 INTRO 动画同步结束」。</li>
 * </ul>
 *
 * <h2>结束与防泄漏</h2>
 * <ul>
 *   <li>{@code sid == -1} → 立即关闭；</li>
 *   <li>收到 {@code ArenaClosePayload} → {@link #stop(int)}（决斗结束）；</li>
 *   <li>进过 {@code ArenaScreen} 之后又退出去了 → 自动关闭；</li>
 *   <li>延迟阶段（{@code sid == 0} 且没进过星斗场）超时 {@code delaySec + 4s} → 自动关闭；</li>
 *   <li>退出世界（{@link ClientPlayerNetworkEvent.LoggingOut}）→ 清空全部状态。</li>
 * </ul>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class NetHackerFrameHud {

    /* ---------------- 素材（美术子代理 D 生成的像素风贴图） ---------------- */

    private static final String BASE = "textures/gui/arena2/nethacker/";

    /** 底框 / 精灵表的原始分辨率（480×270，16:9）。 */
    private static final float BASE_W = 480f;
    private static final float BASE_H = 270f;

    /** 精灵表：8 列 × 5 行，单帧 480×270，共 40 帧。 */
    private static final int COLS = 8;
    private static final int ROWS = 5;
    private static final int FRAME_W = 480;
    private static final int FRAME_H = 270;
    private static final int FRAME_COUNT = COLS * ROWS;      // 40
    private static final int SHEET_W = COLS * FRAME_W;       // 3840
    private static final int SHEET_H = ROWS * FRAME_H;       // 1350

    /** 左下圆环：72×72，像素中心 (62, 214) / (480, 270)，顺时针 +20°/s。 */
    private static final float RING_BL_SIZE = 72f;
    private static final float RING_BL_CX = 62f / BASE_W;
    private static final float RING_BL_CY = 214f / BASE_H;
    private static final float RING_BL_SPEED = 20f;

    /** 右上圆环：56×56，像素中心 (424, 46) / (480, 270)，逆时针 -12°/s。 */
    private static final float RING_TR_SIZE = 56f;
    private static final float RING_TR_CX = 424f / BASE_W;
    private static final float RING_TR_CY = 46f / BASE_H;
    private static final float RING_TR_SPEED = -12f;
    /** 旋转速度缓入时长（秒）：角速度从 0 线性加速到目标值。 */
    private static final float RAMP = 0.3f;

    /** 延迟阶段超时兜底（秒）：超过 {@code delaySec + 这个值} 还没进星斗场就自动关掉。 */
    private static final float DELAY_TIMEOUT_EXTRA = 4.0f;

    private static final ResourceLocation FRAMES_CYAN = tex("frames_cyan");
    private static final ResourceLocation FRAMES_RED = tex("frames_red");
    private static final ResourceLocation STEADY_CYAN = tex("steady_cyan");
    private static final ResourceLocation STEADY_RED = tex("steady_red");
    private static final ResourceLocation RING_BL_CYAN = tex("ring_bl_cyan");
    private static final ResourceLocation RING_BL_RED = tex("ring_bl_red");
    private static final ResourceLocation RING_TR_CYAN = tex("ring_tr_cyan");
    private static final ResourceLocation RING_TR_RED = tex("ring_tr_red");

    private static ResourceLocation tex(String name) {
        return ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, BASE + name + ".png");
    }

    /* ---------------- 状态 ---------------- */

    /** 当前是否在显示。 */
    private static boolean active;
    /** 绑定的星斗场会话号：0 = 延迟阶段（还没有场次），> 0 = 已绑定本场。 */
    private static int sid = NetHackerFxPayload.SID_NONE;
    /** true = 守方（红），false = 攻方（青蓝）。 */
    private static boolean red;
    /** 过渡出现段的起始时刻。 */
    private static long startNanos;
    /** 过渡出现段时长（秒）。 */
    private static float delaySec = 1.0f;
    /** 本份 HUD 是否已经进入过星斗场界面（用于「退出后自动关闭」判定）。 */
    private static boolean sawArenaScreen;

    private NetHackerFrameHud() {
    }

    /* ---------------- 服务端指令 ---------------- */

    /** 收到服务端下发的显示屏指令（客户端主线程）。 */
    public static void onPayload(NetHackerFxPayload payload) {
        if (payload == null) {
            return;
        }
        if (payload.sid() == NetHackerFxPayload.SID_CLOSE) {
            reset();
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        sid = payload.sid();
        red = payload.role() == NetHackerFxPayload.ROLE_DEFENDER;
        delaySec = Math.max(0.1f, payload.delayTicks() / 20.0f);
        startNanos = System.nanoTime();
        sawArenaScreen = mc.screen instanceof ArenaScreen;
        active = true;
    }

    /**
     * 星斗场界面打开时把会话号绑上（{@code ArenaOpenPayload} 处理后调用）。
     *
     * <p>玩家目标走延迟：显示屏在延迟阶段是 {@code sid = 0}，进星斗场后绑到本场，
     * 这样 {@code ArenaClosePayload(sid)} 能精确关掉它。</p>
     */
    public static void bindArena(int arenaSid) {
        if (!active || arenaSid <= 0) {
            return;
        }
        if (sid <= NetHackerFxPayload.SID_NONE) {
            sid = arenaSid;
        }
        sawArenaScreen = true;
    }

    /** 决斗结束 / 取消：关闭显示屏（{@code arenaSid <= 0} 表示无条件关）。 */
    public static void stop(int arenaSid) {
        if (!active) {
            return;
        }
        if (arenaSid <= 0 || sid <= NetHackerFxPayload.SID_NONE || sid == arenaSid) {
            reset();
        }
    }

    /** 无条件关闭。 */
    public static void stopAll() {
        reset();
    }

    public static boolean isActive() {
        return active;
    }

    private static void reset() {
        active = false;
        sid = NetHackerFxPayload.SID_NONE;
        red = false;
        startNanos = 0L;
        delaySec = 1.0f;
        sawArenaScreen = false;
    }

    /* ---------------- 渲染 ---------------- */

    /** 世界里（还没打开星斗场）：叠在世界 HUD 之上。 */
    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        if (!active) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof ArenaScreen) {
            // 星斗场界面自己会盖住这一层 → 交给下面的 ScreenEvent 画，避免双画
            sawArenaScreen = true;
            return;
        }
        render(event.getGuiGraphics(), mc, event.getPartialTick().getGameTimeDeltaPartialTick(true));
    }

    /** 星斗场界面里：ScreenEvent.Render.Post 在最顶层，画的是同一份显示屏。 */
    @SubscribeEvent
    public static void onScreenRender(ScreenEvent.Render.Post event) {
        if (!active) {
            return;
        }
        if (!(event.getScreen() instanceof ArenaScreen)) {
            return;
        }
        sawArenaScreen = true;
        render(event.getGuiGraphics(), Minecraft.getInstance(), event.getPartialTick());
    }

    /** 退出世界：清空所有状态，绝不留残影。 */
    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        reset();
    }

    private static void render(GuiGraphics g, Minecraft mc, float partial) {
        if (mc == null || mc.getWindow() == null) {
            return;
        }
        int w = mc.getWindow().getGuiScaledWidth();
        int h = mc.getWindow().getGuiScaledHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        float elapsed = startNanos == 0L ? 0f : (System.nanoTime() - startNanos) / 1_000_000_000f;

        // 防泄漏 ①：延迟阶段（sid=0）一直没进星斗场 → 超时关掉
        if (!sawArenaScreen && elapsed > delaySec + DELAY_TIMEOUT_EXTRA) {
            reset();
            return;
        }
        // 防泄漏 ②：进过星斗场、现在又退出来了 → 自动关闭
        //   ★ 按 ESC 打开的是 ArenaPauseScreen（不是 ArenaScreen），此时仍在决斗中，
        //     绝不能清空：清了就再也画不回来。暂停界面一律排除。
        if (sawArenaScreen
                && !(mc.screen instanceof ArenaScreen || mc.screen instanceof ArenaPauseScreen)) {
            reset();
            return;
        }

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        try {
            if (elapsed < delaySec) {
                // ---- 过渡出现段：40 帧精灵表 ----
                float progress = Math.max(0f, elapsed / delaySec);
                int frame = Mth.clamp((int) (progress * FRAME_COUNT), 0, FRAME_COUNT - 1);
                int u = (frame % COLS) * FRAME_W;
                int v = (frame / COLS) * FRAME_H;
                g.blit(red ? FRAMES_RED : FRAMES_CYAN, 0, 0, w, h,
                        u, v, FRAME_W, FRAME_H, SHEET_W, SHEET_H);
            } else {
                // ---- 稳态：全屏底框 + 双圆环旋转 ----
                g.blit(red ? STEADY_RED : STEADY_CYAN, 0, 0, w, h,
                        0f, 0f, FRAME_W, FRAME_H, FRAME_W, FRAME_H);
                float t = elapsed - delaySec;
                drawRing(g, red ? RING_BL_RED : RING_BL_CYAN,
                        RING_BL_CX, RING_BL_CY, RING_BL_SIZE, angleAt(RING_BL_SPEED, t), w, h);
                drawRing(g, red ? RING_TR_RED : RING_TR_CYAN,
                        RING_TR_CX, RING_TR_CY, RING_TR_SIZE, angleAt(RING_TR_SPEED, t), w, h);
            }

            // ★ 用户要求：骇客稳态时把星斗场「攻防环 / 倒计时环」搬进框的左下 / 右上科幻圆环内。
            //   必须画在科幻框**之上**（本条链路在 Screen 自身渲染之后），否则会被右上
            //   ring_tr 的实心图案盖住；ArenaBattleRenderer 在 isActive() 时跳过原位绘制，不会重复画。
            if (elapsed >= delaySec && mc.screen instanceof ArenaScreen arena) {
                arena.renderHackerRings(g, partial);
            }
        } finally {
            // 不污染后续 UI：颜色恢复默认、关掉混合
            g.setColor(1f, 1f, 1f, 1f);
            RenderSystem.disableBlend();
        }
    }

    /**
     * 画一个「保持正圆」的旋转圆环。
     *
     * <p>边长取 {@code min(按宽的等比, 按高的等比)} —— 直接用 {@code w * (72/480)} 在非 16:9
     * 屏幕上会把正圆压扁。圆心用归一化坐标乘当前画布尺寸定位。</p>
     */
    private static void drawRing(GuiGraphics g, ResourceLocation texture,
                                 float cxNorm, float cyNorm, float srcSize, float rotDeg,
                                 int w, int h) {
        float size = Math.min(w * (srcSize / BASE_W), h * (srcSize / BASE_H));
        if (size < 1f) {
            return;
        }
        float cx = cxNorm * w;
        float cy = cyNorm * h;
        PoseStack pose = g.pose();
        pose.pushPose();
        pose.translate(cx, cy, 0f);
        pose.mulPose(Axis.ZP.rotationDegrees(rotDeg));
        pose.translate(-size / 2f, -size / 2f, 0f);
        int s = Math.max(1, Math.round(size));
        int src = Math.round(srcSize);
        g.blit(texture, 0, 0, s, s, 0f, 0f, src, src, src, src);
        pose.popPose();
    }

    /* ---------------- 只读几何 helper（供星斗场 HUD 把双圆环搬进科幻框） ---------------- */

    /**
     * 左下科幻圆环的屏幕几何 {@code {cx, cy, 直径}}（像素；未激活/尺寸非法返回 {@code null}）。
     *
     * <p>与 {@link #drawRing} 用同一套公式：边长取 {@code min(按宽的等比, 按高的等比)}，
     * 圆心是归一化坐标乘画布尺寸 —— 保证搬进框里的星斗场圆环与贴图圆环严格同心同径，
     * 不在这里重复硬编码 62/480、72/480 之类的数字。</p>
     */
    public static float[] leftRingFrame(int w, int h) {
        return ringFrame(RING_BL_CX, RING_BL_CY, RING_BL_SIZE, w, h);
    }

    /** 右上科幻圆环的屏幕几何 {@code {cx, cy, 直径}}（像素；非法尺寸返回 {@code null}）。 */
    public static float[] rightRingFrame(int w, int h) {
        return ringFrame(RING_TR_CX, RING_TR_CY, RING_TR_SIZE, w, h);
    }

    private static float[] ringFrame(float cxNorm, float cyNorm, float srcSize, int w, int h) {
        if (w <= 0 || h <= 0) {
            return null;
        }
        float size = Math.min(w * (srcSize / BASE_W), h * (srcSize / BASE_H));
        if (size < 1f) {
            return null;
        }
        return new float[] { cxNorm * w, cyNorm * h, size };
    }

    /**
     * 旋转角度（度）：速度从 0 在 {@link #RAMP} 秒内线性加速到 {@code speed}（度/秒），之后匀速。
     *
     * <pre>
     * t &lt;  RAMP : angle = 0.5 · speed · t² / RAMP        （角速度 = speed · t / RAMP，0 起线性增长）
     * t &gt;= RAMP : angle = 0.5 · speed · RAMP + speed · (t − RAMP)
     * </pre>
     *
     * <p>两段在 {@code t = RAMP} 处位置与速度都连续，不会「突然开始转」。</p>
     */
    private static float angleAt(float speedDegPerSec, float t) {
        if (t <= 0f) {
            return 0f;
        }
        if (t < RAMP) {
            return 0.5f * speedDegPerSec * t * t / RAMP;
        }
        return 0.5f * speedDegPerSec * RAMP + speedDegPerSec * (t - RAMP);
    }
}
