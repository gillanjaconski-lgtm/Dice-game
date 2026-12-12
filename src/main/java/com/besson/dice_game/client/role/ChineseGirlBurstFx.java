package com.besson.dice_game.client.role;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Matrix4f;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.net.ChineseGirlBurstPayload;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/** 中华娘延迟爆发的纯客户端时间线表现。 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class ChineseGirlBurstFx {

    private static final ResourceLocation WHITE_TEX =
            ResourceLocation.withDefaultNamespace("textures/misc/white.png");
    private static final Map<UUID, ChineseGirlBurstPayload> ACTIVE = new ConcurrentHashMap<>();

    private ChineseGirlBurstFx() {
    }

    public static void handlePayload(ChineseGirlBurstPayload payload) {
        if (payload == null) {
            return;
        }
        if (payload.action() == ChineseGirlBurstPayload.ACTION_CANCEL) {
            ACTIVE.remove(payload.token());
        } else {
            ACTIVE.putIfAbsent(payload.token(), payload);
        }
    }

    @SubscribeEvent
    public static void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        ACTIVE.clear();
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            ACTIVE.clear();
            return;
        }
        long now = level.getGameTime();
        for (ChineseGirlBurstPayload payload : ACTIVE.values()) {
            if (!level.dimension().location().equals(payload.dimension())) {
                ACTIVE.remove(payload.token(), payload);
                continue;
            }
            long elapsed = now - payload.startGameTick();
            if (elapsed < -20L || elapsed >= 10L) {
                ACTIVE.remove(payload.token(), payload);
                continue;
            }
        }
    }

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES || ACTIVE.isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        long now = level.getGameTime();
        Vec3 camera = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        VertexConsumer vertices = buffers.getBuffer(RenderType.entityTranslucentEmissive(WHITE_TEX));
        Matrix4f matrix;

        pose.pushPose();
        pose.translate(-camera.x, -camera.y, -camera.z);
        matrix = pose.last().pose();
        for (ChineseGirlBurstPayload payload : ACTIVE.values()) {
            if (!level.dimension().location().equals(payload.dimension())) {
                continue;
            }
            float elapsed = (float) (now - payload.startGameTick()) + partial;
            if (elapsed < 0.0F || elapsed >= 10.0F) {
                continue;
            }
            if (elapsed < 4.0F) {
                drawGatherParticles(vertices, pose, event.getCamera().rotation(), payload, elapsed);
                continue;
            }
            float progress = Mth.clamp((elapsed - 4.0F) / 6.0F, 0.0F, 1.0F);
            float eased = 1.0F - (1.0F - progress) * (1.0F - progress);
            drawRing(vertices, matrix, (float) payload.x(), (float) payload.y() + 0.08F,
                    (float) payload.z(), eased * 6.0F, 0.11F, 0.85F * (1.0F - progress));
        }
        pose.popPose();
        buffers.endBatch(RenderType.entityTranslucentEmissive(WHITE_TEX));
    }

    private static void drawGatherParticles(VertexConsumer vertices, PoseStack pose,
                                            org.joml.Quaternionf cameraRotation,
                                            ChineseGirlBurstPayload payload, float elapsed) {
        double progress = elapsed / 4.0D;
        double remaining = 1.0D - progress * progress;
        double radius = 1.35D * remaining;
        float halfSize = 0.075F;
        for (int i = 0; i < 6; i++) {
            double angle = i * Math.PI / 3.0D + elapsed * 0.28D;
            pose.pushPose();
            pose.translate(payload.x() + Math.cos(angle) * radius,
                    payload.y() + 0.45D + (i % 2 == 0 ? -0.16D : 0.16D) * remaining,
                    payload.z() + Math.sin(angle) * radius);
            pose.mulPose(cameraRotation);
            putQuad(vertices, pose.last().pose(),
                    0.0F, -halfSize, 0.0F, halfSize, 0.0F, 0.0F,
                    0.0F, halfSize, 0.0F, -halfSize, 0.0F, 0.0F, 225);
            pose.popPose();
        }
    }

    private static void drawRing(VertexConsumer vertices, Matrix4f matrix,
                                 float cx, float cy, float cz,
                                 float radius, float width, float alpha) {
        int segments = 40;
        int colorAlpha = Mth.clamp((int) (alpha * 255.0F), 0, 255);
        float inner = Math.max(0.0F, radius - width);
        for (int i = 0; i < segments; i++) {
            float t0 = i / (float) segments;
            float t1 = (i + 1) / (float) segments;
            float a0 = t0 * Mth.TWO_PI;
            float a1 = t1 * Mth.TWO_PI;
            putQuad(vertices, matrix,
                    cx + Mth.cos(a0) * inner, cy, cz + Mth.sin(a0) * inner,
                    cx + Mth.cos(a0) * radius, cy, cz + Mth.sin(a0) * radius,
                    cx + Mth.cos(a1) * radius, cy, cz + Mth.sin(a1) * radius,
                    cx + Mth.cos(a1) * inner, cy, cz + Mth.sin(a1) * inner,
                    colorAlpha);
        }
    }

    private static void putQuad(VertexConsumer vertices, Matrix4f matrix,
                                float x0, float y0, float z0,
                                float x1, float y1, float z1,
                                float x2, float y2, float z2,
                                float x3, float y3, float z3,
                                int alpha) {
        putVertex(vertices, matrix, x0, y0, z0, 255, 42, 58, alpha, 0.0F, 0.0F);
        putVertex(vertices, matrix, x1, y1, z1, 255, 42, 58, alpha, 1.0F, 0.0F);
        putVertex(vertices, matrix, x2, y2, z2, 255, 42, 58, alpha, 1.0F, 1.0F);
        putVertex(vertices, matrix, x3, y3, z3, 255, 42, 58, alpha, 0.0F, 1.0F);
    }

    private static void putVertex(VertexConsumer vertices, Matrix4f matrix,
                                  float x, float y, float z,
                                  int r, int g, int b, int a, float u, float v) {
        vertices.addVertex(matrix, x, y, z).setColor(r, g, b, a).setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT)
                .setNormal(0.0F, 1.0F, 0.0F);
    }
}
