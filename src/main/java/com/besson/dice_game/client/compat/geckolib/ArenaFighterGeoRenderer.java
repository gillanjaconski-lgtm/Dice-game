package com.besson.dice_game.client.compat.geckolib;

import java.util.HashMap;
import java.util.Map;

import javax.annotation.Nullable;

import com.besson.dice_game.client.arena.ArenaMotionTrailRenderer;
import com.besson.dice_game.combat.KongfuTrigger;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import software.bernie.geckolib.animation.Animation;
import software.bernie.geckolib.cache.GeckoLibCache;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.loading.object.BakedAnimations;
import software.bernie.geckolib.renderer.GeoObjectRenderer;
import software.bernie.geckolib.renderer.GeoRenderer;
import software.bernie.geckolib.renderer.layer.GeoRenderLayer;
import software.bernie.geckolib.util.RenderUtil;

/**
 * 星斗场 GUI 内的 GeckoLib 4 动态玩家皮肤渲染器。
 *
 * <h2>坐标系对齐推导（与 {@code ArenaView.drawEntity} 原版实体 1:1 严格一致）</h2>
 * <ol>
 *   <li>GUI 正交屏幕空间为左手系（+X 右、+Y 下、+Z 朝屏幕外），先执行与
 *       {@code ArenaView.drawEntity} 完全一致的 4 步舞台变换：
 *       {@code translate(x, y, 250f) → rotateZ(PI) → rotateY(yawDeg) → scale(-scale, scale, scale)}，
 *       将当前矩阵落入 Minecraft 实体世界空间（脚底 y=0、+Y 向上、正面朝 +Z、右臂 -X、左臂 +X）。</li>
 *   <li>标准 Bedrock {@code .geo.json} 经 GeckoLib {@code BakedModelFactory} 烘焙后，
 *       脚底在 y=0、头顶在 y=2.0（32px）、正面朝 -Z（北）、右臂在 +X、左臂在 -X；
 *       因此复刻 {@code GeoEntityRenderer.applyRotations(180 - yaw)} 施加 {@code rotateY(180°)}，
 *       精确把模型正面从 -Z 转到 +Z（攻方 {@code yaw=-56°} 朝右面对守方，守方 {@code yaw=+56°} 朝左面对攻方），
 *       且左右臂不镜像、上下不倒立。</li>
 *   <li>原版 {@code PlayerRenderer#scale} 对 32px（2.0 格）玩家模型固定施加 {@code 0.9375f}（15/16）缩放
 *       得到 1.875 格渲染身高；本渲染器施加相同的 {@link #PLAYER_MODEL_SCALE}，
 *       确保切换大招动画瞬间与原版玩家实体身高 1:1 无缝衔接。</li>
 *   <li>覆写 {@link #preRender} 保留 {@code objectRenderTranslations} 与 {@code scaleModelForRender}，
 *       但去掉 {@link GeoObjectRenderer} 默认的 {@code translate(0.5f, 0.51f, 0.5f)} 方块居中偏移，
 *       使模型脚底 (0, 0, 0) 精确贴合 GUI 传入的脚部锚点 {@code (x, y)}。</li>
 * </ol>
 */
public final class ArenaFighterGeoRenderer extends GeoObjectRenderer<ArenaFighterAnimatable> {

    /** 与 {@code ArenaView#ENTITY_Z} 对齐并略靠前的 GUI 3D 深度平面（防止贴身旋踢时被守方模型遮挡）。 */
    private static final float ENTITY_Z = 274f;

    /** 与原版 {@code PlayerRenderer#scale} 一致的 15/16 玩家体型缩放（32px=2.0格 → 1.875格）。 */
    private static final float PLAYER_MODEL_SCALE = 0.9375f;
    /** GUI 横版视角（yaw=0°）在模型局部空间中对应的面向观众相机旋转四元数（Y 轴 180°）。 */
    private static final Quaternionf BAKKAI_GUI_CAM_ROT = new Quaternionf().rotateY((float) Math.PI);

    private static final class SlotState {
        ArenaFighterAnimatable animatable;
        String lastAnimName;
        float lastElapsedSec;
        boolean wasIdlePose;
    }

