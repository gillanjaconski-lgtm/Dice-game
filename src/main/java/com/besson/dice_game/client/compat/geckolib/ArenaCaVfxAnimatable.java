package com.besson.dice_game.client.compat.geckolib;

import software.bernie.geckolib.animatable.GeoAnimatable;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.animatable.instance.InstancedAnimatableInstanceCache;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.animation.AnimationController;
import software.bernie.geckolib.animation.RawAnimation;

/**
 * 星斗场「CA 月牙醉崩」独立 S01 双层 3D 飘带特效的 GeckoLib 4 动画对象。
 *
 * <p>与角色模型彻底分离，挂载独立 64×64 发光贴图（{@code textures/vfx/ca_vfx.png}）与
 * 85 骨几何/动画，绝不污染玩家 64×64 实时皮肤，也对爆回与原版战斗零开销。</p>
 */
public final class ArenaCaVfxAnimatable implements GeoAnimatable {

    public static final String ANIM_CA_VFX = "animation.dice_game.ca_vfx";
    public static final String ANIM_CA_VFX_IDLE = "animation.dice_game.ca_vfx_idle";

    private static final String CONTROLLER_NAME = "arena_ca_vfx";

    private final long slotId;
    private final AnimatableInstanceCache cache;

    private String animName = ANIM_CA_VFX;
    private double animTimeSec;
    private String cachedRawName;
    private RawAnimation cachedRawAnim;
    private AnimationController<ArenaCaVfxAnimatable> mainController;
    private boolean pendingReset;

    public ArenaCaVfxAnimatable(long slotId) {
        this.slotId = slotId;
        this.cache = new InstancedAnimatableInstanceCache(this);
    }

    public void updateFrame(String animName, double animTimeSec) {
        String resolved = (animName == null || animName.isEmpty()) ? ANIM_CA_VFX_IDLE : animName;
        if (!resolved.equals(this.animName)) {
            this.animName = resolved;
            this.pendingReset = true;
            if (this.mainController != null) {
                this.mainController.forceAnimationReset();
            }
        }
        this.animTimeSec = Math.max(0.0, animTimeSec);
    }

    public void requestReset() {
        this.pendingReset = true;
        if (this.mainController != null) {
            this.mainController.forceAnimationReset();
        }
    }

    public long getSlotId() {
        return this.slotId;
    }

    public double getAnimTimeTicks() {
        return this.animTimeSec * 20.0;
    }

    private RawAnimation currentRawAnimation() {
        String name = (this.animName == null || this.animName.isEmpty()) ? ANIM_CA_VFX_IDLE : this.animName;
        if (this.cachedRawAnim == null || !name.equals(this.cachedRawName)) {
            this.cachedRawName = name;
            this.cachedRawAnim = RawAnimation.begin().thenPlayAndHold(name);
        }
        return this.cachedRawAnim;
    }

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        this.mainController = new AnimationController<>(this, CONTROLLER_NAME, 0, state -> {
            if (this.pendingReset) {
                this.pendingReset = false;
                state.getController().forceAnimationReset();
            }
            return state.setAndContinue(currentRawAnimation());
        });
        controllers.add(this.mainController);
    }

    @Override
    public AnimatableInstanceCache getAnimatableInstanceCache() {
        return this.cache;
    }

    @Override
    public double getTick(Object object) {
        return getAnimTimeTicks();
    }

    @Override
    public double getBoneResetTime() {
        return 0.0;
    }

    @Override
    public boolean shouldPlayAnimsWhileGamePaused() {
        return true;
    }
}
