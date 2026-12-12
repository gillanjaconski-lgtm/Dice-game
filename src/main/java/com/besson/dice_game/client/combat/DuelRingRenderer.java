package com.besson.dice_game.client.combat;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.joml.Matrix4f;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.duel.DuelTag;
import com.besson.dice_game.net.WorldVfxPayload;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BeaconRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/**
 * 世界内 3D 视觉特效渲染器（{@link RenderLevelStageEvent.Stage#AFTER_ENTITIES}）：
 * <ol>
 *   <li>星斗场决斗双方脚下缓慢旋转的红蓝双色发光圆环（旁观者可见）；</li>
 *   <li>传送起跳与落地的青色圆环 + 向上升起的半透明青色光柱（持续 0.9s，平滑渐隐）；</li>
 *   <li>星愿之力（{@code dice_game:wish}）螺旋上升的半透明深蓝+紫色混合飘带（持续 1.5s）；</li>
 *   <li>激光伤害牌（对怪激光 / 轨道炮）命中处的<b>红色信标光柱</b>（原版 BeaconRenderer 画法，半径快速缩放抖动）；</li>
 *   <li>二踢脚（定向爆破）命中的<b>原版彩色烟花爆炸</b>（服务端只发包，客户端起 {@code FireworkParticles.Starter}）。</li>
 * </ol>
 *
 * <p>严格遵守单 RenderType 顺序绘制，不同时持有多个非固定 RenderType 的 {@link VertexConsumer}，避免
 * {@code Not building!} 崩溃。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class DuelRingRenderer {

    /** 使用原版纯白纹理配合顶点色实现平滑半透明发光几何体（全光影/原版通用）。 */
    private static final ResourceLocation WHITE_TEX =
            ResourceLocation.withDefaultNamespace("textures/misc/white.png");

    private static final long TELEPORT_DURATION_MS = 900L;
    private static final long WISH_DURATION_MS = 1500L;
    private static final long LASER_DURATION_MS = 420L;

    /** 激光光柱的红色（ARGB）：原版信标光柱贴图是白底，靠顶点色染红。 */
    private static final int LASER_COLOR = 0xFFFF2A2A;

    /** 彩色烟花可用的染料色（每发随机取 3 种主色 + 1 种渐变色）。 */
    private static final DyeColor[] FIREWORK_DYES = {
            DyeColor.RED, DyeColor.ORANGE, DyeColor.YELLOW, DyeColor.LIME, DyeColor.GREEN,
            DyeColor.CYAN, DyeColor.LIGHT_BLUE, DyeColor.BLUE, DyeColor.PURPLE, DyeColor.MAGENTA,
            DyeColor.PINK, DyeColor.WHITE
    };


    /** 服务端广播的正在决斗实体 id 集合（供旁观者渲染脚下红蓝环）。 */
    private static final Set<Integer> DUELING_IDS = ConcurrentHashMap.newKeySet();

    private record TeleportBeam(double x, double y, double z, long startMs, boolean arrival) {
    }

    private record WishRibbon(int entityId, double fallbackX, double fallbackY, double fallbackZ, long startMs) {
    }

    private record LaserBeam(int entityId, double fallbackX, double fallbackY, double fallbackZ, long startMs) {
    }

    private static final List<TeleportBeam> TELEPORT_BEAMS = new CopyOnWriteArrayList<>();
    private static final List<WishRibbon> WISH_RIBBONS = new CopyOnWriteArrayList<>();
    private static final List<LaserBeam> LASER_BEAMS = new CopyOnWriteArrayList<>();


    private DuelRingRenderer() {
    }

    /** 网络包入口：分发决斗环状态、传送光柱、星愿飘带。 */
    public static void handlePayload(WorldVfxPayload payload) {
        long now = System.currentTimeMillis();
        switch (payload.kind()) {
            case WorldVfxPayload.KIND_DUEL_RING_ON -> {
                if (payload.entityId() >= 0) {
                    DUELING_IDS.add(payload.entityId());
                }
            }
            case WorldVfxPayload.KIND_DUEL_RING_OFF -> {
                if (payload.entityId() < 0) {
                    DUELING_IDS.clear();
                } else {
                    DUELING_IDS.remove(payload.entityId());
                }
            }
            case WorldVfxPayload.KIND_TELEPORT_DEPART ->
                    TELEPORT_BEAMS.add(new TeleportBeam(payload.x(), payload.y(), payload.z(), now, false));
            case WorldVfxPayload.KIND_TELEPORT_ARRIVE ->
                    TELEPORT_BEAMS.add(new TeleportBeam(payload.x(), payload.y(), payload.z(), now, true));
            case WorldVfxPayload.KIND_WISH_SPIRAL ->
                    WISH_RIBBONS.add(new WishRibbon(payload.entityId(), payload.x(), payload.y(), payload.z(), now));
            case WorldVfxPayload.KIND_LASER_BEAM ->
                    LASER_BEAMS.add(new LaserBeam(payload.entityId(), payload.x(), payload.y(), payload.z(), now));
            case WorldVfxPayload.KIND_FIREWORK_BURST ->
                    spawnFireworkBurst(payload.x(), payload.y(), payload.z());
            default -> {
            }
        }
    }

    @SubscribeEvent
    public static void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        DUELING_IDS.clear();
        TELEPORT_BEAMS.clear();
        WISH_RIBBONS.clear();
        LASER_BEAMS.clear();
    }

    /** 客户端每 tick 清理已过期特效（星愿之力仅保留深蓝+紫色螺旋飘带，不再生成白色星光粒子）。 */
    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }
        long now = System.currentTimeMillis();

        TELEPORT_BEAMS.removeIf(b -> now - b.startMs() > TELEPORT_DURATION_MS);
        LASER_BEAMS.removeIf(b -> now - b.startMs() > LASER_DURATION_MS);
        WISH_RIBBONS.removeIf(w -> now - w.startMs() > WISH_DURATION_MS);
    }

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }
        if (DUELING_IDS.isEmpty() && TELEPORT_BEAMS.isEmpty() && WISH_RIBBONS.isEmpty()
                && LASER_BEAMS.isEmpty()) {
            // 仍检查是否有本地带 tag 的决斗实体
            boolean hasAny = false;
            for (Entity e : level.entitiesForRendering()) {
                if (e instanceof LivingEntity && DuelTag.isDueling(e)) {
                    hasAny = true;
                    break;
                }
            }
            if (!hasAny) {
                return;
            }
        }

        PoseStack poseStack = event.getPoseStack();
        Vec3 cam = event.getCamera().getPosition();
        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        MultiBufferSource.BufferSource bufferSource = mc.renderBuffers().bufferSource();
        long nowMs = System.currentTimeMillis();
        float timeSec = (level.getGameTime() + partialTick) * 0.05F;

        poseStack.pushPose();
        poseStack.translate(-cam.x, -cam.y, -cam.z);

        // 单一 RenderType 顺序绘制，防止同时持有两个未结束的 VertexConsumer
        VertexConsumer vc = bufferSource.getBuffer(RenderType.entityTranslucentEmissive(WHITE_TEX));

        // 1. 决斗双方脚下缓慢旋转的红蓝双色光环
        renderDuelRings(poseStack, vc, level, partialTick, timeSec);

        // 2. 传送起跳/落地青色圆环与上升光柱
        renderTeleportBeams(poseStack, vc, nowMs);

        // 3. 星愿之力深蓝+紫色螺旋上升飘带
        renderWishRibbons(poseStack, vc, level, partialTick, nowMs);

        // 4. 激光命中处的红色信标光柱（独立 RenderType，画完立刻 endBatch，避免与上面共用缓冲）
        renderLaserBeams(poseStack, bufferSource, level, partialTick, nowMs);

        poseStack.popPose();
        bufferSource.endBatch(RenderType.entityTranslucentEmissive(WHITE_TEX));
    }

    private static void renderDuelRings(PoseStack poseStack, VertexConsumer vc, ClientLevel level,
                                        float partialTick, float timeSec) {
        Matrix4f mat = poseStack.last().pose();
        final int segments = 48;
        float rot = timeSec * 0.85F; // 缓慢旋转

        for (Entity entity : level.entitiesForRendering()) {
            if (!(entity instanceof LivingEntity living) || !living.isAlive()) {
                continue;
            }
            if (!DUELING_IDS.contains(living.getId()) && !DuelTag.isDueling(living)) {
                continue;
            }
            double ex = Mth.lerp(partialTick, living.xo, living.getX());
            double ey = Mth.lerp(partialTick, living.yo, living.getY()) + 0.08;
            double ez = Mth.lerp(partialTick, living.zo, living.getZ());

            float baseRadius = Math.max(0.68F, living.getBbWidth() * 0.88F);
            float pulse = 1.0F + 0.035F * Mth.sin(timeSec * 3.0F);
            float outerR = baseRadius * pulse;
            float innerR = outerR - 0.14F;
            float glowOuterR = outerR + 0.09F;
            float glowInnerR = Math.max(0.15F, innerR - 0.07F);

            // 主红蓝双色环（半圆红 + 半圆蓝，平滑渐变衔接）
            drawDuelFlatRing(vc, mat, (float) ex, (float) ey, (float) ez,
                    innerR, outerR, rot, segments, 0.78F);
            // 外层柔和光晕环
            drawDuelFlatRing(vc, mat, (float) ex, (float) (ey - 0.005), (float) ez,
                    glowInnerR, glowOuterR, rot, segments, 0.24F);
        }
    }

    private static void drawDuelFlatRing(VertexConsumer vc, Matrix4f mat,
                                         float cx, float cy, float cz,
                                         float rIn, float rOut, float rotOffset,
                                         int segments, float alpha) {
        int a = Mth.clamp((int) (alpha * 255.0F), 0, 255);
        for (int i = 0; i < segments; i++) {
            float t0 = (float) i / segments;
            float t1 = (float) (i + 1) / segments;
            float ang0 = rotOffset + t0 * Mth.TWO_PI;
            float ang1 = rotOffset + t1 * Mth.TWO_PI;

            // 红 (#FF3B4E) 与 蓝 (#3B9EFF) 沿圆周平滑双色交替
            float mix0 = 0.5F + 0.5F * Mth.sin(t0 * Mth.TWO_PI);
            float mix1 = 0.5F + 0.5F * Mth.sin(t1 * Mth.TWO_PI);

            int r0 = (int) Mth.lerp(mix0, 59, 255);
            int g0 = (int) Mth.lerp(mix0, 158, 62);
            int b0 = (int) Mth.lerp(mix0, 255, 86);

            int r1 = (int) Mth.lerp(mix1, 59, 255);
            int g1 = (int) Mth.lerp(mix1, 158, 62);
            int b1 = (int) Mth.lerp(mix1, 255, 86);

            float c0 = Mth.cos(ang0);
            float s0 = Mth.sin(ang0);
            float c1 = Mth.cos(ang1);
            float s1 = Mth.sin(ang1);

            float xIn0 = cx + c0 * rIn;
            float zIn0 = cz + s0 * rIn;
            float xOut0 = cx + c0 * rOut;
            float zOut0 = cz + s0 * rOut;

            float xIn1 = cx + c1 * rIn;
            float zIn1 = cz + s1 * rIn;
            float xOut1 = cx + c1 * rOut;
            float zOut1 = cz + s1 * rOut;

            // 正反两面确保任何视角可见
            putQuad(vc, mat,
                    xIn0, cy, zIn0, r0, g0, b0, a,
                    xOut0, cy, zOut0, r0, g0, b0, a,
                    xOut1, cy, zOut1, r1, g1, b1, a,
                    xIn1, cy, zIn1, r1, g1, b1, a);
            putQuad(vc, mat,
                    xIn1, cy, zIn1, r1, g1, b1, a,
                    xOut1, cy, zOut1, r1, g1, b1, a,
                    xOut0, cy, zOut0, r0, g0, b0, a,
                    xIn0, cy, zIn0, r0, g0, b0, a);
        }
    }

    private static void renderTeleportBeams(PoseStack poseStack, VertexConsumer vc, long nowMs) {
        if (TELEPORT_BEAMS.isEmpty()) {
            return;
        }
        Matrix4f mat = poseStack.last().pose();
        final int segments = 32;

        for (TeleportBeam beam : TELEPORT_BEAMS) {
            long elapsed = nowMs - beam.startMs();
            if (elapsed < 0 || elapsed > TELEPORT_DURATION_MS) {
                continue;
            }
            float p = elapsed / (float) TELEPORT_DURATION_MS; // 0 -> 1
            float fadeIn = Mth.clamp(p / 0.14F, 0.0F, 1.0F);
            float fadeOut = Mth.clamp((1.0F - p) / 0.42F, 0.0F, 1.0F);
            float alphaFactor = fadeIn * fadeOut;

            float cx = (float) beam.x();
            float cy = (float) beam.y() + 0.06F;
            float cz = (float) beam.z();

            // 脚下青色圆环（略微扩散）
            float ringR = 0.72F + p * 0.22F;
            float ringIn = ringR - 0.14F;
            int ringA = Mth.clamp((int) (alphaFactor * 220.0F), 0, 255);
            for (int i = 0; i < segments; i++) {
                float a0 = (float) i / segments * Mth.TWO_PI;
                float a1 = (float) (i + 1) / segments * Mth.TWO_PI;
                float c0 = Mth.cos(a0), s0 = Mth.sin(a0);
                float c1 = Mth.cos(a1), s1 = Mth.sin(a1);
                putQuad(vc, mat,
                        cx + c0 * ringIn, cy, cz + s0 * ringIn, 80, 245, 255, ringA,
                        cx + c0 * ringR, cy, cz + s0 * ringR, 40, 225, 245, ringA,
                        cx + c1 * ringR, cy, cz + s1 * ringR, 40, 225, 245, ringA,
                        cx + c1 * ringIn, cy, cz + s1 * ringIn, 80, 245, 255, ringA);
                putQuad(vc, mat,
                        cx + c1 * ringIn, cy, cz + s1 * ringIn, 80, 245, 255, ringA,
                        cx + c1 * ringR, cy, cz + s1 * ringR, 40, 225, 245, ringA,
                        cx + c0 * ringR, cy, cz + s0 * ringR, 40, 225, 245, ringA,
                        cx + c0 * ringIn, cy, cz + s0 * ringIn, 80, 245, 255, ringA);
            }

            // 向上升起的半透明青色光柱（圆柱，底部较亮、顶部透明渐隐）
            float easeRise = 1.0F - (1.0F - p) * (1.0F - p);
            float beamH = 0.4F + easeRise * 3.1F;
            float cylR = 0.62F * (1.0F - p * 0.15F);
            int botA = Mth.clamp((int) (alphaFactor * 145.0F), 0, 255);
            int topA = 0;
            for (int i = 0; i < segments; i++) {
                float a0 = (float) i / segments * Mth.TWO_PI;
                float a1 = (float) (i + 1) / segments * Mth.TWO_PI;
                float x0 = cx + Mth.cos(a0) * cylR;
                float z0 = cz + Mth.sin(a0) * cylR;
                float x1 = cx + Mth.cos(a1) * cylR;
                float z1 = cz + Mth.sin(a1) * cylR;

                // 外侧与内侧双面渲染
                putQuad(vc, mat,
                        x0, cy, z0, 56, 236, 255, botA,
                        x1, cy, z1, 56, 236, 255, botA,
                        x1, cy + beamH, z1, 140, 252, 255, topA,
                        x0, cy + beamH, z0, 140, 252, 255, topA);
                putQuad(vc, mat,
                        x1, cy, z1, 56, 236, 255, botA,
                        x0, cy, z0, 56, 236, 255, botA,
                        x0, cy + beamH, z0, 140, 252, 255, topA,
                        x1, cy + beamH, z1, 140, 252, 255, topA);
            }
        }
    }

    private static void renderWishRibbons(PoseStack poseStack, VertexConsumer vc, ClientLevel level,
                                          float partialTick, long nowMs) {
        if (WISH_RIBBONS.isEmpty()) {
            return;
        }
        Matrix4f mat = poseStack.last().pose();
        final int steps = 40;

        for (WishRibbon w : WISH_RIBBONS) {
            long elapsed = nowMs - w.startMs();
            if (elapsed < 0 || elapsed > WISH_DURATION_MS) {
                continue;
            }
            float p = elapsed / (float) WISH_DURATION_MS; // 0 -> 1
            float globalFade = Mth.clamp(p / 0.12F, 0.0F, 1.0F)
                    * Mth.clamp((1.0F - p) / 0.25F, 0.0F, 1.0F);

            double ex = w.fallbackX();
            double ey = w.fallbackY();
            double ez = w.fallbackZ();
            Entity ent = level.getEntity(w.entityId());
            if (ent != null && ent.isAlive()) {
                ex = Mth.lerp(partialTick, ent.xo, ent.getX());
                ey = Mth.lerp(partialTick, ent.yo, ent.getY());
                ez = Mth.lerp(partialTick, ent.zo, ent.getZ());
            }

            // 两条交织的螺旋上升飘带（深蓝 #1E3A8A 与 亮紫 #A855F7 混合渐变）
            for (int strand = 0; strand < 2; strand++) {
                float phaseOffset = strand * Mth.PI;
                float head = Math.min(1.0F, p * 1.18F);
                float tail = Math.max(0.0F, head - 0.58F);
                if (head <= tail + 0.01F) {
                    continue;
                }
                for (int i = 0; i < steps; i++) {
                    float f0 = Mth.lerp((float) i / steps, tail, head);
                    float f1 = Mth.lerp((float) (i + 1) / steps, tail, head);

                    float seg0 = (float) i / steps;       // 0=尾 1=头
                    float seg1 = (float) (i + 1) / steps;
                    float env0 = Mth.sin(seg0 * Mth.PI);  // 两端收尖且渐隐
                    float env1 = Mth.sin(seg1 * Mth.PI);

                    float ang0 = f0 * Mth.TWO_PI * 2.6F + phaseOffset + p * 3.5F;
                    float ang1 = f1 * Mth.TWO_PI * 2.6F + phaseOffset + p * 3.5F;
                    float rad0 = 0.72F + 0.22F * Mth.sin(f0 * Mth.PI);
                    float rad1 = 0.72F + 0.22F * Mth.sin(f1 * Mth.PI);

                    float x0 = (float) ex + Mth.cos(ang0) * rad0;
                    float z0 = (float) ez + Mth.sin(ang0) * rad0;
                    float y0 = (float) ey + 0.12F + f0 * 2.35F;

                    float x1 = (float) ex + Mth.cos(ang1) * rad1;
                    float z1 = (float) ez + Mth.sin(ang1) * rad1;
                    float y1 = (float) ey + 0.12F + f1 * 2.35F;

                    float halfH0 = 0.13F * (0.35F + 0.65F * env0);
                    float halfH1 = 0.13F * (0.35F + 0.65F * env1);

                    // 深蓝 (#2446B8) <-> 紫色 (#A855F7) 平滑混合
                    float cm0 = 0.5F + 0.5F * Mth.sin(f0 * Mth.TWO_PI * 1.5F + phaseOffset);
                    float cm1 = 0.5F + 0.5F * Mth.sin(f1 * Mth.TWO_PI * 1.5F + phaseOffset);
                    int r0 = (int) Mth.lerp(cm0, 36, 168);
                    int g0 = (int) Mth.lerp(cm0, 70, 85);
                    int b0 = (int) Mth.lerp(cm0, 184, 247);
                    int r1 = (int) Mth.lerp(cm1, 36, 168);
                    int g1 = (int) Mth.lerp(cm1, 70, 85);
                    int b1 = (int) Mth.lerp(cm1, 184, 247);

                    int a0 = Mth.clamp((int) (globalFade * env0 * 195.0F), 0, 255);
                    int a1 = Mth.clamp((int) (globalFade * env1 * 195.0F), 0, 255);

                    putQuad(vc, mat,
                            x0, y0 - halfH0, z0, r0, g0, b0, a0,
                            x1, y1 - halfH1, z1, r1, g1, b1, a1,
                            x1, y1 + halfH1, z1, r1, g1, b1, a1,
                            x0, y0 + halfH0, z0, r0, g0, b0, a0);
                    putQuad(vc, mat,
                            x1, y1 - halfH1, z1, r1, g1, b1, a1,
                            x0, y0 - halfH0, z0, r0, g0, b0, a0,
                            x0, y0 + halfH0, z0, r0, g0, b0, a0,
                            x1, y1 + halfH1, z1, r1, g1, b1, a1);
                }
            }
        }
    }

    /**
     * 激光伤害牌命中特效：<b>红色信标光柱 + 粗细缩放抖动</b>。
     *
     * <p>画法直接照搬原版 {@code BeaconRenderer#renderBeaconBeam}：同一个
     * {@link RenderType#beaconBeam(ResourceLocation, boolean)}、同一张原版贴图
     * {@link BeaconRenderer#BEAM_LOCATION}、同样的十字交叉四片面片 + 沿高度滚动的 UV。
     * 差别只有三点：颜色染成红色、光柱半径按「高频正弦 + 随机」快速缩放抖动（激光冲击感）、
     * 高度固定为一小段（不是顶到天）。</p>
     *
     * <p>⚠ 用的是 {@code DefaultVertexFormat.BLOCK}（beaconBeam 的格式），所以顶点只写
     * 位置 / 颜色 / UV / 光照 / 法线，不能多写也少写。</p>
     */
    private static void renderLaserBeams(PoseStack poseStack, MultiBufferSource.BufferSource bufferSource,
                                         ClientLevel level, float partialTick, long nowMs) {
        if (LASER_BEAMS.isEmpty()) {
            return;
        }
        // 内芯（不透明、加色）与外晕（半透明）各一份，画完各自 endBatch，不与白色发光缓冲交错
        RenderType inner = RenderType.beaconBeam(BeaconRenderer.BEAM_LOCATION, false);
        RenderType glow = RenderType.beaconBeam(BeaconRenderer.BEAM_LOCATION, true);

        for (LaserBeam b : LASER_BEAMS) {
            long elapsed = nowMs - b.startMs();
            if (elapsed < 0 || elapsed > LASER_DURATION_MS) {
                continue;
            }
            float p = elapsed / (float) LASER_DURATION_MS; // 0 -> 1
            float fade = Mth.clamp(p / 0.08F, 0.0F, 1.0F) * Mth.clamp((1.0F - p) / 0.35F, 0.0F, 1.0F);

            double ex = b.fallbackX();
            double ey = b.fallbackY();
            double ez = b.fallbackZ();
            Entity ent = level.getEntity(b.entityId());
            if (ent != null && ent.isAlive()) {
                ex = Mth.lerp(partialTick, ent.xo, ent.getX());
                ey = Mth.lerp(partialTick, ent.yo, ent.getY());
                ez = Mth.lerp(partialTick, ent.zo, ent.getZ());
            }

            // ① 缩放抖动：半径随时间高频正弦（两个不同频率叠加）+ 每帧随机扰动，
            //    再叠一个「命中瞬间粗、随后收细」的包络，模仿激光打在目标上的冲击。
            float tSec = elapsed / 1000.0F;
            float shake = 1.0F + 0.34F * Mth.sin(tSec * 96.0F) + 0.22F * Mth.sin(tSec * 151.0F + 1.3F);
            float jitter = 1.0F + (level.random.nextFloat() - 0.5F) * 0.42F;
            float envelope = 1.0F + 0.85F * (1.0F - p) * (1.0F - p);
            float radius = 0.42F * shake * jitter * envelope;

            // ② 高度同样轻微抖动，让光柱像被能量撑开一样
            float height = 14.0F + 2.5F * Mth.sin(tSec * 61.0F);

            int coreArgb = FastColor.ARGB32.color(Mth.clamp((int) (fade * 255.0F), 0, 255), LASER_COLOR);
            int glowArgb = FastColor.ARGB32.color(Mth.clamp((int) (fade * 96.0F), 0, 255), LASER_COLOR);

            // ③ 原版 beaconBeam 的 UV：随时间向上滚动（信标光柱的流动感）
            float scroll = Mth.frac((float) (level.getGameTime() + partialTick) * 0.05F);
            drawBeaconColumn(poseStack, bufferSource.getBuffer(inner), coreArgb,
                    (float) ex, (float) ey, (float) ez, radius, height, scroll);
            bufferSource.endBatch(inner);

            drawBeaconColumn(poseStack, bufferSource.getBuffer(glow), glowArgb,
                    (float) ex, (float) ey, (float) ez, radius * 1.65F, height, scroll);
            bufferSource.endBatch(glow);
        }
    }

    /**
     * 画一段原版信标光柱（{@code BeaconRenderer#renderPart} 的等价实现：十字交叉四面片）。
     *
     * @param argb  顶点色（ARGB）
     * @param r     光柱半径
     * @param h     光柱高度
     * @param vOff  贴图 V 方向滚动量
     */
    private static void drawBeaconColumn(PoseStack poseStack, VertexConsumer vc, int argb,
                                         float cx, float cy, float cz, float r, float h, float vOff) {
        PoseStack.Pose pose = poseStack.last();
        float v0 = vOff;
        float v1 = vOff + h;
        // 面片 1：X 轴方向的立面；面片 2：Z 轴方向的立面（原版就是这两片十字交叉）
        addBeamQuad(pose, vc, argb,
                cx - r, cy, cz - r,
                cx - r, cy + h, cz - r,
                cx + r, cy + h, cz + r,
                cx + r, cy, cz + r,
                v0, v1);
        addBeamQuad(pose, vc, argb,
                cx - r, cy, cz + r,
                cx - r, cy + h, cz + r,
                cx + r, cy + h, cz - r,
                cx + r, cy, cz - r,
                v0, v1);
        // 面片 3 / 4：另外两个对角方向，让光柱从任何角度看都是圆柱而不是一张纸
        addBeamQuad(pose, vc, argb,
                cx - r, cy, cz,
                cx - r, cy + h, cz,
                cx + r, cy + h, cz,
                cx + r, cy, cz,
                v0, v1);
        addBeamQuad(pose, vc, argb,
                cx, cy, cz - r,
                cx, cy + h, cz - r,
                cx, cy + h, cz + r,
                cx, cy, cz + r,
                v0, v1);
    }

    /** 单个信标光柱面片：顶点格式是 {@code DefaultVertexFormat.BLOCK}，只写位置/色/UV/光照/法线。 */
    private static void addBeamQuad(PoseStack.Pose pose, VertexConsumer vc, int argb,
                                    float x0, float y0, float z0,
                                    float x1, float y1, float z1,
                                    float x2, float y2, float z2,
                                    float x3, float y3, float z3,
                                    float v0, float v1) {
        vc.addVertex(pose, x0, y0, z0).setColor(argb).setUv(0.0F, v1)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT)
                .setNormal(pose, 0.0F, 1.0F, 0.0F);
        vc.addVertex(pose, x1, y1, z1).setColor(argb).setUv(0.0F, v0)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT)
                .setNormal(pose, 0.0F, 1.0F, 0.0F);
        vc.addVertex(pose, x2, y2, z2).setColor(argb).setUv(1.0F, v0)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT)
                .setNormal(pose, 0.0F, 1.0F, 0.0F);
        vc.addVertex(pose, x3, y3, z3).setColor(argb).setUv(1.0F, v1)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT)
                .setNormal(pose, 0.0F, 1.0F, 0.0F);
    }

    /**
     * 二踢脚（定向爆破）命中的<b>彩色烟花爆炸</b>（原版烟花粒子）。
     *
     * <p>粒子用的是原版 {@code ParticleTypes.FIREWORK}（烟花火星）+ {@code ParticleTypes.FLASH}
     * （爆炸闪光），颜色取自 {@link #FIREWORK_DYES} 的染料烟花色，按「大球 / 星形 / 爆裂」几种
     * 原版烟花的速度分布撒出去，视觉上就是一发彩色烟花。</p>
     *
     * <p>⚠ 这里<b>故意不用</b> {@code ClientLevel#createFireworks}：那条路径里的
     * {@code FireworkParticles.Starter} 会在生成瞬间自己播一条本地烟花爆声（音量 20），
     * 与服务端统一发的 {@code SoundEvents.FIREWORK_ROCKET_LARGE_BLAST} 叠成两条。
     * 音效只由服务端那条负责（见 {@code EffectCards#playFireworkBurst}），这里纯视觉。</p>
     */
    private static void spawnFireworkBurst(double x, double y, double z) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }
        int n = FIREWORK_DYES.length;
        // 每发取 3 种主色 + 1 种渐变色（渐变色这里用不上，保留给第二发的混色）
        int[] palette = new int[3];
        for (int i = 0; i < palette.length; i++) {
            palette[i] = FIREWORK_DYES[level.random.nextInt(n)].getFireworkColor();
        }

        // ① 大球：一圈球壳均匀炸开（原版 LARGE_BALL 的速度分布）
        spawnFireworkShell(mc, level, x, y, z, palette, 140, 0.5, 0.05);
        // ② 星形 / 爆裂：再叠一发方向更散、速度更快的
        spawnFireworkShell(mc, level, x, y, z, palette, 80, 0.34, 0.16);

        // ③ 爆炸瞬间的白色闪光（与主色同色系的柔光）
        Particle flash = mc.particleEngine.createParticle(ParticleTypes.FLASH, x, y, z, 0.0, 0.0, 0.0);
        if (flash != null) {
            int c = palette[0];
            flash.setColor(FastColor.ARGB32.red(c) / 255.0F,
                    FastColor.ARGB32.green(c) / 255.0F,
                    FastColor.ARGB32.blue(c) / 255.0F);
        }
    }

    /** 撒一发烟花火星：球壳均匀方向 + 高斯扰动，速度越大的越像原版「爆裂」形状。 */
    private static void spawnFireworkShell(Minecraft mc, ClientLevel level,
                                           double x, double y, double z,
                                           int[] palette, int count, double speed, double spread) {
        for (int i = 0; i < count; i++) {
            // 球面均匀方向（拒绝采样，避免两极扎堆）
            double dx;
            double dy;
            double dz;
            double len;
            do {
                dx = level.random.nextDouble() * 2.0 - 1.0;
                dy = level.random.nextDouble() * 2.0 - 1.0;
                dz = level.random.nextDouble() * 2.0 - 1.0;
                len = dx * dx + dy * dy + dz * dz;
            } while (len <= 1.0E-4 || len > 1.0);
            double inv = speed / Math.sqrt(len);
            Particle p = mc.particleEngine.createParticle(ParticleTypes.FIREWORK, x, y, z,
                    dx * inv + level.random.nextGaussian() * spread,
                    dy * inv + level.random.nextGaussian() * spread,
                    dz * inv + level.random.nextGaussian() * spread);
            if (p == null) {
                continue;
            }
            int c = palette[level.random.nextInt(palette.length)];
            p.setColor(FastColor.ARGB32.red(c) / 255.0F,
                    FastColor.ARGB32.green(c) / 255.0F,
                    FastColor.ARGB32.blue(c) / 255.0F);
        }
    }


    private static void putQuad(VertexConsumer vc, Matrix4f mat,
                                float x0, float y0, float z0, int r0, int g0, int b0, int a0,
                                float x1, float y1, float z1, int r1, int g1, int b1, int a1,
                                float x2, float y2, float z2, int r2, int g2, int b2, int a2,
                                float x3, float y3, float z3, int r3, int g3, int b3, int a3) {
        vc.addVertex(mat, x0, y0, z0).setColor(r0, g0, b0, a0).setUv(0.0F, 0.0F)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(0.0F, 1.0F, 0.0F);
        vc.addVertex(mat, x1, y1, z1).setColor(r1, g1, b1, a1).setUv(1.0F, 0.0F)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(0.0F, 1.0F, 0.0F);
        vc.addVertex(mat, x2, y2, z2).setColor(r2, g2, b2, a2).setUv(1.0F, 1.0F)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(0.0F, 1.0F, 0.0F);
        vc.addVertex(mat, x3, y3, z3).setColor(r3, g3, b3, a3).setUv(0.0F, 1.0F)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(0.0F, 1.0F, 0.0F);
    }
}
