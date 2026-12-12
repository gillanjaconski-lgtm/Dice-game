package com.besson.dice_game.client.compat.iris.mixin;

import com.besson.dice_game.client.compat.iris.ArenaIrisStageController;
import com.mojang.blaze3d.vertex.PoseStack;
import net.irisshaders.iris.mixin.LevelRendererAccessor;
import net.irisshaders.iris.shadows.ShadowRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;

/**
 * Iris 光影阴影通道 Mixin：在 {@link ShadowRenderer#renderEntities} 末尾同步提交 CA 双人 13 骨模型与高空地台，
 * 使 CA 演出在光影包下投射真实的太阳/月光动态阴影。
 *
 * <p>仅由 {@code dice_game.iris.mixins.json}（{@code requiredMods = ["iris"]}）加载。</p>
 */
@Mixin(value = ShadowRenderer.class, remap = false)
public abstract class CaIrisShadowMixin {

    @Inject(method = "renderEntities", at = @At("RETURN"), require = 0)
    private void dice_game$renderCaShadows(LevelRendererAccessor levelRenderer,
                                           EntityRenderDispatcher dispatcher,
                                           MultiBufferSource.BufferSource bufferSource,
                                           PoseStack poseStack,
                                           float tickDelta,
                                           Frustum frustum,
                                           double cameraX, double cameraY, double cameraZ,
                                           CallbackInfoReturnable<Integer> cir) {
        if (ArenaIrisStageController.isWorldStageActive()) {
            ArenaIrisStageController.renderShadowPass(poseStack, bufferSource, cameraX, cameraY, cameraZ);
        }
    }
}
