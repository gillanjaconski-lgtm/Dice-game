package com.besson.dice_game.client.compat.iris.mixin;

import com.besson.dice_game.client.compat.iris.ArenaIrisStageController;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.Camera;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;

/**
 * Iris 光影兼容 Mixin：当 CA 处于 Iris 世界光影舞台模式时，在 {@link Camera#setup} 末尾将真实世界相机
 * 精确对齐到 {@code ca.json} 19 段电影机位（与 {@code ArenaCaStageRenderer} 1:1 数学等价）。
 *
 * <p>仅由 {@code dice_game.iris.mixins.json}（{@code requiredMods = ["iris"]}）加载，
 * 未装 Iris 时永远不会被触碰；关闭光影或非 CA 期间零干涉原版相机。</p>
 */
@Mixin(Camera.class)
public abstract class CaIrisCameraMixin {

    @Shadow
    @Final
    private static Vector3f FORWARDS;

    @Shadow
    @Final
    private static Vector3f UP;

    @Shadow
    @Final
    private static Vector3f LEFT;

    @Shadow
    private Vec3 position;

    @Shadow
    @Final
    private BlockPos.MutableBlockPos blockPosition;

    @Shadow
    @Final
    private Vector3f forwards;

    @Shadow
    @Final
    private Vector3f up;

    @Shadow
    @Final
    private Vector3f left;

    @Shadow
    private float xRot;

    @Shadow
    private float yRot;

    @Shadow
    private float roll;

    @Shadow
    @Final
    private Quaternionf rotation;

    @Shadow
    private boolean detached;

    @Inject(method = "setup", at = @At("HEAD"))
    private void dice_game$syncCaIrisBeforeSetup(BlockGetter level, Entity entity,
                                                 boolean detached, boolean thirdPersonReverse,
                                                 float partialTick, CallbackInfo ci) {
        ArenaIrisStageController.syncBeforeCameraSetup();
    }

    @Inject(method = "setup", at = @At("TAIL"))
    private void dice_game$applyCaIrisCamera(BlockGetter level, Entity entity,
                                             boolean detached, boolean thirdPersonReverse,
                                             float partialTick, CallbackInfo ci) {
        if (!ArenaIrisStageController.isWorldStageActive()) {
            return;
        }
        Vec3 camPos = ArenaIrisStageController.cameraWorldPos();
        Quaternionf qCam = ArenaIrisStageController.cameraRotation();

        this.position = camPos;
        this.blockPosition.set(camPos.x, camPos.y, camPos.z);
        this.rotation.set(qCam);
        FORWARDS.rotate(this.rotation, this.forwards);
        UP.rotate(this.rotation, this.up);
        LEFT.rotate(this.rotation, this.left);

        // 同步近似 yaw/pitch 供天空盒/雾效/定向音频读取
        this.yRot = (float) Math.toDegrees(Math.atan2(-this.forwards.x, this.forwards.z));
        this.xRot = (float) Math.toDegrees(-Math.asin(Mth.clamp(this.forwards.y, -1.0f, 1.0f)));
        this.roll = 0.0f;
        this.detached = true;
    }
}
