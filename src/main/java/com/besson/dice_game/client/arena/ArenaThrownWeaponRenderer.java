package com.besson.dice_game.client.arena;

import javax.annotation.Nullable;

import com.besson.dice_game.battle.BattleState;
import com.besson.dice_game.combat.AttackSnapshot;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * 星斗场「投掷 / 蓄力投掷」武器 3D 回旋飞行动画渲染器（GUI 舞台 + Iris 3D 世界舞台双兼容）。
 *
 * <p>投掷攻击出手后，将 {@link AttackSnapshot#selectedWeapon()} 从攻方手部位置沿抛物线高速回旋飞向守方：
 * <ul>
 *   <li>出手时刻：{@value #RELEASE_SEC}s（脱手并临时隐藏攻方手中对应槽位物品）；</li>
 *   <li>命中时刻：{@value #HIT_SEC}s（对齐服务端 6 tick 主命中点）；</li>
 *   <li>命中后延续：{@value #POST_SEC}s 弹飞/飞掠收尾；</li>
 *   <li>自动适配攻/守双方的活版门趴姿与三高方块抬升高度。</li>
 * </ul></p>
 */
@OnlyIn(Dist.CLIENT)
public final class ArenaThrownWeaponRenderer {

    /** 脱手起飞时刻（秒） */
    public static final float RELEASE_SEC = 0.05F;
    /** 命中守方时刻（秒，对齐服务端 6 tick） */
    public static final float HIT_SEC = 0.30F;
    /** 命中后继续旋转飞掠/弹离的收尾时长（秒） */
    public static final float POST_SEC = 0.14F;

    private static final float GUI_Z = 292.0F;

    private ArenaThrownWeaponRenderer() {
    }

    /** 当前是否应播放投掷回旋飞行动画（不含爆回/CA 与闪避反击爆回；允许延续至 DEATH/WAIT_CHAIN 播满 HIT_SEC + POST_SEC）。 */
    public static boolean isActive(@Nullable AttackSnapshot attack, boolean inAllowedPhase,
                                   float elapsedSec, boolean hasCustomAnim, boolean counterBakkai) {
        if (attack == null || attack.throwStage() <= 0 || attack.selectedWeapon().isEmpty()) {
            return false;
        }
        if (!inAllowedPhase || hasCustomAnim || counterBakkai) {
            return false;
        }
        return elapsedSec >= RELEASE_SEC && elapsedSec <= HIT_SEC + POST_SEC;
    }

    /** 武器脱手飞行期间，在攻方单帧渲染中临时隐藏手中该武器（允许延续至 DEATH/WAIT_CHAIN 防闪回手中）。 */
    public static boolean shouldHideHeldWeapon(@Nullable AttackSnapshot attack, boolean inAllowedPhase,
                                               float elapsedSec, boolean hasCustomAnim, boolean counterBakkai) {
        if (attack == null || attack.throwStage() <= 0 || attack.selectedWeapon().isEmpty()) {
            return false;
        }
        if (!inAllowedPhase || hasCustomAnim || counterBakkai) {
            return false;
        }
        return elapsedSec >= RELEASE_SEC;
    }

    /** 根据实体高度与筹码姿态计算武器出手/受击中心高度（格）。 */
    private static float anchorHeightBlocks(float bbHeight, byte chipMode) {
        if (chipMode == BattleState.CHIP_ANIM_BOTH) {
            return ArenaChipPoseScope.THREE_DIRT_LIFT_BLOCKS + 0.35F;
        }
        if (chipMode == BattleState.CHIP_ANIM_THREE_DIRT) {
            return ArenaChipPoseScope.THREE_DIRT_LIFT_BLOCKS + 1.05F;
        }
        if (chipMode == BattleState.CHIP_ANIM_TRAPDOOR) {
            return 0.35F;
        }
        return Math.max(0.45F, bbHeight * 0.62F);
    }

    /**
     * 非光影 GUI 舞台：3D 回旋投掷武器渲染（在双实体之后、清深度前调用）。
     */
    public static void renderInGui(GuiGraphics g, AttackSnapshot attack, float elapsedSec,
                                   boolean dodged,
                                   float atkX, float defX, float floorY, float pxPerBlock,
                                   float atkBbH, float defBbH,
                                   byte atkChipMode, byte defChipMode) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        ItemStack weapon = attack.selectedWeapon();
        if (weapon.isEmpty()) {
            return;
        }
        boolean charged = attack.throwStage() >= 2;
        float flightSec = Math.max(0.05F, HIT_SEC - RELEASE_SEC);
        float rawU = (elapsedSec - RELEASE_SEC) / flightSec;
        if (rawU < 0.0F) {
            return;
        }

        float startYBlocks = anchorHeightBlocks(atkBbH, atkChipMode);
        float endYBlocks = anchorHeightBlocks(defBbH, defChipMode);
        float arcHeight = charged ? 0.85F : 0.55F;

        float xPx;
        float yBlocks;
        float alphaScale = 1.0F;
        if (rawU <= 1.0F) {
            float u = Mth.clamp(rawU, 0.0F, 1.0F);
            xPx = Mth.lerp(u, atkX, defX);
            yBlocks = Mth.lerp(u, startYBlocks, endYBlocks) + (float) Math.sin(u * Math.PI) * arcHeight;
        } else {
            float post = Mth.clamp((elapsedSec - HIT_SEC) / POST_SEC, 0.0F, 1.0F);
            if (dodged) {
                // 闪避成功：武器擦身继续向右飞出并淡缩
                xPx = defX + (defX - atkX) * 0.42F * post;
                yBlocks = endYBlocks + 0.25F * post;
            } else {
                // 命中反弹：向右上方弹飞收尾
                xPx = defX + (defX - atkX) * 0.16F * post;
                yBlocks = endYBlocks + 0.55F * post - 0.65F * post * post;
            }
            alphaScale = Math.max(0.05F, 1.0F - post * 0.85F);
        }

        float yPx = floorY - yBlocks * pxPerBlock;
        float spinDeg = (elapsedSec - RELEASE_SEC) * (charged ? 1440.0F : 960.0F);
        float itemScale = pxPerBlock * (charged ? 1.02F : 0.88F) * alphaScale;

        g.flush();
        PoseStack pose = g.pose();
        MultiBufferSource.BufferSource buf = mc.renderBuffers().bufferSource();
        ItemRenderer itemRenderer = mc.getItemRenderer();
        pose.pushPose();
        try {
            pose.translate(xPx, yPx, GUI_Z);
            // GUI Y 轴向下，翻转 Y 让 3D 武器正向展示并沿屏幕平面顺时针高速回旋
            pose.scale(itemScale, -itemScale, itemScale);
            pose.mulPose(Axis.ZP.rotationDegrees(-spinDeg));
            pose.mulPose(Axis.YP.rotationDegrees(18.0F));
            Lighting.setupFor3DItems();
            RenderSystem.enableDepthTest();
            itemRenderer.renderStatic(weapon, ItemDisplayContext.FIXED, 0xF000F0,
                    OverlayTexture.NO_OVERLAY, pose, buf, mc.level, 0);
            buf.endBatch();
        } finally {
            pose.popPose();
            RenderSystem.disableDepthTest();
        }
    }

    /**
     * Iris 3D 世界舞台：不透明 3D 回旋投掷武器渲染（同步吃实时光影与动态阴影）。
     */
    public static void renderInWorld(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                     AttackSnapshot attack, float elapsedSec, boolean dodged,
                                     float atkWorldX, float defWorldX,
                                     float atkBbH, float defBbH,
                                     byte atkChipMode, byte defChipMode,
                                     int packedLight) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        ItemStack weapon = attack.selectedWeapon();
        if (weapon.isEmpty()) {
            return;
        }
        boolean charged = attack.throwStage() >= 2;
        float flightSec = Math.max(0.05F, HIT_SEC - RELEASE_SEC);
        float rawU = (elapsedSec - RELEASE_SEC) / flightSec;
        if (rawU < 0.0F) {
            return;
        }

        float startY = anchorHeightBlocks(atkBbH, atkChipMode);
        float endY = anchorHeightBlocks(defBbH, defChipMode);
        float arcHeight = charged ? 0.85F : 0.55F;

        float wx;
        float wy;
        float scaleDecay = 1.0F;
        if (rawU <= 1.0F) {
            float u = Mth.clamp(rawU, 0.0F, 1.0F);
            wx = Mth.lerp(u, atkWorldX, defWorldX);
            wy = Mth.lerp(u, startY, endY) + (float) Math.sin(u * Math.PI) * arcHeight;
        } else {
            float post = Mth.clamp((elapsedSec - HIT_SEC) / POST_SEC, 0.0F, 1.0F);
            float dirX = defWorldX - atkWorldX;
            if (dodged) {
                wx = defWorldX + dirX * 0.42F * post;
                wy = endY + 0.25F * post;
            } else {
                wx = defWorldX + dirX * 0.16F * post;
                wy = endY + 0.55F * post - 0.65F * post * post;
            }
            scaleDecay = Math.max(0.05F, 1.0F - post * 0.85F);
        }

        float spinDeg = (elapsedSec - RELEASE_SEC) * (charged ? 1440.0F : 960.0F);
        float scale = (charged ? 1.15F : 0.98F) * scaleDecay;

        ItemRenderer itemRenderer = mc.getItemRenderer();
        stagePose.pushPose();
        try {
            stagePose.translate(wx, wy, 0.0F);
            // 世界舞台里攻方在 +X、守方在 -X，沿 XY 飞行平面做前向高速回旋
            stagePose.mulPose(Axis.ZP.rotationDegrees(spinDeg));
            stagePose.mulPose(Axis.YP.rotationDegrees(18.0F));
            stagePose.scale(scale, scale, scale);
            itemRenderer.renderStatic(weapon, ItemDisplayContext.FIXED, packedLight,
                    OverlayTexture.NO_OVERLAY, stagePose, buf, mc.level, 0);
        } finally {
            stagePose.popPose();
        }
    }
}
