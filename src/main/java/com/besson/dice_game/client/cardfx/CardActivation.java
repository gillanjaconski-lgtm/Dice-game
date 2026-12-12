package com.besson.dice_game.client.cardfx;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * 效果牌的使用动画：<b>把原版不死图腾那段代码整段搬进模组</b>，只把「图腾」换成「用到的那张牌」。
 *
 * <p>原版出处（1.21.1）：</p>
 * <ul>
 *   <li>{@code net.minecraft.client.renderer.GameRenderer#displayItemActivation(ItemStack)}
 *       —— 记下物品、重置 40 tick 计时、随机一个水平/垂直偏移；</li>
 *   <li>{@code net.minecraft.client.renderer.GameRenderer#renderItemActivationAnimation(GuiGraphics, float)}
 *       —— 真正的动画：一条五次多项式做纵向缓动，绕 Y 轴转 900°·|sin|，X/Z 各按 cos(f·8) 摆 6°，
 *       缩放从 50 到 225 之间来回，最后用 {@code ItemRenderer#renderStatic} 画在屏幕中央。</li>
 * </ul>
 *
 * <p>本类把那两段逻辑原样抄过来（数学部分一字未改，变量名保留原版风格），区别只有三点：</p>
 * <ol>
 *   <li>物品由 {@link CardFx} 传进来，是效果牌而不是图腾；</li>
 *   <li>不用 tick 计数，改为记录起始毫秒数、渲染时按真实时间算进度——不占用任何 tick 事件；</li>
 *   <li>绘制挂在 {@code RenderGuiEvent.Post} 上，由 {@code GuiGraphics} 画。</li>
 * </ol>
 *
 * <p>下方的 {@code ANIMATION_LENGTH_MILLIS}、{@code SCALE_*_}、{@code SPIN_DEGREES}、
 * {@code TILT_DEGREES}、{@code FLY_OUT_} 都是留给后续调参的旋钮，改这几个常量就能改动画手感。</p>
 */
public final class CardActivation {

    // ------------------------------------------------------------------ 可调参数
    /** 动画基准总时长（原版 40 tick = 2000 ms，现基准 1500 ms；3s 内连用每次减少 500 ms，最多减少 1000 ms） */
    public static final long ANIMATION_LENGTH_MILLIS = 1500L;
    /** 连击判定窗口（毫秒） */
    private static final long COMBO_WINDOW_MILLIS = 3000L;
    /** 每次连击减少的动画时长（毫秒） */
    private static final long COMBO_STEP_REDUCTION_MILLIS = 500L;
    /** 最大连击减时档位（2 档 → 最多减少 1000 ms，最低 500 ms） */
    private static final int MAX_COMBO_LEVEL = 2;
    /** 基础缩放（原版 50.0F） */
    public static final float SCALE_BASE = 75.0F;
    /** 呼吸缩放的幅度（原版 175.0F） */
    public static final float SCALE_SWING = 100.0F;
    /** 绕 Y 轴的总旋转度数（原版 900.0F） */
    public static final float SPIN_DEGREES = 360.0F;
    /** X / Z 摆动度数（原版 6.0F） */
    public static final float TILT_DEGREES = 6.0F;
    /** 距屏幕中心的横向/纵向漂移系数（0 = 死钉在正中，§71 改为 0） */
    public static final float FLY_OUT_SCALE = 0.0F;
    /** 亮度：15728880 = 15 级天光 + 15 级方块光 */
    private static final int FULL_BRIGHT = 15728880;
    // ---------------------------------------------------------------------------

    private static ItemStack item = ItemStack.EMPTY;
    private static long startMillis;
    private static long lastTriggerMillis;
    private static int comboLevel;
    private static long currentDurationMillis = ANIMATION_LENGTH_MILLIS;
    private static float offX;
    private static float offY;

    private CardActivation() {
    }

    /** 原版 {@code displayItemActivation}：开始播一次动画（含 3s 内连用递增缩减） */
    public static void display(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (lastTriggerMillis > 0L && now - lastTriggerMillis <= COMBO_WINDOW_MILLIS) {
            comboLevel = Math.min(MAX_COMBO_LEVEL, comboLevel + 1);
        } else {
            comboLevel = 0;
        }
        lastTriggerMillis = now;
        currentDurationMillis = ANIMATION_LENGTH_MILLIS - comboLevel * COMBO_STEP_REDUCTION_MILLIS;

        item = stack;
        startMillis = now;
        Minecraft mc = Minecraft.getInstance();
        offX = (mc.level == null ? 0.5F : mc.level.random.nextFloat()) * 2.0F - 1.0F;
        offY = (mc.level == null ? 0.5F : mc.level.random.nextFloat()) * 2.0F - 1.0F;
    }

    public static void clear() {
        item = ItemStack.EMPTY;
        lastTriggerMillis = 0L;
        comboLevel = 0;
        currentDurationMillis = ANIMATION_LENGTH_MILLIS;
    }

    public static boolean active() {
        return !item.isEmpty()
                && System.currentTimeMillis() - startMillis < currentDurationMillis;
    }

    /** 原版 {@code renderItemActivationAnimation} 的等价实现 */
    public static void render(GuiGraphics g) {
        if (!active()) {
            if (!item.isEmpty()) {
                item = ItemStack.EMPTY;
            }
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return;
        }

        float elapsed = (float) (System.currentTimeMillis() - startMillis);
        float f = elapsed / (float) currentDurationMillis;   // 原版：(40 - ticks + partial) / 40
        if (f >= 1.0F) {
            item = ItemStack.EMPTY;
            return;
        }

        // 原版缓动：f^2、f^3 的多项式，前段冲出去再拉回来
        float f1 = f * f;
        float f2 = f * f1;
        float f3 = 10.25F * f2 * f1 - 24.95F * f1 * f1 + 25.5F * f2 - 13.8F * f1 + 4.0F * f;
        float f4 = f3 * (float) Math.PI;

        float dx = offX * (float) (g.guiWidth() / 4) * FLY_OUT_SCALE;
        float dy = offY * (float) (g.guiHeight() / 4) * FLY_OUT_SCALE;

        PoseStack pose = new PoseStack();
        pose.pushPose();
        pose.translate(
                (float) (g.guiWidth() / 2) + dx * Mth.abs(Mth.sin(f4 * 2.0F)),
                (float) (g.guiHeight() / 2) + dy * Mth.abs(Mth.sin(f4 * 2.0F)),
                -50.0F);
        float scale = SCALE_BASE + SCALE_SWING * Mth.sin(f4);
        pose.scale(scale, -scale, scale);
        // 卡牌模型 display.fixed 含 Y=180° 旋转，补 180° 抵消，使最大展示帧（sin=1 → 360°）正面朝向玩家
        pose.mulPose(Axis.YP.rotationDegrees(180.0F + SPIN_DEGREES * Mth.abs(Mth.sin(f4))));
        pose.mulPose(Axis.XP.rotationDegrees(TILT_DEGREES * Mth.cos(f * 8.0F)));
        pose.mulPose(Axis.ZP.rotationDegrees(TILT_DEGREES * Mth.cos(f * 8.0F)));

        ItemStack shown = item;
        g.drawManaged(() -> mc.getItemRenderer()
                .renderStatic(shown, ItemDisplayContext.FIXED, FULL_BRIGHT,
                        net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY,
                        pose, g.bufferSource(), mc.level, 0));
        pose.popPose();
    }

    /** 只为可读性：原版动画用的就是图腾这个物品栈（本模组不用它，仅作说明） */
    static ItemStack vanillaReference() {
        return new ItemStack(Items.TOTEM_OF_UNDYING);
    }
}
