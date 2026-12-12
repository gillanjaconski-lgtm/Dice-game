package com.besson.dice_game.client.arena;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.battle.BattleHand;
import com.besson.dice_game.battle.BattleState;
import com.besson.dice_game.client.render.ScreenChromeRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

/**
 * 星斗场 HUD：双圆环（左下能量 / 右上倒计时）、准备按钮、顶部字幕、守方抉择按钮。
 *
 * <p>坐标通过 {@link Rects} 回调取得，这样 HUD 不依赖 Screen 的布局实现。</p>
 */
public final class ArenaHud {

    /** 布局查询：返回元素像素矩形 {x, y, w, h} */
    public interface Rects {
        float[] rect(String id);
    }

    private static final String BASE = "textures/gui/arena2/";

    /** 贴图 ResourceLocation 缓存：每帧都 fromNamespaceAndPath 会白白新建大量对象 */
    private static final java.util.Map<String, ResourceLocation> TEX_CACHE = new java.util.HashMap<>();

    private final BattleState S;
    private final BattleHand hand;
    private final Rects rects;
    private final Font font;
    private final ArenaRingHud ringHud = new ArenaRingHud();

    public ArenaHud(BattleState state, BattleHand hand, Rects rects) {
        this.S = state;
        this.hand = hand;
        this.rects = rects;
        this.font = Minecraft.getInstance().font;
    }

    /** 新回合或重启演出时重置圆环本地动画状态 */
    public void resetRings() {
        ringHud.reset();
    }

