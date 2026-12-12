package com.besson.dice_game.client.arena;

import java.util.HashMap;
import java.util.Map;

import javax.annotation.Nullable;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * 星斗场高空/世界光影舞台 3D 实景方块地台渲染器（零 GeckoLib / 零 Iris 依赖）。
 *
 * <p>采集玩家脚下真实方块贴图与生物群系染色，内圈 18×18 格使用 {@code entitySolid} 承托双人并接住
 * Iris 光影实时阴影，外圈 9..14 格使用 {@code entityTranslucent} 按径向距离平滑渐隐；
 * 当存在命中点光源（如爆回 7 击或 CA 9 击）时，对中心 8×8 格自动做 0.5 格细分，
 * 按真实距离平方反比照亮脚下地台形成顺滑反光斑。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class ArenaWorldFloorRenderer {

    private static final ResourceLocation FALLBACK_FLOOR_TEX =
            ResourceLocation.withDefaultNamespace("textures/block/stone_bricks.png");

    private static final Map<Block, ResourceLocation> FLOOR_TEX_CACHE = new HashMap<>();

    private ArenaWorldFloorRenderer() {
    }

    /** 响应 F3+T / 资源包切换重载：清空 3D 地台方块贴图路径缓存。 */
    public static void clearCache() {
        FLOOR_TEX_CACHE.clear();
    }

    public static void renderFloor(PoseStack stagePose, MultiBufferSource buf,
                                   LivingEntity anchor,
                                   @Nullable ArenaCaHitVfx.ActivePointLight hitLight,
                                   int packedLight, boolean drawSolid, boolean drawFade) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || anchor == null) {
            return;
        }
        Level level = mc.level;
        BlockPos pos = anchor.blockPosition();
        BlockState surface = sampleSurfaceBlock(level, pos);
        ResourceLocation tex = resolveFloorTexture(surface.getBlock());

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

        float baseR = tr * 0.96f;
        float baseG = tg * 0.96f;
        float baseB = tb * 0.96f;
        float y = -0.004f;
        PoseStack.Pose last = stagePose.last();
        boolean fineLight = hitLight != null && hitLight.intensity() > 0.02f;

        if (drawSolid) {
            VertexConsumer solidVc = buf.getBuffer(RenderType.entitySolid(tex));
            for (int gx = -9; gx < 9; gx++) {
                for (int gz = -9; gz < 9; gz++) {
                    if (fineLight && gx >= -5 && gx < 5 && gz >= -4 && gz < 4) {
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

    private static ResourceLocation resolveFloorTexture(Block block) {
        ResourceLocation cached = FLOOR_TEX_CACHE.get(block);
        if (cached != null) {
            return cached;
        }
        Minecraft mc = Minecraft.getInstance();
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        ResourceLocation found = null;
        if (id != null && mc != null) {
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
        FLOOR_TEX_CACHE.put(block, found);
        return found;
    }
}