    private final Map<Long, SlotState> slots = new HashMap<>();
    public void releaseSlot(long slotId) { this.slots.remove(slotId); }
    private BakedAnimations lastBakedAnimations;
    private int activeOverlay = OverlayTexture.NO_OVERLAY;
    /** 锦鲤长按进攻（消耗 2 方块值）激活的金色外扩描边 + 流光标记（由 ArenaView 每帧驱动）。 */
    public static boolean goldenAuraActive;
    public ArenaFighterGeoRenderer() {
        super(new ArenaFighterGeoModel());
        this.addRenderLayer(new HeldItemLayer(this));
    }

    /**
     * 在外部已配置好 3D 透视相机与 {@link PoseStack} 的世界舞台原点 (0,0,0) 直接渲染指定 13 骨角色
     * （供 CA 双人同台电影镜头舞台使用，攻/守双方各用独立 {@code slotId} 零串帧）。
     */
    public boolean renderInWorldPose(PoseStack pose, MultiBufferSource.BufferSource buf,
                                     ResourceLocation texture, ArenaFighterAnimatable.ModelVariant variant,
                                     String animName, float elapsedSec, long slotId,
                                     int packedLight, int overlay) {
        return renderInWorldPose(pose, buf, texture, variant, animName, elapsedSec, slotId,
                packedLight, overlay, null, false);
    }

    /**
     * 世界舞台渲染完整重载：支持可选开启 {@code right_item / left_item} 实时手持武器渲染层（武器普攻开启，CA/爆回关闭）。
     */
    public boolean renderInWorldPose(PoseStack pose, MultiBufferSource.BufferSource buf,
                                     ResourceLocation texture, ArenaFighterAnimatable.ModelVariant variant,
                                     String animName, float elapsedSec, long slotId,
                                     int packedLight, int overlay,
                                     @Nullable AbstractClientPlayer holderPlayer, boolean showHeldItems) {
        ResourceLocation modelLoc = switch (variant) {
            case SLIM -> ArenaFighterGeoModel.MODEL_SLIM;
            case HUMANOID_LEGACY -> ArenaFighterGeoModel.MODEL_HUMANOID_LEGACY;
            case SKELETON -> ArenaFighterGeoModel.MODEL_SKELETON;
            case WIDE -> ArenaFighterGeoModel.MODEL_WIDE;
        };
        if (!GeckoLibCache.getBakedModels().containsKey(modelLoc)) {
            return false;
        }
        BakedAnimations bakedAnimations = GeckoLibCache.getBakedAnimations().get(ArenaFighterGeoModel.ANIMATIONS);
        if (bakedAnimations == null) {
            return false;
        }
        if (bakedAnimations != this.lastBakedAnimations) {
            this.slots.clear();
            this.lastBakedAnimations = bakedAnimations;
        }
        String effectiveAnim = resolveAnimationName(bakedAnimations, animName);
        if (effectiveAnim == null) {
            return false;
        }
        float clampedElapsed = Math.max(0f, elapsedSec);
        boolean isIdlePose = clampedElapsed <= 0.0001f;
        SlotState slot = this.slots.computeIfAbsent(slotId, k -> new SlotState());
        boolean restart = slot.animatable == null
                || !effectiveAnim.equals(slot.lastAnimName)
                || clampedElapsed < slot.lastElapsedSec - 0.05f;
        if (restart) {
            slot.animatable = new ArenaFighterAnimatable(slotId);
        } else if (slot.wasIdlePose && !isIdlePose) {
            slot.animatable.requestReset();
        }
        slot.lastAnimName = effectiveAnim;
        slot.lastElapsedSec = clampedElapsed;
        slot.wasIdlePose = isIdlePose;
        slot.animatable.updateFrame(texture, variant, effectiveAnim, clampedElapsed);
        slot.animatable.updateHeldItems(holderPlayer, showHeldItems);

        int prevOverlay = this.activeOverlay;
        this.activeOverlay = overlay;
        try {
            RenderType renderType = getGeoModel().getRenderType(slot.animatable, texture);
            this.render(pose, slot.animatable, buf, renderType, null, packedLight, 0f);
        } finally {
            this.activeOverlay = prevOverlay;
            slot.animatable.updateHeldItems(null, false);
        }
        return true;
    }
    /**
     * 在星斗场 GUI 中渲染指定玩家的大招 Bedrock 动画。
     *
     * @return {@code true} 表示渲染成功；{@code false} 表示所需模型或动画资源尚未就绪，调用方应回退原版实体渲染
     */
    public boolean renderInGui(GuiGraphics g, AbstractClientPlayer player,
                               float x, float y, float scale, float yawDeg,
                               float elapsedSec, String animName, long slotId) {
        return renderInGui(g, player, x, y, scale, yawDeg, elapsedSec, animName, slotId, false);
    }

