package com.besson.dice_game.client.compat.geckolib;

import java.util.HashMap;
import java.util.Map;

import javax.annotation.Nullable;

import com.besson.dice_game.client.arena.ArenaCaCinematics;
import com.besson.dice_game.client.arena.ArenaCaHitVfx;
import com.besson.dice_game.client.arena.ArenaMotionTrailRenderer;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.AbstractSkeleton;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.monster.piglin.AbstractPiglin;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import software.bernie.geckolib.cache.GeckoLibCache;
import com.besson.dice_game.client.compat.iris.ArenaIrisBridge;
import com.besson.dice_game.client.compat.iris.ArenaIrisStageController;

/**
 * 星斗场「CA 月牙醉崩」全屏 3D 透视电影舞台渲染器（仅由 {@link ArenaGeckoBridge} 内部调用）。
 *
 * <h2>坐标 1:1 严格对齐推导</h2>
 * <ul>
 *   <li>{@code export_ca_to_mod.py} 导出 Bedrock 资产时执行 {@code x_geo = -x_bb}、
 *       {@code rot_geo = [-rx, -ry, +rz]}；GeckoLib 4.9.4 在 {@code BakedModelFactory} 与
 *       {@code RenderUtil} 渲染时再次取反 X 与 X/Y 旋角，并执行 ZYX 欧拉旋转与 {@code / 16} 缩放。</li>
 *   <li>因此 GeckoLib 输出的顶点世界坐标与 Blockbench 内部空间完全一致：{@code P_world = P_bb / 16}
 *       （+Y 向上，16px = 1 格，地面 Y = 0）。</li>
 *   <li>{@code cinematics/ca.json} 的 19 镜头机位直接采自最终定稿 `.bbmodel` 的 {@code camera} 骨骼
 *       （BB 内部坐标 {@code eye} 与正向 ZYX 欧拉角 {@code rot}，相机本地前向 -Z、上向 +Y），
 *       视图矩阵即为 {@code V = R_cam^T · T(-eye / 16)}，攻方 {@code ca_atk}、守方 {@code ca_def}、
 *       S01 飘带 {@code ca_vfx} 与 3D 方块地面共享同一世界原点 (0, 0, 0)，零偏移零翻转。</li>
 * </ul>
 */
public final class ArenaCaStageRenderer {

    private static final float DEG2RAD = (float) (Math.PI / 180.0);

    /** 相机视角空间的主/辅方向光（+Y 上方、+Z 朝向镜头正面，确保 19 个机位均受光立体无倒置暗面）。 */
    private static final Vector3f STAGE_LIGHT_KEY = new Vector3f(0.28f, 0.88f, 0.72f).normalize();
    private static final Vector3f STAGE_LIGHT_FILL = new Vector3f(-0.36f, 0.58f, 0.52f).normalize();

    private static final ResourceLocation FALLBACK_FLOOR_TEX =
            ResourceLocation.withDefaultNamespace("textures/block/stone_bricks.png");
    private static final ResourceLocation FALLBACK_SKELETON_TEX =
            ResourceLocation.withDefaultNamespace("textures/entity/skeleton/skeleton.png");
    private static final ResourceLocation FALLBACK_ZOMBIE_TEX =
            ResourceLocation.withDefaultNamespace("textures/entity/zombie/zombie.png");

    /** 最后三段扣喉（S14a / S14b / S15）时间窗：自 S14a 切入 8.52s 起，至 S15 结束 9.96s 止（见 cinematics/ca.json）。 */
    private static final float THROAT_GRAB_START_SEC = 8.52f;
    private static final float THROAT_GRAB_END_SEC = 9.96f;

    /**
     * 最后三段扣喉时攻方「左手」在舞台世界空间的 Y 高度（格）。
     *
     * <p>取自 13 骨 FK 烘焙轨迹 {@code cinematics/vfx_trails.json} 三段扯喉弧
     * （{@code ca_s14a_rip} / {@code ca_s14b_rip} / {@code ca_s15_rip}）外刃锋点（拳端）的 Y 均值，
     * 与攻方模型在世界舞台 1:1 同源（16px = 1 格，地面 Y = 0）。</p>
     */
    private static final float L_HAND_TIP_Y_BLOCKS = 1.46f;

