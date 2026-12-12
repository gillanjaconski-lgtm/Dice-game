package com.besson.dice_game.client.shop;

import net.minecraft.client.gui.GuiGraphics;

/**
 * 商店类界面的**出场动画**（用户 2026-11-22 要求）。
 *
 * <p>效果：面板从屏幕中心「扁着」出现，0.5 秒内沿 X/Y 迅速展开到正常比例 —— 像是整块 GUI 被拉开。</p>
 *
 * <h2>为什么用 pose 缩放而不是逐元素插值</h2>
 * <p>商店页使用固定生产布局；
 * 对整屏做一次 {@code pushPose/scale/popPose}，所有元素（含文字、物品图标）一起缩放，天然一致。</p>
 *
 * <h2>用法</h2>
 * <pre>
 *   init():   ShopIntro.begin(this);
 *   render(): if (ShopIntro.apply(g, this, panelRect)) { ...画面板与内容... } ShopIntro.end(g, this);
 * </pre>
 * <p>更简单的写法是用 {@link #push(GuiGraphics, Object, float[])} / {@link #pop(GuiGraphics)}。</p>
 */
public final class ShopIntro {

    /** 动画时长（秒）。先快后慢约 0.35s。 */
    public static final float DURATION = 0.35f;

    /** 起始横向缩放：★ 2026-11-22 用户要求「上下展开、横向不变」→ 恒为 1.0 */
    private static final float FROM_SCALE_X = 1.00f;
    /** 起始纵向缩放（压得很扁，接近一条线）。 */
    private static final float FROM_SCALE_Y = 0.06f;

    /** 当前实例（同一时刻只有一个商店界面在屏上）。 */
    private static Object owner;
    private static long startNanos;

    private ShopIntro() {
    }

    /** 界面 {@code init()} 里调用：以该界面实例为 owner 重新计时。 */
    public static void begin(Object screen) {
        owner = screen;
        startNanos = System.nanoTime();
    }

    /** 当前进度 0..1（超过时长返回 1）。 */
    public static float progress() {
        if (owner == null || startNanos == 0L) {
            return 1f;
        }
        float t = (System.nanoTime() - startNanos) / 1_000_000_000f / DURATION;
        return Math.max(0f, Math.min(1f, t));
    }

    /** 动画是否还在进行（用于决定是否要 pushPose）。 */
    public static boolean active(Object screen) {
        return owner == screen && progress() < 1f;
    }

    /**
     * 按当前进度围绕 {@code centerRect}（通常是面板矩形）中心缩放绘制坐标系。
     *
     * @return true = 已 push（调用方必须在绘制结束后调 {@link #pop(GuiGraphics)}）；false = 未做任何事
     */
    public static boolean push(GuiGraphics g, Object screen, float[] centerRect) {
        if (!active(screen)) {
            owner = screen;      // 动画已结束：保持 owner，避免每次 render 都判断失败
            return false;
        }
        float t = progress();
        // easeOutQuint：先快后慢，展开更利落
        float ease = 1f - (float) Math.pow(1f - t, 5);
        float sx = FROM_SCALE_X + (1f - FROM_SCALE_X) * ease;
        float sy = FROM_SCALE_Y + (1f - FROM_SCALE_Y) * ease;
        float cx = centerRect[0] + centerRect[2] / 2f;
        float cy = centerRect[1] + centerRect[3] / 2f;
        g.pose().pushPose();
        g.pose().translate(cx, cy, 0f);
        g.pose().scale(sx, sy, 1f);
        g.pose().translate(-cx, -cy, 0f);
        return true;
    }

    /** 与 {@link #push} 配对（只在 push 返回 true 时调用）。 */
    public static void pop(GuiGraphics g) {
        g.pose().popPose();
    }

    /** 界面关闭/切页时清掉，避免下一个界面继承旧进度。 */
    public static void reset() {
        owner = null;
        startNanos = 0L;
    }
}