    private static ResourceLocation tex(String path) {
        String full = BASE + path + ".png";
        return TEX_CACHE.computeIfAbsent(full,
                p -> ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, p));
    }

    /** Kenney 像素素材（arena3 目录） */
    private static ResourceLocation tex3(String path) {
        String full = "textures/gui/arena3/" + path + ".png";
        return TEX_CACHE.computeIfAbsent(full,
                p -> ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, p));
    }

    private void blit3(GuiGraphics g, String path, float[] r, float scale) {
        int w = Math.max(1, Math.round(r[2] * scale));
        int h = Math.max(1, Math.round(r[3] * scale));
        int x = Math.round(r[0] + (r[2] - w) / 2f);
        int y = Math.round(r[1] + (r[3] - h) / 2f);
        g.blit(tex3(path), x, y, 0f, 0f, w, h, w, h);
    }

    private void blit(GuiGraphics g, String path, float[] r, float scale) {
        int w = Math.max(1, Math.round(r[2] * scale));
        int h = Math.max(1, Math.round(r[3] * scale));
        int x = Math.round(r[0] + (r[2] - w) / 2f);
        int y = Math.round(r[1] + (r[3] - h) / 2f);
        g.blit(tex(path), x, y, 0f, 0f, w, h, w, h);
    }

    // ------------------------------------------------------------------
    // 左下角：己方立体分段能量圆环 & 右上角：固定青色倒计时圆环
    // ------------------------------------------------------------------

    /** 绘制左下角己方立体分段能量圆环（攻红 / 守蓝，仅备战与准备阶段可见，不显示对方槽）。 */
    public void renderEnergyRing(GuiGraphics g, int width, int height) {
        if (S.phase != BattleState.Phase.PLAY && S.phase != BattleState.Phase.READY) {
            return;
        }
        int maxPts = S.playerIsAttacker
                ? (S.atkMaxPts > 0 ? S.atkMaxPts : S.pointsMax)
                : (S.defMaxPts > 0 ? S.defMaxPts : S.pointsMax);
        int usedPts = S.playerIsAttacker
                ? (S.atkMaxPts > 0 ? Math.max(S.usedPoints, S.atkUsedPts) : S.usedPoints)
                : (S.defMaxPts > 0 ? Math.max(S.usedPoints, S.defUsedPts) : S.usedPoints);
        ringHud.renderEnergyRing(g, ringRect("energy_ring", width, height), width, height,
                S.playerIsAttacker, Math.max(1, maxPts), Math.max(0, usedPts), S.pipFx);
    }

    /** 绘制右上角固定青色倒计时圆环（顺时针减少，环内显具体剩余时间）。 */
    public void renderTimerRing(GuiGraphics g, int width, int height,
                                float remainRatio, int displaySec, String label, int idlePenaltyStacks) {
        ringHud.renderTimerRing(g, font, ringRect("timer_ring", width, height), width, height,
                remainRatio, displaySec, label, idlePenaltyStacks);
    }

    /* ---------------- 网络骇客科幻框：圆环搬进科幻圆环 ---------------- */

    /** 骇客框左下圆环内「攻防环」直径系数（相对科幻圆环直径：完整落在内圈、不遮外圈）。 */
    private static final float HACKER_ENERGY_K = 0.40f;
    /** 骇客框右上圆环内「倒计时环」直径系数（相对科幻圆环直径：留出环身图案，不溢出外圈）。 */
    private static final float HACKER_TIMER_K = 0.60f;

    /**
     * 圆环矩形：默认走 {@link ArenaMetrics}（{@code rects.rect}）。
     *
     * <p>网络骇客科幻框激活时（{@link NetHackerFrameHud#isActive()}）：把攻防环搬到框的
     * <b>左下圆环圆心</b>、倒计时环搬到<b>右上圆环圆心</b>，直径取
     * {@code min(原直径, 科幻圆环直径 × 系数)} —— 只缩小不放大，保证完整落在圆环内部、
     * 既不遮挡也不溢出外圈。非骇客对局完全走原分支，位置与大小一字不变。</p>
     */
    private float[] ringRect(String id, int width, int height) {
        float[] r = rects.rect(id);
        if (!NetHackerFrameHud.isActive()) {
            return r;
        }
        boolean timer = "timer_ring".equals(id);
        float[] frame = timer
                ? NetHackerFrameHud.rightRingFrame(width, height)
                : NetHackerFrameHud.leftRingFrame(width, height);
        if (frame == null) {
            return r;
        }
        float d = Math.min(Math.min(r[2], r[3]), frame[2] * (timer ? HACKER_TIMER_K : HACKER_ENERGY_K));
        return new float[] { frame[0] - d * 0.5f, frame[1] - d * 0.5f, d, d };
    }

    // ------------------------------------------------------------------
    // 准备按钮
    // ------------------------------------------------------------------

    /** 右下角「准备！」按钮真实视觉与命中矩形 {x, y, w, h}（绘制与点击共用，避免错位）。 */
    public float[] confirmButtonRect() {
        float[] r = rects.rect("btn");
        float k = 1.6f;
        return new float[]{
                r[0] + r[2] * (1f - k) / 2f,
                r[1] + r[3] * (1f - k) / 2f,
                r[2] * k,
                r[3] * k
        };
    }

    /** 判断光标是否落在「准备！」圆形按钮命中区内。 */
    public boolean isOverConfirmButton(double mx, double my) {
        float[] big = confirmButtonRect();
        float cx = big[0] + big[2] * 0.5f;
        float cy = big[1] + big[3] * 0.5f;
        float rad = Math.min(big[2], big[3]) * 0.5f;
        double dx = mx - cx;
        double dy = my - cy;
        return dx * dx + dy * dy <= (double) rad * rad;
    }

    /**
     * scale 由 Screen 侧做按压插值后传入（1.0 = 常态，小于 1 = 按下）。外圆绝对静止，仅内部文字倾斜光学居中。
     *
     * @param koiBakkaiMode      锦鲤爆回准备状态（0 = 未开启，1 = 爆回，2 = 金色强化）——★ 2026-12 起由长按本按钮开启
     * @param koiBakkaiAvailable 是否满足爆回条件（满足时长按 1.0s 开启爆回，并替换掉投掷功能）
     * @param koiCaQueued        是否已预约「必杀」（CA）
     */
    public void renderButton(GuiGraphics g, int mx, int my, float sc, float holdProgress, int throwStage,
                             int koiBakkaiMode, boolean koiBakkaiAvailable, boolean koiCaQueued) {
        if (S.phase != BattleState.Phase.PLAY) {
            return;
        }
        float[] big = confirmButtonRect();
        boolean hover = isOverConfirmButton(mx, my);
        float cx = big[0] + big[2] * 0.5f;
        float cy = big[1] + big[3] * 0.5f;
        float rad = Math.min(big[2], big[3]) * 0.5f;
        String mainWord;
        String sub;
        int baseCol;
        if (koiCaQueued) {
            mainWord = "必杀";
            sub = null;
            baseCol = 0xFFFFD54F;
        } else if (koiBakkaiMode >= 2) {
            mainWord = "招式";
            sub = "金";
            baseCol = 0xFFFFC107;
        } else if (koiBakkaiMode == 1) {
            mainWord = "招式";
            sub = null;
            baseCol = 0xFFFF7043;
        } else {
            // ★ 2026-12：可以启用爆回时<b>不改准备按钮文案</b>（原「准备」+ 原副标），
            //   只保留金色外框特效提示「长按可开爆回」。
            mainWord = throwStage == 2 ? "蓄力投" : (throwStage == 1 ? "投掷" : "准备");
            sub = throwStage == 2 ? "130%" : (throwStage == 1 ? "115%" : null);
            baseCol = throwStage == 2 ? 0xFFFF9800 : (throwStage == 1 ? 0xFFE65100 : ScreenChromeRenderer.PINK);
        }
        ScreenChromeRenderer.drawTiltedActionOrb(g, font, cx, cy, rad,
                mainWord, "！", sub,
                baseCol, ScreenChromeRenderer.LIME,
                ScreenChromeRenderer.TEXT_WHITE, ScreenChromeRenderer.LIME_TEXT,
                hover, sc);
        if (koiBakkaiMode <= 0 && koiBakkaiAvailable) {
            // 可以启用爆回：只在按钮外围画一圈金色描边（与守方闪避按钮同款），文案保持原样
            drawGoldOutline(g, cx, cy, rad * sc);
        }
        if (holdProgress > 0.001f) {
            drawHoldProgressRing(g, cx, cy, rad + 4f, holdProgress, 0xFFFFD54F);
        }
    }

    /** 在按钮外围绘制平滑增长（0→1）的环形长按进度条。 */
    public static void drawHoldProgressRing(GuiGraphics g, float cx, float cy, float radius,
                                            float progress, int argb) {
        float p = Math.max(0f, Math.min(1f, progress));
        int segs = 48;
        int active = Math.max(1, Math.round(segs * p));
        for (int i = 0; i < segs; i++) {
            double a = -Math.PI * 0.5D + (Math.PI * 2.0D * i) / segs;
            int px = Math.round(cx + (float) Math.cos(a) * radius);
            int py = Math.round(cy + (float) Math.sin(a) * radius);
            int col = i < active ? argb : 0x55000000;
            g.fill(px - 2, py - 2, px + 2, py + 2, col);
        }
    }

    // ------------------------------------------------------------------
    // 锦鲤：爆回期间衔接 CA 的无文案按钮
    // （★ 2026-12：原「爆回准备小按钮」已删除 —— 改为长按准备按钮开启爆回）
    // ------------------------------------------------------------------

    /** 准备按钮<b>左侧</b>的小按钮命中矩形 {x, y, w, h}（仅爆回期间衔接 CA 用）。 */
    public float[] koiBakkaiButtonRect() {
        float[] big = confirmButtonRect();
        float d = Math.max(20f, Math.min(big[2], big[3]) * 0.42f);
        float cx = big[0] - d * 0.5f - 8f;
        float cy = big[1] + big[3] * 0.5f;
        return new float[]{cx - d * 0.5f, cy - d * 0.5f, d, d};
    }

    /** 光标是否落在 CA 衔接小按钮上。 */
    public boolean isOverKoiBakkaiButton(double mx, double my) {
        float[] r = koiBakkaiButtonRect();
        double cx = r[0] + r[2] * 0.5D;
        double cy = r[1] + r[3] * 0.5D;
        double rad = Math.min(r[2], r[3]) * 0.5D;
        double dx = mx - cx;
        double dy = my - cy;
        return dx * dx + dy * dy <= rad * rad;
    }

    /** 爆回动画期间的「衔接 CA」无文案按钮（消耗 18 方块值）。 */
    public void renderKoiCaButton(GuiGraphics g, int mx, int my, boolean visible) {
        if (!visible) {
            return;
        }
        float[] r = koiBakkaiButtonRect();
        float cx = r[0] + r[2] * 0.5f;
        float cy = r[1] + r[3] * 0.5f;
        float rad = Math.min(r[2], r[3]) * 0.5f;
        boolean hover = isOverKoiBakkaiButton(mx, my);
        ScreenChromeRenderer.drawTiltedActionOrb(g, font, cx, cy, rad,
                "", "", null,
                0xFF8E24AA, 0xFFE1BEE7,
                ScreenChromeRenderer.TEXT_WHITE, ScreenChromeRenderer.TEXT_WHITE,
                hover, hover ? 1.05f : 1f);
    }
    // ------------------------------------------------------------------
    // 顶部字幕
    // ------------------------------------------------------------------

    public void renderHint(GuiGraphics g, String text) {
        if (text == null) {
            return;
        }
        float[] r = rects.rect("hint");
        int x = Math.round(r[0]);
        int y = Math.round(r[1]);
        int w = Math.round(r[2]);
        int h = Math.round(r[3]);
        ScreenChromeRenderer.drawBox(g, x, y, w, h, 0xC4000000, ScreenChromeRenderer.INK, 2);
        g.drawCenteredString(font, text, x + w / 2, y + Math.max(2, (h - 8) / 2), ScreenChromeRenderer.TEXT_WHITE);
    }

    // ------------------------------------------------------------------
    // 守方抉择
    // ------------------------------------------------------------------

    /** {defX, defY, dodgeX, dodgeY, size} */
    public float[] choiceButtons(int width, int height) {
        // 按钮尺寸与位置保持原布局规范，并采用像素阶梯静态圆钮渲染
        float size = width * 0.115f;
        return new float[]{width * 0.42f, height * 0.78f, width * 0.58f, height * 0.78f, size};
    }

    /** 判断鼠标是否命中某个守方抉择圆形按钮。 */
    public static boolean isOverChoiceButton(double mx, double my, float cx, float cy, float size) {
        return ScreenChromeRenderer.hitCircle(mx, my, cx, cy, size * 0.5f);
    }

    /**
     * 两个按钮各自独立缩放：按哪个缩哪个。
     *
     * <p>★ 2026-12：原「锦鲤守方上下双半圆（上=闪避，下=进攻）」已删除 —— 闪避按钮恒为整圆，
     * 守方反攻（爆回）改为<b>长按闪避按钮 1.0s</b> 触发；满足条件且本场尚未用过爆回时
     * 给闪避按钮画一圈<b>金色描边</b>（样式同快捷栏旁主动技能冷却环就绪时的金色外描边）。</p>
     *
     * @param koiCounterAvailable 是否可触发守方反攻（锦鲤 + 龙鳞 ≥ 3 + 本场未用过爆回）
     * @param koiAttackHoldProgress 长按闪避按钮的反攻进度（0~1，0 = 未按住）
     */
    public void renderChoice(GuiGraphics g, int mx, int my, int width, int height,
                             float defScale, float dodgeScale,
                             boolean koiCounterAvailable, float koiAttackHoldProgress) {
        if (S.phase != BattleState.Phase.CHOOSE || S.playerIsAttacker) {
            return;
        }
        float[] b = choiceButtons(width, height);
        drawChoiceButton(g, b[0], b[1], b[4], "防御", false, mx, my, defScale);
        drawChoiceButton(g, b[2], b[3], b[4], "闪避", true, mx, my, dodgeScale);
        if (koiCounterAvailable) {
            boolean hover = isOverChoiceButton(mx, my, b[2], b[3], b[4]);
            drawGoldOutline(g, b[2], b[3], Math.max(12f, b[4] * 0.5f * dodgeScale * (hover ? 1.03f : 1f)));
        }
        if (koiAttackHoldProgress > 0.001f) {
            drawHoldProgressRing(g, b[2], b[3], b[4] * 0.5f + 4f, koiAttackHoldProgress, 0xFFFFD54F);
        }
    }

    /**
     * 金色外描边：与快捷栏旁「主动技能冷却环」就绪时的金色发光完全同款 ——
     * 静态（无脉动）、半透明 {@code 0x66} 的 {@code #FFD75E}、环宽 1.4px，画在圆钮自带 3px 黑框之外。
     *
     * @param radius 圆钮本体半径（不含自带的 3px 黑框）
     */
    public static void drawGoldOutline(GuiGraphics g, float cx, float cy, float radius) {
        double rIn = radius + 3.0D + 0.8D;
        double rOut = radius + 3.0D + 2.2D;
        int color = 0x66FFD75E;
        int x0 = (int) Math.floor(cx - rOut);
        int y0 = (int) Math.floor(cy - rOut);
        int x1 = (int) Math.ceil(cx + rOut);
        int y1 = (int) Math.ceil(cy + rOut);
        for (int py = y0; py < y1; py++) {
            for (int px = x0; px < x1; px++) {
                double dx = px + 0.5D - cx;
                double dy = py + 0.5D - cy;
                double d2 = dx * dx + dy * dy;
                if (d2 <= rOut * rOut && d2 >= rIn * rIn) {
                    g.fill(px, py, px + 1, py + 1, color);
                }
            }
        }
    }

    private void drawChoiceButton(GuiGraphics g, float cx, float cy, float size,
                                  String mainWord, boolean dodge, int mx, int my, float sc) {
        boolean hover = isOverChoiceButton(mx, my, cx, cy, size);
        String sub = dodge ? (S.atkDice == 6 ? "=6" : ">" + S.atkDice) : null;
        int baseCol = dodge ? ScreenChromeRenderer.BLUE : ScreenChromeRenderer.PINK;
        ScreenChromeRenderer.drawTiltedActionOrb(g, font, cx, cy, size * 0.5f,
                mainWord, "！", sub,
                baseCol, ScreenChromeRenderer.LIME,
                ScreenChromeRenderer.TEXT_WHITE, ScreenChromeRenderer.LIME_TEXT,
                hover, sc * (hover ? 1.03f : 1f));
    }
}
