package com.besson.dice_game.client.compat.geckolib;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.animation.AnimationState;
import software.bernie.geckolib.constant.DataTickets;
import software.bernie.geckolib.model.GeoModel;

/**
 * 星斗场动态玩家皮肤的 GeckoLib 4 模型定义。
 *
 * <p>资产契约（与标准 Bedrock 资产线严格对齐）：</p>
 * <ul>
 *   <li>Wide（Steve 4px 臂）：{@code dice_game:geo/arena_player_wide.geo.json}</li>
 *   <li>Slim（Alex 3px 细臂）：{@code dice_game:geo/arena_player_slim.geo.json}</li>
 *   <li>动画文件：{@code dice_game:animations/arena_kongfu.animation.json}</li>
 *   <li>贴图：实时绑定 {@code AbstractClientPlayer.getSkin().texture()}，并使用
 *       {@link RenderType#entityTranslucent(ResourceLocation)} 正确渲染皮肤第二层镂空与半透明区域。</li>
 * </ul>
 *
 * <h2>GeckoLib 4.9.4 {@code DataTickets.TICK} 精确驱动说明</h2>
 * <p>在 4.9.4 源码中，{@link GeoModel#addAdditionalStateData} 的第三个参数签名为
 * {@code BiConsumer<DataTicket<T>, T>}（泛型受限于 {@code T}，无法类型安全地直接塞入
 * {@code DataTicket<Double>}），且 {@link GeoModel#handleAnimations} 对非 {@code Entity}
 * 对象会用 {@code currentTick - firstTickTime} 作为相对帧时间；同时新创建的
 * {@code AnimationController} 在 {@code transitionLength == 0} 时需要经过
 * {@code STOPPED -> TRANSITIONING -> RUNNING} 两步才真正进入关键帧采样。</p>
 *
 * <p>因此本类覆写 {@link #handleAnimations}：首帧将 {@code firstTickTime} 固定为 {@code 0.0}
 * 并以 {@code 0.0} / {@code 1e-5} 微推进完成控制器预热，随后直接把
 * {@code animatable.getAnimTimeTicks()} 写入 {@link DataTickets#TICK} 并传
 * {@code partialTick = 0f}，保证任意首帧时刻与后续每帧都精确对齐 GUI 连续时间轴。</p>
 */
public final class ArenaFighterGeoModel extends GeoModel<ArenaFighterAnimatable> {

    public static final ResourceLocation MODEL_WIDE = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "geo/arena_player_wide.geo.json");
    public static final ResourceLocation MODEL_SLIM = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "geo/arena_player_slim.geo.json");
    public static final ResourceLocation MODEL_HUMANOID_LEGACY = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "geo/arena_humanoid_legacy.geo.json");
    public static final ResourceLocation MODEL_SKELETON = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "geo/arena_skeleton.geo.json");
    public static final ResourceLocation ANIMATIONS = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "animations/arena_kongfu.animation.json");

    private static final double PRIME_STEP_TICK = 1.0e-5;
    private static final double MIN_SAMPLE_TICK = 2.0e-5;

    @Override
    public ResourceLocation getModelResource(ArenaFighterAnimatable animatable) {
        return switch (animatable.getVariant()) {
            case SLIM -> MODEL_SLIM;
            case HUMANOID_LEGACY -> MODEL_HUMANOID_LEGACY;
            case SKELETON -> MODEL_SKELETON;
            case WIDE -> MODEL_WIDE;
        };
    }
    @Override
    public ResourceLocation getTextureResource(ArenaFighterAnimatable animatable) {
        return animatable.getSkinTexture();
    }

    @Override
    public ResourceLocation getAnimationResource(ArenaFighterAnimatable animatable) {
        return ANIMATIONS;
    }

    @Override
    public RenderType getRenderType(ArenaFighterAnimatable animatable, ResourceLocation texture) {
        return RenderType.entityTranslucent(texture);
    }

    @Override
    public boolean crashIfBoneMissing() {
        return false;
    }

    @Override
    public void handleAnimations(ArenaFighterAnimatable animatable, long instanceId,
                                 AnimationState<ArenaFighterAnimatable> animationState, float partialTick) {
        AnimatableManager<ArenaFighterAnimatable> manager =
                animatable.getAnimatableInstanceCache().getManagerForId(instanceId);
        double targetTick = animatable.getAnimTimeTicks();

        if (manager.getFirstTickTime() == -1.0) {
            manager.startedAt(0.0);
        }

        if (manager.isFirstTick()) {
            AnimationState<ArenaFighterAnimatable> prime0 =
                    new AnimationState<>(animatable, 0f, 0f, 0f, false);
            prime0.setData(DataTickets.TICK, 0.0);
            super.handleAnimations(animatable, instanceId, prime0, 0f);

            AnimationState<ArenaFighterAnimatable> prime1 =
                    new AnimationState<>(animatable, 0f, 0f, 0f, false);
            prime1.setData(DataTickets.TICK, PRIME_STEP_TICK);
            super.handleAnimations(animatable, instanceId, prime1, 0f);
        }

        animationState.setData(DataTickets.TICK, Math.max(MIN_SAMPLE_TICK, targetTick));
        super.handleAnimations(animatable, instanceId, animationState, 0f);
    }
}
