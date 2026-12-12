package com.besson.dice_game.client.arena;

import javax.annotation.Nullable;

import com.besson.dice_game.battle.BattleState;
import com.besson.dice_game.mixin.LivingEntitySwimAccessor;
import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.client.model.data.ModelData;

/**
 * 星斗场筹码特殊姿态（活版门 / 三高方块 / 三高+活版门组合）的单帧渲染作用域与 3D 装饰方块绘制器。
 *
 * <p>GUI 舞台（{@link ArenaView}）与 Iris 3D 世界舞台（{@link com.besson.dice_game.client.compat.iris.ArenaIrisStageController}）
 * 共用同一套姿态修改/还原逻辑与方块绘制逻辑，保证双舞台表现一致且 {@code finally} 零状态泄漏。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class ArenaChipPoseScope {

    /** 活版门姿态：头顶关闭态橡木活版门（底半层，置于 Y=+0.62 恰好压盖趴姿玩家上方）。 */
    private static final BlockState OAK_TRAPDOOR_CLOSED = Blocks.OAK_TRAPDOOR.defaultBlockState()
            .setValue(TrapDoorBlock.HALF, Half.BOTTOM)
            .setValue(TrapDoorBlock.OPEN, false);

    /** 三高方块姿态：脚下 3 格堆叠泥土。 */
    private static final BlockState DIRT_BLOCK = Blocks.DIRT.defaultBlockState();

    /** 三高方块玩家脚底相对原站立平面的抬升格数（3 块泥土顶面）。 */
    public static final float THREE_DIRT_LIFT_BLOCKS = 3.0F;

    /** 三高方块潜行低头俯视对手的固定俯仰角（度，正值=向下看）。 */
    public static final float THREE_DIRT_LOOK_DOWN_PITCH = 40.0F;

    /** 活版门趴姿挥手作用域重入计数（仅客户端主渲染线程使用）。 */
    private static int trapdoorSwingDepth;

    private ArenaChipPoseScope() {
    }

    /** 当前是否正在渲染处于活版门趴姿挥手中的星斗场实体（供 {@code HumanoidModelTrapdoorMixin} 读取）。 */
    public static boolean isTrapdoorSwingActive() {
        return trapdoorSwingDepth > 0;
    }

    /** 该姿态是否包含「三高方块」的脚下 3 格堆叠泥土（含单三高与三高+活版门组合）。 */
    public static boolean hasThreeDirt(byte mode) {
        return (mode & BattleState.CHIP_ANIM_THREE_DIRT) != 0;
    }

    /** 该姿态是否包含「活版门」的趴姿与头顶关闭态橡木活版门（含单活版门与三高+活版门组合）。 */
    public static boolean hasTrapdoor(byte mode) {
        return (mode & BattleState.CHIP_ANIM_TRAPDOOR) != 0;
    }

    /** 该姿态需要把玩家实体本体沿 Y 轴抬高多少格（三高方块及三高+活版门组合 = 3.0 格，其余 = 0）。 */
    public static float entityYOffsetBlocks(byte mode) {
        return hasThreeDirt(mode) ? THREE_DIRT_LIFT_BLOCKS : 0.0F;
    }

    /** 渲染活版门姿态头顶的关闭态橡木活版门（调用方矩阵原点应位于实体原脚底平面）。 */
    public static void renderTrapdoorRoof(PoseStack pose, MultiBufferSource buffers, int packedLight) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        pose.pushPose();
        try {
            pose.translate(-0.5F, 0.62F, -0.5F);
            mc.getBlockRenderer().renderSingleBlock(
                    OAK_TRAPDOOR_CLOSED, pose, buffers, packedLight,
                    OverlayTexture.NO_OVERLAY, ModelData.EMPTY, RenderType.cutout());
        } finally {
            pose.popPose();
        }
    }

    /** 渲染三高方块姿态脚下的 3 格竖直堆叠泥土（调用方矩阵原点应位于原脚底平面）。 */
    public static void renderThreeDirtBlocks(PoseStack pose, MultiBufferSource buffers, int packedLight) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        var blockRenderer = mc.getBlockRenderer();
        for (int i = 0; i < 3; i++) {
            pose.pushPose();
            try {
                pose.translate(-0.5F, (float) i, -0.5F);
                blockRenderer.renderSingleBlock(
                        DIRT_BLOCK, pose, buffers, packedLight,
                        OverlayTexture.NO_OVERLAY, ModelData.EMPTY, RenderType.solid());
            } finally {
                pose.popPose();
            }
        }
    }

    /**
     * 进入筹码特殊姿态的单帧渲染作用域，必须在 {@code try-with-resources} 中调用以保证还原。
     *
     * @param ent      待渲染实体
     * @param mode     筹码姿态（{@link BattleState#CHIP_ANIM_NONE} / {@code TRAPDOOR} / {@code THREE_DIRT} / {@code BOTH}）
     * @param swinging 当前帧是否处于挥手攻击动画中
     */
    public static PoseGuard enter(@Nullable LivingEntity ent, byte mode, boolean swinging) {
        if (ent == null || mode == BattleState.CHIP_ANIM_NONE) {
            return PoseGuard.NOOP;
        }
        return new PoseGuard(ent, mode, swinging);
    }

    public static final class PoseGuard implements AutoCloseable {
        private static final PoseGuard NOOP = new PoseGuard();

        private final LivingEntity entity;
        private final Pose origPose;
        private final boolean origShiftKeyDown;
        private final float origXRot;
        private final float origXRotO;
        private final boolean hasSwimAccessor;
        private final float origSwimAmount;
        private final float origSwimAmountO;
        private final boolean enteredTrapdoorSwing;
        private boolean closed;

        private PoseGuard() {
            this.entity = null;
            this.origPose = Pose.STANDING;
            this.origShiftKeyDown = false;
            this.origXRot = 0.0F;
            this.origXRotO = 0.0F;
            this.hasSwimAccessor = false;
            this.origSwimAmount = 0.0F;
            this.origSwimAmountO = 0.0F;
            this.enteredTrapdoorSwing = false;
        }

        private PoseGuard(LivingEntity entity, byte mode, boolean swinging) {
            this.entity = entity;
            this.origPose = entity.getPose();
            this.origShiftKeyDown = entity.isShiftKeyDown();
            this.origXRot = entity.getXRot();
            this.origXRotO = entity.xRotO;

            if (entity instanceof LivingEntitySwimAccessor swim) {
                this.hasSwimAccessor = true;
                this.origSwimAmount = swim.dice_game$getSwimAmount();
                this.origSwimAmountO = swim.dice_game$getSwimAmountO();
            } else {
                this.hasSwimAccessor = false;
                this.origSwimAmount = 0.0F;
                this.origSwimAmountO = 0.0F;
            }

            boolean trapdoorSwing = false;
            if (hasTrapdoor(mode)) {
                // 单活版门与三高+活版门组合均采用趴姿（恢复原版正常朝向，不强制三高潜行低头）
                entity.setPose(Pose.SWIMMING);
                entity.setShiftKeyDown(false);
                entity.setXRot(0.0F);
                entity.xRotO = 0.0F;
                if (this.hasSwimAccessor) {
                    LivingEntitySwimAccessor swim = (LivingEntitySwimAccessor) entity;
                    swim.dice_game$setSwimAmount(1.0F);
                    swim.dice_game$setSwimAmountO(1.0F);
                }
                if (swinging) {
                    trapdoorSwingDepth++;
                    trapdoorSwing = true;
                }
            } else if (hasThreeDirt(mode)) {
                entity.setPose(Pose.CROUCHING);
                entity.setShiftKeyDown(true);
                entity.setXRot(THREE_DIRT_LOOK_DOWN_PITCH);
                entity.xRotO = THREE_DIRT_LOOK_DOWN_PITCH;
            }
            this.enteredTrapdoorSwing = trapdoorSwing;
        }

        @Override
        public void close() {
            if (closed || entity == null) {
                return;
            }
            closed = true;
            if (enteredTrapdoorSwing) {
                trapdoorSwingDepth = Math.max(0, trapdoorSwingDepth - 1);
            }
            entity.setPose(origPose);
            entity.setShiftKeyDown(origShiftKeyDown);
            entity.setXRot(origXRot);
            entity.xRotO = origXRotO;
            if (hasSwimAccessor) {
                LivingEntitySwimAccessor swim = (LivingEntitySwimAccessor) entity;
                swim.dice_game$setSwimAmount(origSwimAmount);
                swim.dice_game$setSwimAmountO(origSwimAmountO);
            }
        }
    }
}