    /**
     * 同 {@link #renderInGui(GuiGraphics, AbstractClientPlayer, float, float, float, float, float, String, long)}，
     * 外加 {@code mirrorX}：为真时把整个舞台在屏幕 X 方向镜像 —— 动画自带的「从左往右」前冲
     * 变成<b>从右往左</b>，用于「守方锦鲤反击爆回」与「自己作为攻方爆回」对称播放。
     */
    public boolean renderInGui(GuiGraphics g, AbstractClientPlayer player,
                               float x, float y, float scale, float yawDeg,
                               float elapsedSec, String animName, long slotId, boolean mirrorX) {
        PlayerSkin skin = player.getSkin();
        ResourceLocation skinTexture = skin.texture();
        boolean slim = skin.model() == PlayerSkin.Model.SLIM;

        ResourceLocation modelLoc = slim ? ArenaFighterGeoModel.MODEL_SLIM : ArenaFighterGeoModel.MODEL_WIDE;
        if (!GeckoLibCache.getBakedModels().containsKey(modelLoc)) {
            return false;
        }
        BakedAnimations bakedAnimations = GeckoLibCache.getBakedAnimations().get(ArenaFighterGeoModel.ANIMATIONS);
        if (bakedAnimations == null) {
            return false;
        }

        // 资源热重载（F3+T）后 BakedAnimations 实例会替换，自动清空槽位缓存以立即生效新关键帧
        if (bakedAnimations != this.lastBakedAnimations) {
            this.slots.clear();
            this.lastBakedAnimations = bakedAnimations;
        }

        String effectiveAnim = resolveAnimationName(bakedAnimations, animName);
        if (effectiveAnim == null) {
            return false;
        }

        float clampedElapsed = Math.max(0f, elapsedSec);
        boolean isIdlePose = clampedElapsed <= 0.0001f;
        SlotState slot = this.slots.computeIfAbsent(slotId, k -> new SlotState());
        boolean restart = slot.animatable == null
                || !effectiveAnim.equals(slot.lastAnimName)
                || clampedElapsed < slot.lastElapsedSec - 0.05f;
        if (restart) {
            slot.animatable = new ArenaFighterAnimatable(slotId);
        } else if (slot.wasIdlePose && !isIdlePose) {
            slot.animatable.requestReset();
        }
        slot.lastAnimName = effectiveAnim;
        slot.lastElapsedSec = clampedElapsed;
        slot.wasIdlePose = isIdlePose;
        slot.animatable.updateFrame(skinTexture, slim, effectiveAnim, clampedElapsed);
        KongfuTrigger.AttackAnimSpec spec = KongfuTrigger.byId(effectiveAnim);
        boolean showHeld = spec != null && spec.showHeldItems();
        slot.animatable.updateHeldItems(player, showHeld);

        g.flush();
        PoseStack pose = g.pose();
        MultiBufferSource.BufferSource buf = g.bufferSource();
        float prevFogStart = RenderSystem.getShaderFogStart();
        float prevFogEnd = RenderSystem.getShaderFogEnd();
        pose.pushPose();
        try {
            // GUI 正交深度位于 -11000，必须临时关闭世界雾效防止 entityTranslucentEmissive / lightning 特效被雾裁剪成全透明
            RenderSystem.setShaderFogStart(Float.MAX_VALUE);
            RenderSystem.setShaderFogEnd(Float.MAX_VALUE);

            pose.translate(x, y, ENTITY_Z);
            pose.mulPose(new Quaternionf().rotateZ((float) Math.PI));
            // ★ 2026-12 镜像：守方反击爆回时把整个舞台在屏幕 X 方向翻过来，
            //   动画自带的「从左往右」前冲与挥击变成从右往左，与攻方爆回严格对称。
            if (mirrorX) {
                pose.scale(-1f, 1f, 1f);
            }
            pose.mulPose(Axis.YP.rotationDegrees(yawDeg));
            pose.scale(-scale, scale, scale);
            pose.mulPose(Axis.YP.rotationDegrees(180f));
            pose.scale(PLAYER_MODEL_SCALE, PLAYER_MODEL_SCALE, PLAYER_MODEL_SCALE);

            Lighting.setupForEntityInInventory();
            RenderSystem.enableDepthTest();
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);

            RenderType renderType = getGeoModel().getRenderType(slot.animatable, skinTexture);
            this.render(pose, slot.animatable, buf, renderType, null, LightTexture.FULL_BRIGHT, 0f);
            buf.endBatch();
            // 锦鲤长按「进攻」（消耗 2 方块值）：双 Pass 金色外扩描边 + 随时间滚动的金色流光叠加
            if (goldenAuraActive) {
                pose.pushPose();
                pose.scale(1.045f, 1.035f, 1.045f);
                float pulse = 0.72f + 0.28f * (float) Math.sin(clampedElapsed * 14.0f);
                RenderSystem.setShaderColor(1.0f, 0.84f * pulse + 0.16f, 0.22f, 0.85f);
                RenderType glowType = RenderType.entityTranslucentEmissive(skinTexture);
                this.render(pose, slot.animatable, buf, glowType, null, LightTexture.FULL_BRIGHT, 0f);
                buf.endBatch();
                RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
                pose.popPose();
            }
            // 爆回与常规武器普攻在正式播放期间（elapsed > 0）同步叠加 3D 刀光/拳风丝带与精确 3D 打击光点；
            // 备战第 0 帧定格待机时不触发任何刀光与光点。
            String trailKey = spec != null ? spec.trailKey() : "";
            if (clampedElapsed > 0.0001f && !trailKey.isEmpty()) {
                ArenaMotionTrailRenderer.renderTrails(pose, buf, trailKey, clampedElapsed);
                ArenaMotionTrailRenderer.renderHitSparksForAnim(pose, buf, trailKey, clampedElapsed, BAKKAI_GUI_CAM_ROT);
            }
        } finally {
            buf.endBatch();
            slot.animatable.updateHeldItems(null, false);
            RenderSystem.setShaderFogStart(prevFogStart);
            RenderSystem.setShaderFogEnd(prevFogEnd);
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
            RenderSystem.disableDepthTest();
            Lighting.setupFor3DItems();
            pose.popPose();
        }
        return true;
    }

    /** 查询指定动画名是否已在 {@code arena_kongfu.animation.json} 中烘焙就绪。 */
    public boolean hasAnimation(@Nullable String animName) {
        if (animName == null || animName.isEmpty()) {
            return false;
        }
        BakedAnimations baked = GeckoLibCache.getBakedAnimations().get(ArenaFighterGeoModel.ANIMATIONS);
        return baked != null && baked.getAnimation(animName) != null;
    }

    /** 查询已加载动画的实际时长（秒）；资源未加载或无该招式时返回 {@code fallbackSec}。 */
    public float getAnimationDurationSec(String animName, float fallbackSec) {
        BakedAnimations baked = GeckoLibCache.getBakedAnimations().get(ArenaFighterGeoModel.ANIMATIONS);
        if (baked == null || animName == null) {
            return fallbackSec;
        }
        Animation anim = baked.getAnimation(animName);
        if (anim == null || anim.length() <= 0.0 || anim.length() >= 1.0e9) {
            return fallbackSec;
        }
        return (float) (anim.length() / 20.0);
    }

    /** 清空全部槽位的动画控制器状态（回合重置或离开星斗场时调用）。 */
    public void resetSession() {
        this.slots.clear();
    }

    @Nullable
    private static String resolveAnimationName(BakedAnimations bakedAnimations, @Nullable String requested) {
        if (requested != null && !requested.isEmpty() && bakedAnimations.getAnimation(requested) != null) {
            return requested;
        }
        if (bakedAnimations.getAnimation(ArenaFighterAnimatable.ANIM_IDLE) != null) {
            return ArenaFighterAnimatable.ANIM_IDLE;
        }
        return null;
    }

    @Override
    public long getInstanceId(ArenaFighterAnimatable animatable) {
        return animatable.getSlotId();
    }

    @Override
    public void preRender(PoseStack poseStack, ArenaFighterAnimatable animatable, BakedGeoModel model,
                          @Nullable MultiBufferSource bufferSource, @Nullable VertexConsumer buffer,
                          boolean isReRender, float partialTick, int packedLight, int packedOverlay, int colour) {
        this.objectRenderTranslations = new Matrix4f(poseStack.last().pose());
        scaleModelForRender(this.scaleWidth, this.scaleHeight, poseStack, animatable, model,
                isReRender, partialTick, packedLight, packedOverlay);
        // 故意省略父类 GeoObjectRenderer 的 poseStack.translate(0.5f, 0.51f, 0.5f) 方块居中偏移
    }

    @Override
    public int getPackedOverlay(ArenaFighterAnimatable animatable, float u, float partialTick) {
        return this.activeOverlay;
    }
    @Override
    public void updateAnimatedTextureFrame(ArenaFighterAnimatable animatable) {
        // 玩家实时皮肤不是 GeckoLib 帧动画贴图，跳过 AnimatableTexture 查找，由 RenderType 正常绑定纹理
    }

    /**
     * 实时手持武器渲染层：在 {@code right_item} / {@code left_item} 掌心挂点处，
     * 以与原版 {@code ItemInHandLayer} 1:1 数学等价的局部变换渲染玩家当前真实主/副手物品（含附魔紫光与第三方模组武器）。
     */
    private static final class HeldItemLayer extends GeoRenderLayer<ArenaFighterAnimatable> {

        HeldItemLayer(GeoRenderer<ArenaFighterAnimatable> renderer) {
            super(renderer);
        }

        @Override
        public void renderForBone(PoseStack poseStack, ArenaFighterAnimatable animatable, GeoBone bone,
                                  RenderType renderType, MultiBufferSource bufferSource, VertexConsumer buffer,
                                  float partialTick, int packedLight, int packedOverlay) {
            if (!animatable.isShowHeldItems()) {
                return;
            }
            String name = bone.getName();
            boolean isRightBone = "right_item".equals(name);
            boolean isLeftBone = !isRightBone && "left_item".equals(name);
            if (!isRightBone && !isLeftBone) {
                return;
            }
            AbstractClientPlayer player = animatable.getHolderPlayer();
            if (player == null) {
                return;
            }
            boolean mainIsRight = player.getMainArm() == HumanoidArm.RIGHT;
            ItemStack stack = isRightBone
                    ? (mainIsRight ? player.getMainHandItem() : player.getOffhandItem())
                    : (mainIsRight ? player.getOffhandItem() : player.getMainHandItem());
            if (stack.isEmpty()) {
                return;
            }
            ItemDisplayContext displayCtx = isRightBone
                    ? ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                    : ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
            poseStack.pushPose();
            try {
                // prepMatrixForBone 已完成骨骼平移与旋转，此处仅平移到掌心枢轴并做原版等效 Rx(-90°) 朝向对齐
                RenderUtil.translateToPivotPoint(poseStack, bone);
                poseStack.translate(0.0f, -1.0f / 16.0f, -1.0f / 16.0f);
                poseStack.mulPose(Axis.XP.rotationDegrees(-90.0f));
                Minecraft.getInstance().getItemRenderer().renderStatic(
                        player, stack, displayCtx, isLeftBone, poseStack, bufferSource,
                        player.level(), packedLight, OverlayTexture.NO_OVERLAY, player.getId());
            } catch (Throwable ignored) {
            } finally {
                poseStack.popPose();
            }
        }
    }
}