    /**
     * 计算最后三段扣喉时「无人形动作模板」目标需要叠加的 Y 轴高度偏移（世界空间，格；正 = 上移，负 = 下降）。
     *
     * <p>目标：让攻方左手（{@link #L_HAND_TIP_Y_BLOCKS}）刚好落在目标的喉咙（头部下方）高度。
     * 喉咙高度取「眼睛高度略下方」（{@code getEyeHeight() - 0.12}）与「碰撞箱顶部下方 15%」
     * （{@code getBbHeight() * 0.85}）两者的较小值 —— 矮胖生物（苦力怕 / 蜘蛛）按眼睛高度算，
     * 高个生物（末影人 / 铁傀儡）按头顶下方算，二者都不会让手够到头顶之上。
     * 目标越矮小偏移越大（整体上移），目标越高大偏移越小（整体下降）。</p>
     *
     * <p>偏移与本方法渲染时对超高生物施加的等比缩放（{@code bbH > 2.0 → 1.95 / bbH}）配套：
     * 喉咙高度同样按该缩放折算到世界空间。</p>
     *
     * @return 世界空间 Y 偏移（格）；不在扣喉时间窗内返回 {@code 0}
     */
    private static float computeThroatAlignShift(LivingEntity target, float elapsedSec) {
        if (target == null
                || elapsedSec < THROAT_GRAB_START_SEC - 1e-4f
                || elapsedSec > THROAT_GRAB_END_SEC + 1e-4f) {
            return 0f;
        }
        float bbH = Math.max(0.6f, target.getBbHeight());
        float scale = bbH > 2.0f ? Math.max(0.55f, 1.95f / bbH) : 1.0f;
        float eyeH;
        try {
            eyeH = target.getEyeHeight();
        } catch (Throwable ignored) {
            eyeH = bbH * 0.85f;
        }
        if (!(eyeH > 0.05f) || eyeH > bbH) {
            eyeH = bbH * 0.85f;
        }
        float throat = Math.min(eyeH - 0.12f, bbH * 0.85f);
        return L_HAND_TIP_Y_BLOCKS - throat * scale;
    }

    private final ArenaFighterGeoRenderer fighterRenderer;
    private final ArenaCaVfxGeoRenderer vfxRenderer;
    private static final Map<Block, ResourceLocation> floorTexCache = new HashMap<>();

    public ArenaCaStageRenderer(ArenaFighterGeoRenderer fighterRenderer, ArenaCaVfxGeoRenderer vfxRenderer) {
        this.fighterRenderer = fighterRenderer;
        this.vfxRenderer = vfxRenderer;
    }

    /** 校验 CA 全套资产（分镜 JSON、双人 13 骨动画、玩家模型、S01 独立飘带）是否全部就绪。 */
    public boolean isReady() {
        return ArenaCaCinematics.get() != null
                && fighterRenderer.hasAnimation(ArenaFighterAnimatable.ANIM_CA_ATK)
                && fighterRenderer.hasAnimation(ArenaFighterAnimatable.ANIM_CA_DEF)
                && GeckoLibCache.getBakedModels().containsKey(ArenaFighterGeoModel.MODEL_WIDE)
                && vfxRenderer.hasAssetsReady();
    }

    public void resetSession() {
        vfxRenderer.resetSession();
    }

    /** 响应 F3+T / 资源包切换重载：清空 CA 3D 舞台方块地台贴图路径缓存。 */
    public static void clearCache() {
        floorTexCache.clear();
    }

    /**
     * 在当前星斗场界面内渲染 CA 3D 透视电影舞台（含 3D 方块地台、双人角色与 S01 双层 3D 飘带），
     * 并在 {@code finally} 块内严格恢复原版 GUI 正交投影、ModelViewStack、雾效、深度与光照状态。
     *
     * @return 渲染成功时返回当前帧的 {@link ArenaCaCinematics.CameraSample}（供外层绘制 2D 电影后期）；
     *         资产未就绪或异常时返回 {@code null}。
     */
    @Nullable
    public ArenaCaCinematics.CameraSample renderStage(GuiGraphics g, int width, int height,
                                                      AbstractClientPlayer attacker,
                                                      @Nullable LivingEntity defender,
                                                      float elapsedSec,
                                                      boolean defHurtFlash,
                                                      float shakePx) {
        if (g == null || attacker == null || width <= 0 || height <= 0) {
            return null;
        }
        ArenaCaCinematics cin = ArenaCaCinematics.get();
        if (cin == null || !isReady()) {
            return null;
        }
        float clampedT = Math.max(0f, Math.min(cin.totalSeconds(), elapsedSec));
        ArenaCaCinematics.CameraSample cam = cin.sampleCamera(clampedT);

        g.flush();
        Minecraft mc = Minecraft.getInstance();
        MultiBufferSource.BufferSource buf = mc.renderBuffers().bufferSource();

        // 备份 GUI 全部关键 OpenGL 状态，确保无论是否异常均 100% 还原
        RenderSystem.backupProjectionMatrix();
        Matrix4fStack mvStack = RenderSystem.getModelViewStack();
        mvStack.pushMatrix();
        float prevFogStart = RenderSystem.getShaderFogStart();
        float prevFogEnd = RenderSystem.getShaderFogEnd();

        try {
            mvStack.identity();
            RenderSystem.applyModelViewMatrix();

            float aspect = Math.max(0.5f, (float) width / (float) Math.max(1, height));
            float fovDeg = Math.max(18f, Math.min(95f, cam.fov()));
            Matrix4f proj = new Matrix4f().setPerspective(fovDeg * DEG2RAD, aspect, 0.05f, 128.0f);
            RenderSystem.setProjectionMatrix(proj, VertexSorting.DISTANCE_TO_ORIGIN);

            RenderSystem.setShaderFogStart(Float.MAX_VALUE);
            RenderSystem.setShaderFogEnd(Float.MAX_VALUE);

            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, false);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);

