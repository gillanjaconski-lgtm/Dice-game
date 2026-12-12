package com.besson.dice_game.client.compat.geckolib;

import javax.annotation.Nullable;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.joml.Matrix4f;
import software.bernie.geckolib.cache.GeckoLibCache;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.loading.object.BakedAnimations;
import software.bernie.geckolib.renderer.GeoObjectRenderer;

/**
 * 星斗场「CA 月牙醉崩」S01 双层 3D 飘带渲染器（世界原点 (0,0,0) 与双人舞台严格对齐）。
 */
public final class ArenaCaVfxGeoRenderer extends GeoObjectRenderer<ArenaCaVfxAnimatable> {

    private static final long SLOT_CA_VFX = 101L;

    /**
     * ★ 2026-12（本次）：S01 交叉黄色飘带的动画采样时间**前移 {@value #RIBBON_LEAD_SEC}s**。
     *
     * <p>飘带的回旋完全由 {@code arena_ca_vfx.animation.json} 的时间轴驱动；这里把喂给动画的
     * 时间整体加一个提前量（等价于把整条时间轴前移 0.4s），让 CA 开头角色刚摆好架势时
     * 黄色飘带就已经进入缓速状态。</p>
     */
    private static final float RIBBON_LEAD_SEC = 0.40f;

    /**
     * S01 双层飘带有效窗口（现实秒）。动画时间轴里两条飘带分别在 0.66s / 1.32s 缩放为 0，
     * 采样前移 0.4s 后对应的现实时刻是 1.06s / 1.72s，因此显示窗口上限同步放宽到 1.74s。
     */
    private static final float ACTIVE_MAX_SEC = 1.74f;

    /**
     * ★ 2026-12：S01 双交叉金色圆环飘带的转速倍率 —— 在原有降速基础上<b>再乘 0.5f</b>（再降速 50%）。
     *
     * <p>飘带的回旋完全由 {@code arena_ca_vfx.animation.json} 的时间轴驱动，这里把喂给动画的
     * 时间整体乘 0.5f，等价于把两条交叉金色飘带的转速再砍一半。</p>
     */
    private static final float RIBBON_SPEED = 0.5f;

    private ArenaCaVfxAnimatable animatable;
    private BakedAnimations lastBakedAnimations;
    private float lastElapsedSec = -1f;

    public ArenaCaVfxGeoRenderer() {
        super(new ArenaCaVfxGeoModel());
    }

    /** 检查 S01 独立 VFX 模型与动画是否已在 GeckoLib 缓存中烘焙就绪。 */
    public boolean hasAssetsReady() {
        if (!GeckoLibCache.getBakedModels().containsKey(ArenaCaVfxGeoModel.MODEL)) {
            return false;
        }
        BakedAnimations baked = GeckoLibCache.getBakedAnimations().get(ArenaCaVfxGeoModel.ANIMATIONS);
        return baked != null && baked.getAnimation(ArenaCaVfxAnimatable.ANIM_CA_VFX) != null;
    }

    /** 在 CA 3D 透视舞台的世界原点渲染 S01 红金回旋飘带与双交叉金色圆环飘带。 */
    public boolean renderInWorldPose(PoseStack pose, MultiBufferSource.BufferSource buf, float elapsedSec) {
        if (elapsedSec < 0f || elapsedSec > ACTIVE_MAX_SEC) {
            return false;
        }
        if (!GeckoLibCache.getBakedModels().containsKey(ArenaCaVfxGeoModel.MODEL)) {
            return false;
        }
        BakedAnimations baked = GeckoLibCache.getBakedAnimations().get(ArenaCaVfxGeoModel.ANIMATIONS);
        if (baked == null || baked.getAnimation(ArenaCaVfxAnimatable.ANIM_CA_VFX) == null) {
            return false;
        }
        if (baked != this.lastBakedAnimations) {
            this.animatable = null;
            this.lastBakedAnimations = baked;
        }
        float clamped = Math.max(0f, elapsedSec);
        if (this.animatable == null || clamped < this.lastElapsedSec - 0.05f) {
            this.animatable = new ArenaCaVfxAnimatable(SLOT_CA_VFX);
        }
        this.lastElapsedSec = clamped;
        // ★ 采样时间前移 RIBBON_LEAD_SEC：整条飘带时间轴提前 0.4s，
        //   CA 开头角色摆好架势时黄色飘带已经进入缓速状态。
        this.animatable.updateFrame(ArenaCaVfxAnimatable.ANIM_CA_VFX,
                (clamped + RIBBON_LEAD_SEC) * RIBBON_SPEED);

        RenderType renderType = getGeoModel().getRenderType(this.animatable, ArenaCaVfxGeoModel.TEXTURE);
        this.render(pose, this.animatable, buf, renderType, null, LightTexture.FULL_BRIGHT, 0f);
        return true;
    }

    public void resetSession() {
        this.animatable = null;
        this.lastElapsedSec = -1f;
    }

    @Override
    public long getInstanceId(ArenaCaVfxAnimatable animatable) {
        return animatable.getSlotId();
    }

    @Override
    public void preRender(PoseStack poseStack, ArenaCaVfxAnimatable animatable, BakedGeoModel model,
                          @Nullable MultiBufferSource bufferSource, @Nullable VertexConsumer buffer,
                          boolean isReRender, float partialTick, int packedLight, int packedOverlay, int colour) {
        this.objectRenderTranslations = new Matrix4f(poseStack.last().pose());
        scaleModelForRender(this.scaleWidth, this.scaleHeight, poseStack, animatable, model,
                isReRender, partialTick, packedLight, packedOverlay);
        // 省略 GeoObjectRenderer 默认的 (0.5, 0.51, 0.5) 偏移，使 VFX 与双角色严格共享 (0, 0, 0) 原点
    }

    @Override
    public int getPackedOverlay(ArenaCaVfxAnimatable animatable, float u, float partialTick) {
        return OverlayTexture.NO_OVERLAY;
    }

    @Override
    public void updateAnimatedTextureFrame(ArenaCaVfxAnimatable animatable) {
        // 静态发光飘带贴图，无需帧动画查找
    }
}
