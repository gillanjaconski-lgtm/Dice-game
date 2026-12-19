package com.besson.dice_game.client.dice;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.client.BitmapFont;
import com.besson.dice_game.dice.DiceRollPayload;
import com.besson.dice_game.item.HeadDiceItem;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.model.SkullModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.SkullBlockRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.block.SkullBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.model.data.ModelData;

/**
 * 骰子演出（单骰 / 双骰）。
 *
 * <ol>
 *   <li>0.00~0.50s：静止展示空白骰</li>
 *   <li>0.50~1.50s：自转（0.1 加速 → 0.3 匀速 → 0.6 减速）+ 上浮下落</li>
 *   <li>1.50~2.00s：停留展示结果面；1.70s 播结果音效</li>
 *   <li>2.00~3.00s：方块消失 → 原始骰面、技能卡升级加成与最终点数</li>
 * </ol>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class DiceRollAnimation {

    // ===================== 可调参数 =====================

    private static float SIZE_RATIO = 0.20f;
    private static float CENTER_Y_RATIO = 0.22f;
    private static float LIFT_RATIO = 0.22f;

    private static float WAIT_BEFORE = 0.20f;
    private static float SPIN_TIME = 1.10f;
    private static float RESULT_DELAY = 0.20f;
    private static float WAIT_AFTER = 0.20f;
    private static float RESULT_SHOW = 1.00f;

    /** 动画是否仍在播放 */
    public static boolean isActive() {
        return active;
    }

    /** 是否已进入“点数大图”阶段 */
    public static boolean inResultPhase() {
        if (!active) {
            return false;
        }
        float t = (System.nanoTime() - start) / 1_000_000_000f;
        return t >= diceEnd();
    }

    private static float diceEnd() {
        return WAIT_BEFORE + SPIN_TIME + WAIT_AFTER;
    }

    private static float total() {
        return diceEnd() + RESULT_SHOW;
    }

    private static final float BASE_X = -30f;
    private static final float BASE_Y = 225f;

    private static float SPIN_MAX = 1800f;
    private static float RAMP_UP = 0.10f;
    private static float RAMP_HOLD = 0.30f;

    /** 双骰：两颗中心间距（相对单骰边长） */
    private static float TWO_GAP = 1.45f;
    /** 双骰：每颗的尺寸比例 */
    private static float TWO_SCALE = 0.78f;

    // ====================================================

    /** 骰面数字在结果大图中的高度（相对单颗骰面尺寸） */
    private static final float FACE_NUM_RATIO = 0.74f;
    /** 结算点数相对单颗骰面尺寸的高度 */
    private static final float SUM_NUM_RATIO = 0.50f;
    /** 骰面数字底部与总和顶部之间的间距（相对基础骰面尺寸） */
    private static final float SUM_GAP_RATIO = 0.08f;


    private static long start;
    private static int value;
    private static int second;
    private static int skillBonus;
    private static int resultTotal;
    private static ItemStack diceStack = ItemStack.EMPTY;
    private static SkullModel headModel;
    private static boolean active;
    private static boolean resultSoundPlayed;
    private static boolean resultFxSpawned;
    /** §86：是否已把「骰子演出结束」的放行信号发给服务端 */
    private static boolean settleSent;
    private static final java.util.List<float[]> PARTS = new java.util.ArrayList<>();
    private static final ResourceLocation STAR = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "textures/gui/arena2/star.png");

    private DiceRollAnimation() {
    }

    /** 从配置刷新可调参数（配置加载/重载时调用） */
    public static void applyConfig() {
        var c = com.besson.dice_game.Config.class;
        SIZE_RATIO = com.besson.dice_game.Config.f(
                com.besson.dice_game.Config.DICE_SIZE_RATIO, 0.20);
        CENTER_Y_RATIO = com.besson.dice_game.Config.f(
                com.besson.dice_game.Config.DICE_CENTER_Y, 0.22);
        LIFT_RATIO = com.besson.dice_game.Config.f(
                com.besson.dice_game.Config.DICE_LIFT, 0.22);
        TWO_GAP = com.besson.dice_game.Config.f(
                com.besson.dice_game.Config.DICE_TWO_GAP, 1.45);
        TWO_SCALE = com.besson.dice_game.Config.f(
                com.besson.dice_game.Config.DICE_TWO_SCALE, 0.78);
        WAIT_BEFORE = com.besson.dice_game.Config.f(
                com.besson.dice_game.Config.DICE_WAIT_BEFORE, 0.20);
        SPIN_TIME = com.besson.dice_game.Config.f(
                com.besson.dice_game.Config.DICE_SPIN_TIME, 1.10);
        RESULT_DELAY = com.besson.dice_game.Config.f(
                com.besson.dice_game.Config.DICE_RESULT_DELAY, 0.20);
        WAIT_AFTER = com.besson.dice_game.Config.f(
                com.besson.dice_game.Config.DICE_WAIT_AFTER, 0.20);
        RESULT_SHOW = com.besson.dice_game.Config.f(
                com.besson.dice_game.Config.DICE_RESULT_SHOW, 1.00);
        SPIN_MAX = com.besson.dice_game.Config.f(
                com.besson.dice_game.Config.DICE_SPIN_MAX, 1800);
        RAMP_UP = com.besson.dice_game.Config.f(
                com.besson.dice_game.Config.DICE_RAMP_UP, 0.10);
        RAMP_HOLD = com.besson.dice_game.Config.f(
                com.besson.dice_game.Config.DICE_RAMP_HOLD, 0.30);
    }

    public static void clearHeadModelCache() {
        headModel = null;
    }

    public static void begin(int v, int s) {
        begin(v, s, ItemStack.EMPTY);
    }

    public static void begin(int v, int s, ItemStack stack) {
        begin(new DiceRollPayload(v, s, stack));
    }

    public static void begin(DiceRollPayload payload) {
        value = Math.max(1, Math.min(10, payload.value()));
        second = Math.max(0, Math.min(10, payload.second()));
        skillBonus = Math.max(0, payload.skillBonus());
        resultTotal = Math.max(1, Math.min(20, payload.total()));
        ItemStack stack = payload.diceStack();
        diceStack = (stack == null || stack.isEmpty()) ? ItemStack.EMPTY : stack.copyWithCount(1);
        start = System.nanoTime();
        active = true;
        resultSoundPlayed = false;
        resultFxSpawned = false;
        settleSent = false;
        PARTS.clear();
    }

    public static void clear() {
        active = false;
        diceStack = ItemStack.EMPTY;
        PARTS.clear();
    }

    /**
     * §86：骰子转停、进入「点数大图」的瞬间给服务端一个放行信号。
     *
     * <p>服务端收到之前一格地块都不结算，所以玩家看到的顺序是「先看完骰子演出，再挨个弹地块」，
     * 而不是「骰子还在转，血已经回了」。信号只发一次；服务端另有 1.5 秒兜底，丢包也不会卡死。</p>
     */
    private static void notifyDiceSettled() {
        settleSent = true;
        com.besson.dice_game.net.ClientNet.send(
                new com.besson.dice_game.tile.TileStepAckPayload(-1L));
    }

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        if (!active) {
            return;
        }
        float t = (System.nanoTime() - start) / 1_000_000_000f;
        if (t >= total()) {
            active = false;
            return;
        }

        GuiGraphics g = event.getGuiGraphics();
        Minecraft mc = Minecraft.getInstance();
        int w = mc.getWindow().getGuiScaledWidth();
        int h = mc.getWindow().getGuiScaledHeight();

        float size = Math.min(w, h) * SIZE_RATIO;
        float cx = w / 2f;
        float baseCy = h * CENTER_Y_RATIO;
        boolean twin = second > 0;

        if (!resultSoundPlayed && t >= WAIT_BEFORE + SPIN_TIME + RESULT_DELAY) {
            resultSoundPlayed = true;
            var sound = DiceGameMod.SND_DICE_RESULT.get();
            if (sound != null) {
                mc.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance
                        .forUI(sound, 1.0f, 0.9f));
            }
        }

        if (t >= diceEnd()) {
            if (!settleSent) {
                notifyDiceSettled();
            }
            drawResult(g, cx, baseCy, size, twin, t - diceEnd());
            return;
        }

        boolean spinning = t >= WAIT_BEFORE && t < WAIT_BEFORE + SPIN_TIME;
        float spinAngle = spinAngle(t);
        float lift = spinning
                ? -(float) Math.sin(((t - WAIT_BEFORE) / SPIN_TIME) * Math.PI) * size * LIFT_RATIO
                : 0f;

        if (twin) {
            float gap = size * TWO_GAP * 0.5f;
            float s2 = size * TWO_SCALE;
            renderCube(g, cx - gap, baseCy + lift, s2, 0, spinAngle);
            renderCube(g, cx + gap, baseCy + lift, s2, 1, spinAngle + 40f);
        } else {
            renderCube(g, cx, baseCy + lift, size, 0, spinAngle);
        }
    }

    /** 旋转角：0.1 加速 → 0.3 匀速 → 剩余减速到 0 */
    private static float spinAngle(float t) {
        if (t < WAIT_BEFORE) {
            return 0f;
        }
        float st = Math.min(SPIN_TIME, t - WAIT_BEFORE);
        float down = Math.max(0.01f, SPIN_TIME - RAMP_UP - RAMP_HOLD);
        if (st <= RAMP_UP) {
            return SPIN_MAX * st * st / (2f * RAMP_UP);
        }
        if (st <= RAMP_UP + RAMP_HOLD) {
            return SPIN_MAX * RAMP_UP * 0.5f + SPIN_MAX * (st - RAMP_UP);
        }
        float d = st - RAMP_UP - RAMP_HOLD;
        return SPIN_MAX * RAMP_UP * 0.5f + SPIN_MAX * RAMP_HOLD
                + SPIN_MAX * (d - d * d / (2f * down));
    }

    private static void renderCube(GuiGraphics g, float cx, float cy, float size, int which, float spin) {
        Minecraft mc = Minecraft.getInstance();
        float t = (System.nanoTime() - start) / 1_000_000_000f;
        int face = t < WAIT_BEFORE ? 0 : (which == 0 ? value : second);

        BlockState state = DiceGameMod.diceBlock(face).defaultBlockState();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        PoseStack pose = g.pose();
        pose.pushPose();
        pose.translate(cx, cy, 300f);
        pose.mulPose(Axis.XP.rotationDegrees(BASE_X));
        pose.mulPose(Axis.YP.rotationDegrees(BASE_Y + spin));
        float s = size * 2f;
        pose.scale(s, -s, s);
        pose.translate(-0.5f, -0.25f, -0.5f);

        RenderSystem.enableDepthTest();
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        if (diceStack.getItem() instanceof HeadDiceItem) {
            if (headModel == null) {
                headModel = new SkullModel(mc.getEntityModels().bakeLayer(ModelLayers.PLAYER_HEAD));
            }
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            ResolvableProfile profile = diceStack.get(DataComponents.PROFILE);
            RenderType skullType = SkullBlockRenderer.getRenderType(SkullBlock.Types.PLAYER, profile);
            // SkullBlockRenderer 内部已执行 translate(0.5, 0, 0.5) 与 scale(-1, -1, 1)，与外层 scale(s, -s, s) 叠加后正向居中。
            SkullBlockRenderer.renderSkull(null, 180.0F, 0.0F, pose, buffers, 0xF000F0, headModel, skullType);
            buffers.endBatch();
            RenderSystem.disableBlend();
        } else {
            // HUD 中使用独立模型的实体渲染层，避免区块 solid 层进入 Iris 的地形着色路径。
            // null 让 NeoForge 按模型渲染层映射到对应实体层，不依赖第一/第三人称手部渲染状态。
            mc.getBlockRenderer().renderSingleBlock(state, pose, buffers, 0xF000F0,
                    OverlayTexture.NO_OVERLAY, ModelData.EMPTY, null);
            buffers.endBatch();
        }
        pose.popPose();
    }

    /** 上排保留每颗原始骰面，升级的 +N 只标一次。下排由服务器给出实际结算点数。 */
    private static void drawResult(GuiGraphics g, float cx, float cy, float size, boolean twin, float rt) {
        if (!resultFxSpawned) {
            resultFxSpawned = true;
            long now = System.nanoTime();
            for (int i = 0; i < 16; i++) {
                double ang = Math.random() * Math.PI * 2;
                float spd = 90f + (float) Math.random() * 190f;
                PARTS.add(new float[]{
                        cx, cy,
                        (float) Math.cos(ang) * spd,
                        (float) Math.sin(ang) * spd - 40f,
                        now,
                        5f + (float) Math.random() * 9f});
            }
        }

        float faceSize = twin ? size * TWO_SCALE : size;
        float faceH = faceSize * FACE_NUM_RATIO;
        float gap = twin ? size * TWO_GAP * 0.5f : 0f;
        float faceCenter = cx;
        if (skillBonus > 0) {
            String bonus = Integer.toString(skillBonus);
            float bonusH = faceH * 0.58f;
            float pad = size * SUM_GAP_RATIO;
            float rightW = BitmapFont.DICE_KF.width(Integer.toString(twin ? second : value), faceH);
            float plusW = bonusH * 0.72f;
            faceCenter -= (pad + plusW + BitmapFont.DICE_KF.width(bonus, bonusH)) / 2f;
            float x = faceCenter + gap + rightW / 2f + pad;
            float y = cy - faceH / 2f;
            drawPlus(g, x + plusW * 0.42f, y + bonusH / 2f, bonusH);
            BitmapFont.DICE_KF.draw(g, bonus, x + plusW, y, bonusH, false);
        }
        drawOne(g, faceCenter - gap, cy, faceSize, value);
        if (twin) {
            drawOne(g, faceCenter + gap, cy, faceSize, second);
        }
        if (twin || skillBonus > 0 || resultTotal != value) {
            float sumY = cy + faceH / 2f + size * SUM_GAP_RATIO;
            BitmapFont.DICE_KF.draw(g, Integer.toString(resultTotal), cx, sumY, size * SUM_NUM_RATIO, true);
        }

        long now = System.nanoTime();
        for (int i = PARTS.size() - 1; i >= 0; i--) {
            float[] pp = PARTS.get(i);
            float age = (now - (long) pp[4]) / 1_000_000_000f;
            if (age >= 0.50f) {
                PARTS.remove(i);
                continue;
            }
            float a = 1f - age / 0.50f;
            float px = pp[0] + pp[2] * age;
            float py = pp[1] + pp[3] * age - 26f * age * age;
            float ps = pp[5] * (0.7f + 0.6f * a);
            g.setColor(1f, 1f, 1f, a);
            g.blit(STAR, Math.round(px - ps / 2f), Math.round(py - ps / 2f),
                    0f, 0f, Math.round(ps), Math.round(ps), Math.round(ps), Math.round(ps));
            g.setColor(1f, 1f, 1f, 1f);
        }
    }

    /** DICE_KF 只有数字，直接传入 "+" 会被字体过滤。 */
    private static void drawPlus(GuiGraphics g, float cx, float cy, float height) {
        int x = Math.round(cx);
        int y = Math.round(cy);
        int arm = Math.max(2, Math.round(height * 0.24f));
        int stroke = Math.max(1, Math.round(height * 0.08f));
        int edge = Math.max(1, Math.round(height * 0.05f));
        g.fill(x - arm - edge, y - stroke - edge, x + arm + edge, y + stroke + edge, 0xFF54260F);
        g.fill(x - stroke - edge, y - arm - edge, x + stroke + edge, y + arm + edge, 0xFF54260F);
        g.fill(x - arm, y - stroke, x + arm, y + stroke, 0xFFFFC23A);
        g.fill(x - stroke, y - arm, x + stroke, y + arm, 0xFFFFC23A);
    }

    /** 单颗骰面：Kenney Future 位图数字，水平/垂直居中于骰面方框 */
    private static void drawOne(GuiGraphics g, float cx, float cy, float size, int face) {
        float numH = size * FACE_NUM_RATIO;
        BitmapFont.DICE_KF.draw(g,
                String.valueOf(face), cx, cy - numH / 2f, numH, true);
    }
}