            // 相机世界旋转四元数 R_cam = Rz(rz) · Ry(ry) · Rx(rx)（保留原值供 3D 打击特效面向镜头）
            Quaternionf qCamWorld = new Quaternionf()
                    .rotateZ(cam.rotZ() * DEG2RAD)
                    .rotateY(cam.rotY() * DEG2RAD)
                    .rotateX(cam.rotX() * DEG2RAD);
            Quaternionf qCamView = new Quaternionf(qCamWorld).conjugate();

            ArenaCaHitVfx.ActivePointLight hitLight = ArenaCaHitVfx.sampleActiveLight(clampedT);
            if (hitLight != null && hitLight.intensity() > 0.05f) {
                // 命中瞬间动态偏转视角空间主方向光，令角色靠近击打部位的躯干与面部被闪光照亮
                float blend = Math.min(0.82f, hitLight.intensity() * 0.45f);
                Vector3f hitDirView = new Vector3f(
                        hitLight.wx() - cam.eyeX() / 16.0f,
                        hitLight.wy() - cam.eyeY() / 16.0f,
                        hitLight.wz() - cam.eyeZ() / 16.0f);
                if (hitDirView.lengthSquared() > 1e-4f) {
                    hitDirView.negate().rotate(qCamView).normalize();
                    Vector3f dynKey = new Vector3f(STAGE_LIGHT_KEY).lerp(hitDirView, blend).normalize();
                    Vector3f dynFill = new Vector3f(STAGE_LIGHT_FILL).lerp(hitDirView, blend * 0.65f).normalize();
                    RenderSystem.setShaderLights(dynKey, dynFill);
                } else {
                    RenderSystem.setShaderLights(STAGE_LIGHT_KEY, STAGE_LIGHT_FILL);
                }
            } else {
                RenderSystem.setShaderLights(STAGE_LIGHT_KEY, STAGE_LIGHT_FILL);
            }

