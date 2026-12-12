package com.besson.dice_game.client.compat.iris.mixin;

import com.besson.dice_game.client.compat.iris.ArenaIrisStageController;
import com.mojang.blaze3d.vertex.PoseStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.renderer.GameRenderer;

/**
 * Iris 光影兼容 Mixin：CA 世界光影相机接管期间抑制走路视角晃动与受伤歪屏，确保 19 段电影机位纹丝不动。
 */
@Mixin(GameRenderer.class)
public abstract class CaIrisGameRendererMixin {

    @Inject(method = "bobView", at = @At("HEAD"), cancellable = true)
    private void dice_game$suppressBobView(PoseStack poseStack, float partialTicks, CallbackInfo ci) {
        if (ArenaIrisStageController.isWorldStageActive()) {
            ci.cancel();
        }
    }

    @Inject(method = "bobHurt", at = @At("HEAD"), cancellable = true)
    private void dice_game$suppressBobHurt(PoseStack poseStack, float partialTicks, CallbackInfo ci) {
        if (ArenaIrisStageController.isWorldStageActive()) {
            ci.cancel();
        }
    }
}
