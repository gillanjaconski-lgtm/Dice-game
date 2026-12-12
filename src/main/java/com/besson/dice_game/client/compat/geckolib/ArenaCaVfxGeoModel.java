package com.besson.dice_game.client.compat.geckolib;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.animation.AnimationState;
import software.bernie.geckolib.constant.DataTickets;
import software.bernie.geckolib.model.GeoModel;

/**
 * 星斗场「CA 月牙醉崩」S01 双层 3D 飘带特效的 GeckoLib 4 模型定义。
 *
 * <p>采用 {@link RenderType#entityTranslucentEmissive(ResourceLocation)} 自发光半透明通道：
 * 在人物之后绘制，既能被 3D 角色正确深度遮挡（飘带绕到身后自然隐去），又自带无方向暗面的
 * 红金/纯金高亮发光，且关闭深度写入避免双层交叉飘带间互相穿透挖洞。</p>
 */
public final class ArenaCaVfxGeoModel extends GeoModel<ArenaCaVfxAnimatable> {

    public static final ResourceLocation MODEL = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "geo/arena_ca_vfx.geo.json");
    public static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "textures/vfx/ca_vfx.png");
    public static final ResourceLocation ANIMATIONS = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "animations/arena_ca_vfx.animation.json");

    private static final double PRIME_STEP_TICK = 1.0e-5;
    private static final double MIN_SAMPLE_TICK = 2.0e-5;

    @Override
    public ResourceLocation getModelResource(ArenaCaVfxAnimatable animatable) {
        return MODEL;
    }

    @Override
    public ResourceLocation getTextureResource(ArenaCaVfxAnimatable animatable) {
        return TEXTURE;
    }

    @Override
    public ResourceLocation getAnimationResource(ArenaCaVfxAnimatable animatable) {
        return ANIMATIONS;
    }

    @Override
    public RenderType getRenderType(ArenaCaVfxAnimatable animatable, ResourceLocation texture) {
        return RenderType.entityTranslucentEmissive(texture);
    }

    @Override
    public boolean crashIfBoneMissing() {
        return false;
    }

    @Override
    public void handleAnimations(ArenaCaVfxAnimatable animatable, long instanceId,
                                 AnimationState<ArenaCaVfxAnimatable> animationState, float partialTick) {
        AnimatableManager<ArenaCaVfxAnimatable> manager =
                animatable.getAnimatableInstanceCache().getManagerForId(instanceId);
        double targetTick = animatable.getAnimTimeTicks();

        if (manager.getFirstTickTime() == -1.0) {
            manager.startedAt(0.0);
        }

        if (manager.isFirstTick()) {
            AnimationState<ArenaCaVfxAnimatable> prime0 =
                    new AnimationState<>(animatable, 0f, 0f, 0f, false);
            prime0.setData(DataTickets.TICK, 0.0);
            super.handleAnimations(animatable, instanceId, prime0, 0f);

            AnimationState<ArenaCaVfxAnimatable> prime1 =
                    new AnimationState<>(animatable, 0f, 0f, 0f, false);
            prime1.setData(DataTickets.TICK, PRIME_STEP_TICK);
            super.handleAnimations(animatable, instanceId, prime1, 0f);
        }

        animationState.setData(DataTickets.TICK, Math.max(MIN_SAMPLE_TICK, targetTick));
        super.handleAnimations(animatable, instanceId, animationState, 0f);
    }
}