            PoseStack stagePose = new PoseStack();
            stagePose.pushPose();
            try {
                // 微量镜头打击震动（在相机视角空间内施加，不影响角色间相对接触精度）
                if (shakePx > 0.01f) {
                    double ms = System.nanoTime() / 1_000_000.0;
                    float sx = (float) Math.sin(ms * 0.90) * shakePx * 0.0022f;
                    float sy = (float) Math.cos(ms * 1.13) * shakePx * 0.0016f;
                    stagePose.translate(sx, sy, 0f);
                }

                // 相机视图变换：V = R_cam^T · T(-eye / 16)
                stagePose.mulPose(qCamView);
                stagePose.translate(-cam.eyeX() / 16.0f, -cam.eyeY() / 16.0f, -cam.eyeZ() / 16.0f);

                // 1. 3D 透视方块地台（含命中点逐顶点动态点光源反光斑）
                drawArenaFloor(stagePose, buf, attacker, cam.filter(), hitLight,
                        LightTexture.FULL_BRIGHT, true, true);
                buf.endBatch();

                // 2. 攻方角色（实时玩家皮肤 + Wide/Slim 13 骨 CA 动画）
                renderAttacker(stagePose, buf, attacker, clampedT, LightTexture.FULL_BRIGHT);

                // 3. 守方角色（S01 特写按分镜 hideDefender 隐藏；其余镜头多模板分流渲染）
                if (defender != null && !cam.hideDefender()) {
                    renderDefender(stagePose, buf, defender, cin, clampedT, defHurtFlash, LightTexture.FULL_BRIGHT);
                }
                buf.endBatch();

                // 4. S01 独立双层 3D 发光飘带（深度测试开 + 深度写入关，人物之后绘制自然前后遮挡）
                if (clampedT <= 1.74f) {
                    stagePose.pushPose();
                    vfxRenderer.renderInWorldPose(stagePose, buf, clampedT);
                    stagePose.popPose();
                    buf.endBatch();
                }

                // 5. 街霸6 拳脚挥动 3D 空气流光丝带 + 3D 命中点光核/放射火花/冲击环/飞溅火星
                ArenaMotionTrailRenderer.renderTrails(stagePose, buf, ArenaMotionTrailRenderer.ANIM_KEY_CA, clampedT);
                ArenaCaHitVfx.render3dHitSparks(stagePose, buf, clampedT, qCamWorld);
                buf.endBatch();
            } finally {
                stagePose.popPose();
            }
            return cam;
        } finally {
            buf.endBatch();
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
            RenderSystem.depthMask(true);
            RenderSystem.disableDepthTest();
            RenderSystem.setShaderFogStart(prevFogStart);
            RenderSystem.setShaderFogEnd(prevFogEnd);
            mvStack.popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.restoreProjectionMatrix();
            Lighting.setupFor3DItems();
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, false);
        }
    }

    /**
     * 在 Iris 世界渲染层（{@code AFTER_ENTITIES} 或 {@code ShadowRenderer} 阴影阶段）绘制 CA 舞台不透明主体：
     * 实心 3D 地台（高空避障模式时）+ 攻守双方 13 骨角色模型。
     *
     * <p>绝不修改投影矩阵或视图矩阵，完全服从 Minecraft 与 Iris 光影的相机、光照与阴影管线。</p>
     */
    public boolean renderWorldOpaque(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                     AbstractClientPlayer attacker, @Nullable LivingEntity defender,
                                     ArenaCaCinematics.CameraSample cam, float elapsedSec,
                                     boolean defHurtFlash, boolean drawFloor,
                                     int basePackedLight, boolean shadowPass) {
        if (stagePose == null || buf == null || attacker == null || cam == null) {
            return false;
        }
        ArenaCaCinematics cin = ArenaCaCinematics.get();
        if (cin == null || !isReady()) {
            return false;
        }
        float clampedT = Math.max(0f, Math.min(cin.totalSeconds(), elapsedSec));
        ArenaCaHitVfx.ActivePointLight hitLight = shadowPass ? null : ArenaCaHitVfx.sampleActiveLight(clampedT);
        int actorLight = shadowPass ? basePackedLight : ArenaCaHitVfx.boostPackedLight(basePackedLight, clampedT);

        if (drawFloor) {
            drawArenaFloor(stagePose, buf, attacker, cam.filter(), hitLight, basePackedLight, true, false);
        }
        renderAttacker(stagePose, buf, attacker, clampedT, actorLight);
        if (defender != null && !cam.hideDefender()) {
            renderDefender(stagePose, buf, defender, cin, clampedT, !shadowPass && defHurtFlash, actorLight);
        }
        if (!shadowPass) {
            buf.endBatch();
        }
        return true;
    }

    /**
     * 在 Iris 世界渲染层半透明/自发光阶段（{@code AFTER_PARTICLES}）绘制 CA 舞台半透明裙边、
     * S01 双层 3D 发光飘带与街霸6 3D 命中打击特效（直接触发 Iris 光影原生 Bloom 泛光）。
     */
    public boolean renderWorldTranslucent(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                          AbstractClientPlayer attacker,
                                          ArenaCaCinematics.CameraSample cam, float elapsedSec,
                                          boolean drawFloor, int basePackedLight,
                                          Quaternionf camRotation) {
        if (stagePose == null || buf == null || attacker == null || cam == null) {
            return false;
        }
        ArenaCaCinematics cin = ArenaCaCinematics.get();
        if (cin == null || !isReady()) {
            return false;
        }
        float clampedT = Math.max(0f, Math.min(cin.totalSeconds(), elapsedSec));
        ArenaCaHitVfx.ActivePointLight hitLight = ArenaCaHitVfx.sampleActiveLight(clampedT);

        if (drawFloor) {
            drawArenaFloor(stagePose, buf, attacker, cam.filter(), hitLight, basePackedLight, false, true);
        }
        if (clampedT <= 1.74f) {
            stagePose.pushPose();
            vfxRenderer.renderInWorldPose(stagePose, buf, clampedT);
            stagePose.popPose();
        }
        ArenaMotionTrailRenderer.renderTrails(stagePose, buf, ArenaMotionTrailRenderer.ANIM_KEY_CA, clampedT);
        ArenaCaHitVfx.render3dHitSparks(stagePose, buf, clampedT, camRotation);
        buf.endBatch();
        return true;
    }

    /**
     * 在世界渲染层（Iris 常规星斗场或 Shadow Pass）以当前 {@code stagePose} 渲染单个自定义招式玩家模型
     * （如「爆回」{@code animation.dice_game.bakkai}），并自动按原版 15/16 玩家比例缩放。
     */
    public boolean renderCustomFighterInWorld(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                              AbstractClientPlayer player, String animName,
                                              float elapsedSec, long slotId, int packedLight) {
        if (stagePose == null || buf == null || player == null || animName == null || animName.isEmpty()) {
            return false;
        }
        PlayerSkin skin = player.getSkin();
        ArenaFighterAnimatable.ModelVariant variant =
                skin.model() == PlayerSkin.Model.SLIM
                        ? ArenaFighterAnimatable.ModelVariant.SLIM
                        : ArenaFighterAnimatable.ModelVariant.WIDE;
        com.besson.dice_game.combat.KongfuTrigger.AttackAnimSpec spec =
                com.besson.dice_game.combat.KongfuTrigger.byId(animName);
        boolean showHeld = spec != null && spec.showHeldItems();
        stagePose.pushPose();
        try {
            stagePose.scale(0.9375f, 0.9375f, 0.9375f);
            return fighterRenderer.renderInWorldPose(
                    stagePose, buf, skin.texture(), variant,
                    animName, elapsedSec, slotId,
                    packedLight, OverlayTexture.NO_OVERLAY,
                    player, showHeld);
        } finally {
            stagePose.popPose();
        }
    }

    private void renderAttacker(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                AbstractClientPlayer attacker, float elapsedSec, int packedLight) {
        PlayerSkin atkSkin = attacker.getSkin();
        ArenaFighterAnimatable.ModelVariant atkVar =
                atkSkin.model() == PlayerSkin.Model.SLIM
                        ? ArenaFighterAnimatable.ModelVariant.SLIM
                        : ArenaFighterAnimatable.ModelVariant.WIDE;
        stagePose.pushPose();
        fighterRenderer.renderInWorldPose(
                stagePose, buf, atkSkin.texture(), atkVar,
                ArenaFighterAnimatable.ANIM_CA_ATK, elapsedSec,
                ArenaGeckoBridge.SLOT_ATTACKER,
                packedLight, OverlayTexture.NO_OVERLAY);
        stagePose.popPose();
    }

    /**
     * 守方多模板路由：
     * <ul>
     *   <li>玩家 → 实时皮肤 + Wide/Slim 13 骨完整受击动画；</li>
     *   <li>骷髅族（骷髅/流浪者/凋灵骷髅/沼骸）→ 64×32 细骨 13 骨完整受击动画；</li>
     *   <li>僵尸系成人（僵尸/尸壳/溺尸/僵尸猪灵/僵尸村民）→ 镜像四肢 13 骨完整受击动画；</li>
     *   <li>猪灵系成人（猪灵/猪灵蛮兵）→ Wide 13 骨完整受击动画；</li>
     *   <li>其余非人形生物（蜘蛛/苦力怕/末影人/铁傀儡/幼体/模组怪）→ 原版 EntityRenderDispatcher
     *       实时跟随 50Hz {@code defBodyTrack} 位移与受击姿态。</li>
     * </ul>
     */
    private void renderDefender(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                LivingEntity defender, ArenaCaCinematics cin,
                                float elapsedSec, boolean hurtFlash, int packedLight) {
        int overlay = hurtFlash
                ? OverlayTexture.pack(OverlayTexture.u(0f), OverlayTexture.v(true))
                : OverlayTexture.NO_OVERLAY;

        // 1) 玩家守方
        if (defender instanceof AbstractClientPlayer defPlayer) {
            PlayerSkin skin = defPlayer.getSkin();
            ArenaFighterAnimatable.ModelVariant variant =
                    skin.model() == PlayerSkin.Model.SLIM
                            ? ArenaFighterAnimatable.ModelVariant.SLIM
                            : ArenaFighterAnimatable.ModelVariant.WIDE;
            stagePose.pushPose();
            fighterRenderer.renderInWorldPose(
                    stagePose, buf, skin.texture(), variant,
                    ArenaFighterAnimatable.ANIM_CA_DEF, elapsedSec,
                    ArenaGeckoBridge.SLOT_DEFENDER,
                    packedLight, overlay);
            stagePose.popPose();
            return;
        }

        // 2) 骷髅族 13 骨模板
        if (defender instanceof AbstractSkeleton
                && GeckoLibCache.getBakedModels().containsKey(ArenaFighterGeoModel.MODEL_SKELETON)) {
            ResourceLocation tex = resolveEntityTexture(defender);
            if (tex == null) {
                tex = FALLBACK_SKELETON_TEX;
            }
            stagePose.pushPose();
            boolean ok = fighterRenderer.renderInWorldPose(
                    stagePose, buf, tex, ArenaFighterAnimatable.ModelVariant.SKELETON,
                    ArenaFighterAnimatable.ANIM_CA_DEF, elapsedSec,
                    ArenaGeckoBridge.SLOT_DEFENDER,
                    packedLight, overlay);
            stagePose.popPose();
            if (ok) {
                return;
            }
        }

        // 3) 僵尸族成人 13 骨镜像模板
        if (defender instanceof Zombie && !defender.isBaby()
                && GeckoLibCache.getBakedModels().containsKey(ArenaFighterGeoModel.MODEL_HUMANOID_LEGACY)) {
            ResourceLocation tex = resolveEntityTexture(defender);
            if (tex == null) {
                tex = FALLBACK_ZOMBIE_TEX;
            }
            stagePose.pushPose();
            boolean ok = fighterRenderer.renderInWorldPose(
                    stagePose, buf, tex, ArenaFighterAnimatable.ModelVariant.HUMANOID_LEGACY,
                    ArenaFighterAnimatable.ANIM_CA_DEF, elapsedSec,
                    ArenaGeckoBridge.SLOT_DEFENDER,
                    packedLight, overlay);
            stagePose.popPose();
            if (ok) {
                return;
            }
        }

        // 4) 猪灵族成人（64×64 标准左右独立四肢 UV，直接适配 Wide 13 骨模板）
        if (defender instanceof AbstractPiglin && !defender.isBaby()) {
            ResourceLocation tex = resolveEntityTexture(defender);
            if (tex != null) {
                stagePose.pushPose();
                boolean ok = fighterRenderer.renderInWorldPose(
                        stagePose, buf, tex, ArenaFighterAnimatable.ModelVariant.WIDE,
                        ArenaFighterAnimatable.ANIM_CA_DEF, elapsedSec,
                        ArenaGeckoBridge.SLOT_DEFENDER,
                        packedLight, overlay);
                stagePose.popPose();
                if (ok) {
                    return;
                }
            }
        }

        // 5) 非人形生物（苦力怕 / 蜘蛛 / 末影人 / 幼体 / 其他模组实体）：原版渲染器跟随 50Hz defBodyTrack
        renderVanillaDefenderFallback(stagePose, buf, defender, cin, elapsedSec, hurtFlash, packedLight);
    }

    private void renderVanillaDefenderFallback(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                               LivingEntity defender, ArenaCaCinematics cin,
                                               float elapsedSec, boolean hurtFlash, int packedLight) {
        ArenaCaCinematics.DefBodySample db = cin.sampleDefBody(elapsedSec);
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        EntityRenderDispatcher dispatcher = mc.getEntityRenderDispatcher();

        int origHurt = defender.hurtTime;
        int origHurtDur = defender.hurtDuration;
        float or0 = defender.getYRot();
        float or1 = defender.yRotO;
        float or2 = defender.yBodyRot;
        float or3 = defender.yBodyRotO;
        float or4 = defender.getYHeadRot();
        float or5 = defender.yHeadRotO;

        stagePose.pushPose();
        try {
            defender.hurtTime = hurtFlash ? 10 : 0;
            defender.hurtDuration = hurtFlash ? 10 : origHurtDur;
            defender.setYRot(0f);
            defender.yRotO = 0f;
            defender.yBodyRot = 0f;
            defender.yBodyRotO = 0f;
            defender.setYHeadRot(0f);
            defender.yHeadRotO = 0f;

            // 与 def_all_body 骨骼矩阵完全等价：平移 → 移至腰心枢轴 (0, 12/16, 0) → ZYX 旋转 → 退回脚底 → Y+180° 对齐 -Z 朝向
            // ★ 2026-12（本次）：最后三段扣喉（S14a 8.52s / S14b 8.78s / S15 9.00..9.96s）对「无人形动作模板」的目标做 Y 轴高度对齐 ——
            //   让动画里攻方左手（世界 Y ≈ L_HAND_TIP_Y_BLOCKS，13 骨 FK 烘焙值，见 cinematics/vfx_trails.json 的
            //   ca_s14a_rip / ca_s14b_rip / ca_s15_rip 外刃锋点）刚好卡在目标「头部下方 / 喉咙」的高度：
            //   大体型整体下降、小体型整体上移。偏移在世界空间叠加（在身体旋转与体型缩放之前），不受身体倾斜与缩放影响。
            float throatShift = computeThroatAlignShift(defender, elapsedSec);
            stagePose.translate(db.x() / 16.0f, db.y() / 16.0f + throatShift, db.z() / 16.0f);
            stagePose.translate(0.0f, 0.75f, 0.0f);
            Quaternionf qBody = new Quaternionf()
                    .rotateZ(db.rz() * DEG2RAD)
                    .rotateY(db.ry() * DEG2RAD)
                    .rotateX(db.rx() * DEG2RAD);
            stagePose.mulPose(qBody);
            stagePose.translate(0.0f, -0.75f, 0.0f);
            stagePose.mulPose(Axis.YP.rotationDegrees(180f));

            float bbH = Math.max(0.6f, defender.getBbHeight());
            if (bbH > 2.0f) {
                float sc = Math.max(0.55f, 1.95f / bbH);
                stagePose.scale(sc, sc, sc);
            }

            // 关键：必须登记「本实体正由舞台亲手绘制」的重入守卫，否则 dispatcher.render 触发的
            // RenderLivingEvent.Pre 会被 ArenaIrisStageController 当成「原位重影」取消，
            // 非模板生物（蜘蛛/苦力怕/烈焰人/末影人/模组怪等，含阴影 pass）在开光影时整只不渲染。
            // 守卫按实体实例登记，支持主 pass / 阴影 pass / 材质多遍的嵌套渲染。
            runGuarded(defender, () -> {
                dispatcher.setRenderShadow(false);
                try {
                    dispatcher.render(defender, 0.0, 0.0, 0.0, 0.0f, 1.0f, stagePose, buf, packedLight);
                } catch (Exception ignored) {
                }
            });
        } finally {
            dispatcher.setRenderShadow(true);
            stagePose.popPose();
            defender.hurtTime = origHurt;
            defender.hurtDuration = origHurtDur;
            defender.setYRot(or0);
            defender.yRotO = or1;
            defender.yBodyRot = or2;
            defender.yBodyRotO = or3;
            defender.setYHeadRot(or4);
            defender.yHeadRotO = or5;
        }
    }

    /**
     * 在星斗场舞台实体重入守卫内执行渲染动作。
     *
     * <p>未安装 Iris 时直接执行：{@code ArenaIrisStageController} 内部引用 Iris 专用类型，
     * 无 Iris 环境绝不能触发它的类加载（只在真正需要时按 {@link ArenaIrisBridge#isAvailable()} 分支进入）。</p>
     */
    private static void runGuarded(LivingEntity entity, Runnable action) {
        if (action == null) {
            return;
        }
        if (ArenaIrisBridge.isAvailable()) {
            ArenaIrisStageController.runWithStageEntityGuard(entity, action);
        } else {
            action.run();
        }
    }

    /**
     * 绘制 3D 透视方块地台：
     * 内圈 12×12 格（{@code x,z ∈ [-6, +6]}）用不透明 {@code entitySolid} 扎实承托双人落脚与深度；
     * 外圈 6..11 格用 {@code entityTranslucent} 按径向距离平滑渐隐至透明，避免出现生硬方形切边。
     */
    private void drawArenaFloor(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                LivingEntity anchor, String filter,
                                @Nullable ArenaCaHitVfx.ActivePointLight hitLight,
                                int packedLight, boolean drawSolid, boolean drawFade) {
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        BlockPos pos = anchor.blockPosition();
        BlockState surface = sampleSurfaceBlock(level, pos);
        ResourceLocation tex = resolveFloorTexture(surface.getBlock());

        // 生物群系染色（草方块 / 苔藓等灰度顶面自动套真实群系色调）
        float tr = 1f;
        float tg = 1f;
        float tb = 1f;
        if (level != null) {
            try {
                int biomeCol = mc.getBlockColors().getColor(surface, level, pos.below(), 0);
                if (biomeCol != -1) {
                    tr = ((biomeCol >> 16) & 0xFF) / 255f;
                    tg = ((biomeCol >> 8) & 0xFF) / 255f;
                    tb = (biomeCol & 0xFF) / 255f;
                }
            } catch (Exception ignored) {
            }
            if (surface.is(Blocks.GRASS_BLOCK) && tr > 0.99f && tg > 0.99f && tb > 0.99f) {
                tr = 0.56f;
                tg = 0.78f;
                tb = 0.40f;
            }
        }

        // 按分镜氛围轻度调暗/调色地面，保证 S01 红暗、S04 橙暗地与 S08~S15 电影冷灰都与人物融为一体
        float mr;
        float mg;
        float mb;
        switch (filter) {
            case "warm_red_dark" -> {
                mr = 0.52f;
                mg = 0.34f;
                mb = 0.32f;
            }
            case "dark_impact" -> {
                mr = 0.58f;
                mg = 0.44f;
                mb = 0.38f;
            }
            case "dark_orange_floor" -> {
                mr = 0.72f;
                mg = 0.48f;
                mb = 0.30f;
            }
            case "normal_night" -> {
                mr = 0.68f;
                mg = 0.72f;
                mb = 0.84f;
            }
            case "cinema_cold_smoke" -> {
                mr = 0.56f;
                mg = 0.64f;
                mb = 0.72f;
            }
            case "cinema_topdown" -> {
                // 黑白俯拍段保持通透明度，避免与滤镜叠加后发暗
                mr = 0.74f;
                mg = 0.74f;
                mb = 0.76f;
            }
            case "cinema_ink_smoke", "cinema_dark_tension" -> {
                mr = 0.68f;
                mg = 0.70f;
                mb = 0.72f;
            }
            case "cinema_flash_peak1", "cinema_flash_peak2_ink" -> {
                // 黑白终爆段保持清爽中性灰，彻底消除原偏红染色与发暗
                mr = 0.76f;
                mg = 0.76f;
                mb = 0.76f;
            }
            default -> {
                mr = 0.96f;
                mg = 0.96f;
                mb = 0.96f;
            }
        }

        float baseR = tr * mr;
        float baseG = tg * mg;
        float baseB = tb * mb;

        float y = -0.004f;
        PoseStack.Pose last = stagePose.last();
        boolean fineLight = hitLight != null && hitLight.intensity() > 0.02f;

        // 内圈不透明地台（18×18 格；命中点光源活跃时对中心 8×8 格做 0.5 格细分，使地面反光斑边缘圆润顺滑）
        if (drawSolid) {
            VertexConsumer solidVc = buf.getBuffer(RenderType.entitySolid(tex));
            for (int gx = -9; gx < 9; gx++) {
                for (int gz = -9; gz < 9; gz++) {
                    if (fineLight && gx >= -4 && gx < 4 && gz >= -4 && gz < 4) {
                        for (int sx = 0; sx < 2; sx++) {
                            for (int sz = 0; sz < 2; sz++) {
                                float x0 = gx + sx * 0.5f;
                                float z0 = gz + sz * 0.5f;
                                putLitFloorQuad(solidVc, last, x0, z0, 0.5f,
                                        sx * 0.5f, sz * 0.5f, 0.5f, y,
                                        baseR, baseG, baseB, hitLight, packedLight,
                                        255, 255, 255, 255);
                            }
                        }
                    } else {
                        putLitFloorQuad(solidVc, last, gx, gz, 1.0f,
                                0f, 0f, 1.0f, y,
                                baseR, baseG, baseB, hitLight, packedLight,
                                255, 255, 255, 255);
                    }
                }
            }
        }

        // 外圈径向渐隐裙边（r ∈ [9, 14] 格）
        if (drawFade) {
            VertexConsumer fadeVc = buf.getBuffer(RenderType.entityTranslucent(tex));
            for (int gx = -14; gx < 14; gx++) {
                for (int gz = -14; gz < 14; gz++) {
                    if (gx >= -9 && gx < 9 && gz >= -9 && gz < 9) {
                        continue;
                    }
                    int a00 = radialAlpha(gx, gz);
                    int a01 = radialAlpha(gx, gz + 1);
                    int a11 = radialAlpha(gx + 1, gz + 1);
                    int a10 = radialAlpha(gx + 1, gz);
                    if (a00 == 0 && a01 == 0 && a11 == 0 && a10 == 0) {
                        continue;
                    }
                    putLitFloorQuad(fadeVc, last, gx, gz, 1.0f,
                            0f, 0f, 1.0f, y,
                            baseR, baseG, baseB, hitLight, packedLight,
                            a00, a01, a11, a10);
                }
            }
        }
    }

    private static int radialAlpha(float x, float z) {
        float dist = (float) Math.hypot(x, z);
        if (dist <= 9.0f) {
            return 255;
        }
        if (dist >= 14.0f) {
            return 0;
        }
        float u = 1f - (dist - 9.0f) / (14.0f - 9.0f);
        return Math.max(0, Math.min(255, Math.round(u * u * 255f)));
    }

    private static void putLitFloorQuad(VertexConsumer vc, PoseStack.Pose pose,
                                        float x0, float z0, float step,
                                        float u0, float v0, float uvStep, float y,
                                        float baseR, float baseG, float baseB,
                                        @Nullable ArenaCaHitVfx.ActivePointLight hitLight,
                                        int packedLight,
                                        int a00, int a01, int a11, int a10) {
        // CCW 朝 +Y 法线（从上方俯视逆时针），每顶点独立计算点光源衰减
        float x1 = x0 + step;
        float z1 = z0 + step;
        float u1 = u0 + uvStep;
        float v1 = v0 + uvStep;
        emitLitFloorVertex(vc, pose, x0, y, z0, u0, v0, baseR, baseG, baseB, hitLight, packedLight, a00);
        emitLitFloorVertex(vc, pose, x0, y, z1, u0, v1, baseR, baseG, baseB, hitLight, packedLight, a01);
        emitLitFloorVertex(vc, pose, x1, y, z1, u1, v1, baseR, baseG, baseB, hitLight, packedLight, a11);
        emitLitFloorVertex(vc, pose, x1, y, z0, u1, v0, baseR, baseG, baseB, hitLight, packedLight, a10);
    }

    private static void emitLitFloorVertex(VertexConsumer vc, PoseStack.Pose pose,
                                           float x, float y, float z, float u, float v,
                                           float baseR, float baseG, float baseB,
                                           @Nullable ArenaCaHitVfx.ActivePointLight hitLight,
                                           int packedLight, int a) {
        float r = baseR;
        float g = baseG;
        float b = baseB;
        int vLight = packedLight;
        if (hitLight != null) {
            float[] rgb = {r, g, b};
            ArenaCaHitVfx.accumulateFloorLight(hitLight, x, y, z, rgb);
            float boost = Math.max(rgb[0] - r, Math.max(rgb[1] - g, rgb[2] - b));
            r = rgb[0];
            g = rgb[1];
            b = rgb[2];
            if (boost > 0.02f && packedLight != LightTexture.FULL_BRIGHT) {
                int blk = Math.max(LightTexture.block(packedLight), Math.min(15, Math.round(boost * 18f)));
                vLight = LightTexture.pack(blk, LightTexture.sky(packedLight));
            }
        }
        int cr = Math.max(0, Math.min(255, Math.round(r * 255f)));
        int cg = Math.max(0, Math.min(255, Math.round(g * 255f)));
        int cb = Math.max(0, Math.min(255, Math.round(b * 255f)));
        vc.addVertex(pose, x, y, z)
                .setColor(cr, cg, cb, a)
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(vLight)
                .setNormal(pose, 0f, 1f, 0f);
    }

    private static BlockState sampleSurfaceBlock(@Nullable Level level, BlockPos feet) {
        if (level != null) {
            for (int dy = 1; dy <= 3; dy++) {
                BlockPos p = feet.below(dy);
                try {
                    if (level.isLoaded(p)) {
                        BlockState st = level.getBlockState(p);
                        if (!st.isAir() && st.getFluidState().isEmpty()) {
                            return st;
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            if (level.dimension() == Level.NETHER) {
                return Blocks.NETHERRACK.defaultBlockState();
            }
            if (level.dimension() == Level.END) {
                return Blocks.END_STONE.defaultBlockState();
            }
        }
        return Blocks.GRASS_BLOCK.defaultBlockState();
    }

    private ResourceLocation resolveFloorTexture(Block block) {
        ResourceLocation cached = floorTexCache.get(block);
        if (cached != null) {
            return cached;
        }
        Minecraft mc = Minecraft.getInstance();
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        ResourceLocation found = null;
        if (id != null) {
            String ns = id.getNamespace();
            String path = id.getPath();
            for (String cand : new String[]{path + "_top", path, path + "_side"}) {
                ResourceLocation rl = ResourceLocation.fromNamespaceAndPath(ns, "textures/block/" + cand + ".png");
                try {
                    if (mc.getResourceManager().getResource(rl).isPresent()) {
                        found = rl;
                        break;
                    }
                } catch (Exception ignored) {
                }
            }
        }
        if (found == null) {
            found = FALLBACK_FLOOR_TEX;
        }
        floorTexCache.put(block, found);
        return found;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    @Nullable
    private static ResourceLocation resolveEntityTexture(Entity entity) {
        try {
            EntityRenderer renderer = Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(entity);
            if (renderer == null) {
                return null;
            }
            return renderer.getTextureLocation(entity);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
