package com.besson.dice_game.client.compat.geckolib;

import javax.annotation.Nullable;

import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;
import software.bernie.geckolib.animatable.GeoAnimatable;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.animatable.instance.InstancedAnimatableInstanceCache;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.animation.AnimationController;
import software.bernie.geckolib.animation.RawAnimation;
/**
 * 星斗场 GUI 角色的 GeckoLib 4 动画实体对象（不依赖世界 Entity）。
 *
 * <p>每个战斗槽位（如攻方 {@code slotId=1L}、守方 {@code slotId=2L}）持有独立实例与
 * 独立的 {@link InstancedAnimatableInstanceCache}，避免同屏双人渲染时骨骼快照互相覆盖。</p>
 *
 * <p>通过 {@link #animName} 驱动任意招式名（无需为新招式新建类），默认播放结束后保持末帧
 * （{@link RawAnimation#thenPlayAndHold(String)}），并且关闭游戏暂停冻结与末帧骨骼回弹，
 * 避免 720° 空中转体结束后出现反卷抽搐。</p>
 */
public final class ArenaFighterAnimatable implements GeoAnimatable {

    /** 守方/攻方 13 骨几何模板类型（均共享同一套 13 骨命名与腰心枢轴）。 */
    public enum ModelVariant {
        WIDE,
        SLIM,
        HUMANOID_LEGACY,
        SKELETON
    }

    /** 锦鲤「CA 月牙醉崩」攻方/守方动画名（10.86s）。 */
    public static final String ANIM_CA_ATK = "animation.dice_game.ca_atk";
    public static final String ANIM_CA_DEF = "animation.dice_game.ca_def";

    /** 锦鲤「爆回」（Bakkai）招式名（与 arena_kongfu.animation.json 约定一致）。 */
    public static final String ANIM_BAKKAI = "animation.dice_game.bakkai";

    /** 兜底静立动画名（与 arena_kongfu.animation.json 约定一致）。 */
    public static final String ANIM_IDLE = "animation.dice_game.idle";

    private static final String CONTROLLER_NAME = "arena_fighter";

    private final long slotId;
    private final AnimatableInstanceCache cache;

    private ResourceLocation skinTexture;
    private ModelVariant variant = ModelVariant.WIDE;
    private String animName = ANIM_IDLE;
    private double animTimeSec;
    private String cachedRawName;
    private RawAnimation cachedRawAnim;
    private AnimationController<ArenaFighterAnimatable> mainController;
    private boolean pendingReset;
    @Nullable
    private AbstractClientPlayer holderPlayer;
    private boolean showHeldItems;

    public ArenaFighterAnimatable(long slotId) {
        this.slotId = slotId;
        this.cache = new InstancedAnimatableInstanceCache(this);
    }

    /** 更新本帧要渲染的玩家皮肤、体型、招式名与连续播放时刻（秒）。 */
    public void updateFrame(ResourceLocation skinTexture, boolean slim, String animName, double animTimeSec) {
        updateFrame(skinTexture, slim ? ModelVariant.SLIM : ModelVariant.WIDE, animName, animTimeSec);
    }

    /** 更新本帧要渲染的实体贴图、13 骨几何模板类型、招式名与连续播放时刻（秒）。 */
    public void updateFrame(ResourceLocation skinTexture, ModelVariant variant, String animName, double animTimeSec) {
        this.skinTexture = skinTexture;
        this.variant = variant != null ? variant : ModelVariant.WIDE;
        String resolved = (animName == null || animName.isEmpty()) ? ANIM_IDLE : animName;
        if (!resolved.equals(this.animName)) {
            this.animName = resolved;
            this.pendingReset = true;
            if (this.mainController != null) {
                this.mainController.forceAnimationReset();
            }
        }
        this.animTimeSec = Math.max(0.0, animTimeSec);
    }

    /** 设置本帧是否通过 {@code right_item / left_item} 挂点渲染玩家实时主副手武器。 */
    public void updateHeldItems(@Nullable AbstractClientPlayer holder, boolean show) {
        this.holderPlayer = show ? holder : null;
        this.showHeldItems = show && holder != null;
    }

    @Nullable
    public AbstractClientPlayer getHolderPlayer() {
        return this.holderPlayer;
    }

    public boolean isShowHeldItems() {
        return this.showHeldItems && this.holderPlayer != null;
    }

    /** 强制下一次动画采样重新从头播放。 */
    public void requestReset() {
        this.pendingReset = true;
        if (this.mainController != null) {
            this.mainController.forceAnimationReset();
        }
    }
    public long getSlotId() {
        return this.slotId;
    }

    public ResourceLocation getSkinTexture() {
        return this.skinTexture;
    }

    public boolean isSlim() {
        return this.variant == ModelVariant.SLIM;
    }

    public ModelVariant getVariant() {
        return this.variant;
    }
    public String getAnimName() {
        return this.animName;
    }

    public double getAnimTimeSec() {
        return this.animTimeSec;
    }

    /** 将连续秒数转换为 GeckoLib 4 内部使用的 tick 时间（20 tick/s）。 */
    public double getAnimTimeTicks() {
        return this.animTimeSec * 20.0;
    }

    private RawAnimation currentRawAnimation() {
        String name = (this.animName == null || this.animName.isEmpty()) ? ANIM_IDLE : this.animName;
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
        // 关闭 5 tick 回弹插值，避免 720° 格斗转体结束时出现反向回卷抽搐
        return 0.0;
    }

    @Override
    public boolean shouldPlayAnimsWhileGamePaused() {
        // 星斗场 GUI 可能暂停单人世界或冻结实体 tick，必须始终允许推进动画
        return true;
    }
}
