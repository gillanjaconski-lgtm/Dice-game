package com.besson.dice_game.client.arena;

import java.util.Arrays;
import java.util.List;
import javax.annotation.Nullable;

import com.besson.dice_game.DiceGameMod;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * 星斗场「CA 月牙醉崩」街霸6风格 3D 命中点动态点光源与立体打击特效系统（零 GeckoLib / 零 Iris 依赖）。
 *
 * <p>全部 9 个打击/格挡节点的 3D 坐标取自 200Hz 物理接触审计实测值，色板、亮度跃升幅度与衰减时长
 * 对齐街霸6本体 Jamie CA 实录帧光学分析（S03/S04 炽金赤橙强光爆发、S10 格挡冷白光环、
 * S10 四连击白金高光、S13/S15 亮峰纯白爆闪）。同时服务于：</p>
 * <ul>
 *   <li>Iris 世界光影模式：3D 自发光核与加法光束直接激发光影原生 Bloom 泛光，并同步抬高受击瞬间块光照明度；</li>
 *   <li>常规 GUI 3D 舞台模式：逐顶点地台点光源 + 动态方向主光 + 3D 多层仿 Bloom 打击特效。</li>
 * </ul>
 */
@OnlyIn(Dist.CLIENT)
public final class ArenaCaHitVfx {

    private static final ResourceLocation T_STAR = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "textures/gui/arena2/star.png");

    private static final int RING_SEGMENTS = 24;

    /** 单个 3D 命中点光源与打击特效规格（世界坐标为 BB 像素 / 16）。 */
    public record HitSpec(
            int index,
            float startSec,
            float duration,
            float wx, float wy, float wz,
            float radiusBlocks,
            float peakIntensity,
            float r, float g, float b,
            float sparkScale,
            boolean heavy,
            boolean parry) {
    }

    /** 当前帧生效的合并瞬时点光源（世界舞台空间，单位：格）。 */
    public record ActivePointLight(
            float wx, float wy, float wz,
            float radius,
            float intensity,
            float r, float g, float b) {
    }

    /** CA 全片 9 个精确 3D 命中/格挡节点（BB 像素坐标已换算为世界格，16px = 1 格）。 */
    private static final HitSpec[] CA_HITS = {
            // Hit 1 · S03 右拳击腹 (1.62s, FN049 luma +35.2, 炽金赤橙)
            spec(0, 1.62f, 0.24f, -11.9f, 15.3f, -0.3f, 4.0f, 1.40f, 1.00f, 0.68f, 0.26f, 1.05f, false, false),
            // Hit 2 · S04 左腿扫踝 (1.84s, FN059 luma +64.9, 贴地超强金橙爆发)
            spec(1, 1.84f, 0.28f, -8.4f, 2.9f, 1.6f, 4.6f, 1.75f, 1.00f, 0.74f, 0.30f, 1.25f, true, false),
            // Parry · S10 格挡推掌 (5.00s, FN149 银白冷光架招环)
            spec(2, 5.00f, 0.22f, 1.2f, 20.0f, -1.5f, 3.0f, 0.90f, 0.88f, 0.96f, 1.00f, 0.92f, false, true),
            // Hit 3 · S10 第 1 击上撩下巴 (5.40s, FN161 luma +33.9)
            spec(3, 5.40f, 0.22f, -2.9f, 23.7f, -3.3f, 3.8f, 1.35f, 1.00f, 0.93f, 0.82f, 1.00f, false, false),
            // Hit 4 · S10 第 2 击转身右肘 (5.64s, FN167)
            spec(4, 5.64f, 0.22f, -8.4f, 26.5f, -1.7f, 3.6f, 1.20f, 1.00f, 0.84f, 0.66f, 0.96f, false, false),
            // Hit 5 · S10 第 3 击平直击面 (5.82s, FN171 luma +22.8)
            spec(5, 5.82f, 0.22f, -13.4f, 25.7f, -2.3f, 3.8f, 1.32f, 1.00f, 0.90f, 0.76f, 1.02f, false, false),
            // Hit 6 · S10 第 4 击寸劲击腹 (6.08s, FN181 luma +36.9)
            spec(6, 6.08f, 0.28f, -15.1f, 15.0f, -2.3f, 4.4f, 1.60f, 1.00f, 0.92f, 0.80f, 1.22f, true, false),
            // Hit 7 · S13 亮峰 1 寸劲震喉 (8.26s, FN243 luma 176.7)
            spec(7, 8.26f, 0.34f, -3.0f, 23.2f, -5.5f, 5.4f, 1.90f, 1.00f, 0.97f, 0.90f, 1.48f, true, false),
            // Hit 8 · S15 亮峰 2 扯喉终爆 (9.18s, FN271 luma 161.7, 纯白零红闪)
            spec(8, 9.18f, 0.42f, -2.8f, 22.8f, -4.6f, 6.4f, 2.20f, 1.00f, 1.00f, 1.00f, 1.75f, true, false),
    };

    private ArenaCaHitVfx() {
    }

    private static HitSpec spec(int idx, float startSec, float dur,
                                float xBb, float yBb, float zBb,
                                float radius, float peak,
                                float r, float g, float b,
                                float sparkScale, boolean heavy, boolean parry) {
        return new HitSpec(idx, startSec, dur,
                xBb / 16.0f, yBb / 16.0f, zBb / 16.0f,
                radius, peak, r, g, b, sparkScale, heavy, parry);
    }

    /** 打击瞬时包络：前 12% 帧级骤起，随后平方衰减利落收尾（贴合街霸6 2~3 帧爆亮特性）。 */
    private static float envelope(float k) {
        if (k <= 0f || k >= 1f) {
            return 0f;
        }
        if (k < 0.12f) {
            float u = k / 0.12f;
            return 0.45f + 0.55f * u;
        }
        float inv = 1f - (k - 0.12f) / 0.88f;
        return inv * inv;
    }

    /**
     * 采样当前时刻生效的合并 3D 点光源；无活跃打击光时返回 {@code null}。
     */
    @Nullable
    public static ActivePointLight sampleActiveLight(float elapsedSec) {
        return sampleActiveLightForSpecs(elapsedSec, Arrays.asList(CA_HITS), 0f, 1.0f);
    }

    /**
     * 对任意命中表采样当前帧合并 3D 点光源（支持叠加偏移 {@code offsetX} 与模型缩放 {@code scale}，
     * 供爆回 7 击与 CA 9 击共同驱动地台点光源与受击打光）。
     */
    @Nullable
    public static ActivePointLight sampleActiveLightForSpecs(float elapsedSec, List<HitSpec> specs,
                                                             float offsetX, float scale) {
        float sumW = 0f;
        float wx = 0f;
        float wy = 0f;
        float wz = 0f;
        float rad = 0f;
        float r = 0f;
        float g = 0f;
        float b = 0f;
        float maxI = 0f;
        for (HitSpec h : specs) {
            float dt = elapsedSec - h.startSec();
            if (dt < 0f || dt >= h.duration()) {
                continue;
            }
            float inten = h.peakIntensity() * envelope(dt / h.duration());
            if (inten <= 0.01f) {
                continue;
            }
            sumW += inten;
            wx += (offsetX + h.wx() * scale) * inten;
            wy += (h.wy() * scale) * inten;
            wz += (h.wz() * scale) * inten;
            rad = Math.max(rad, h.radiusBlocks());
            r += h.r() * inten;
            g += h.g() * inten;
            b += h.b() * inten;
            if (inten > maxI) {
                maxI = inten;
            }
        }
        if (sumW <= 0.01f) {
            return null;
        }
        float inv = 1f / sumW;
        return new ActivePointLight(
                wx * inv, wy * inv, wz * inv,
                rad, Math.min(2.4f, maxI),
                r * inv, g * inv, b * inv);
    }

    /**
     * 在 Iris 世界渲染模式下，根据命中点瞬间爆光抬升双人实体的方块光照明度（blockLight 最高拉至 15），
     * 模拟强闪光瞬间打亮角色面部与躯干。
     */
    public static int boostPackedLight(int basePackedLight, float elapsedSec) {
        return boostPackedLightFor(basePackedLight, sampleActiveLight(elapsedSec));
    }

    /** 根据指定点光源动态抬升实体打包光照。 */
    public static int boostPackedLightFor(int basePackedLight, @Nullable ActivePointLight light) {
        if (light == null || light.intensity() <= 0.05f) {
            return basePackedLight;
        }
        int block = LightTexture.block(basePackedLight);
        int sky = LightTexture.sky(basePackedLight);
        int boost = Math.min(15, Math.round(light.intensity() * 10.5f));
        int newBlock = Math.max(block, boost);
        int newSky = Math.max(sky, Math.min(15, sky + Math.round(light.intensity() * 4f)));
        return LightTexture.pack(newBlock, newSky);
    }
    /**
     * 计算地台单个顶点 {@code (vx, vy, vz)} 受到当前命中点光源的逐顶点增量照度，
     * 叠加至 {@code outRgb[0..2]}（范围 0..1 之上可微过曝后夹紧）。
     */
    public static void accumulateFloorLight(@Nullable ActivePointLight light,
                                            float vx, float vy, float vz,
                                            float[] outRgb) {
        if (light == null || light.intensity() <= 0.01f) {
            return;
        }
        float dx = vx - light.wx();
        float dy = vy - light.wy();
        float dz = vz - light.wz();
        float distSq = dx * dx + dy * dy + dz * dz;
        float maxR = light.radius();
        if (distSq >= maxR * maxR) {
            return;
        }
        float dist = (float) Math.sqrt(distSq);
        float edge = 1f - dist / maxR;
        float falloff = light.intensity() * (edge * edge) / (1.0f + distSq * 0.42f);
        outRgb[0] += light.r() * falloff * 0.85f;
        outRgb[1] += light.g() * falloff * 0.85f;
        outRgb[2] += light.b() * falloff * 0.85f;
    }

    /**
     * 在当前 3D 世界舞台坐标原点下绘制全部激活中的街霸6立体打击特效：
     * <ol>
     *   <li>双层面向相机的高能自发光核 + 柔和泛光 Bloom 光晕（{@code entityTranslucentEmissive}，在 Iris 下直接激发真实 Bloom）；</li>
     *   <li>8~14 道非均匀放射尖刺光针（{@code lightning} 加法混合）；</li>
     *   <li>高速扩张双层冲击光环（{@code lightning} 加法混合）；</li>
     *   <li>10~18 颗 3D 立体高速飞溅拉丝火星 / 水墨光尾。</li>
     * </ol>
     *
     * @param stagePose   已定位到 CA 世界舞台原点 (0,0,0) 的矩阵栈
     * @param buf         顶点缓冲源
     * @param elapsedSec  CA 连续播放秒数
     * @param camRotation 当前相机世界旋转四元数（用于让光核/冲击环/放射针精确面向镜头）
     */
    public static void render3dHitSparks(PoseStack stagePose, MultiBufferSource buf,
                                         float elapsedSec, Quaternionf camRotation) {
        render3dHitSparksForSpecs(stagePose, buf, elapsedSec, camRotation, Arrays.asList(CA_HITS));
    }

    /**
     * 通用街霸6立体打击特效绘制入口（同时供 CA 9 击与爆回 7 击复用）。
     */
    public static void render3dHitSparksForSpecs(PoseStack stagePose, MultiBufferSource buf,
                                                 float elapsedSec, Quaternionf camRotation,
                                                 List<HitSpec> specs) {
        boolean anyActive = false;
        for (HitSpec h : specs) {
            float dt = elapsedSec - h.startSec();
            if (dt >= 0f && dt < h.duration()) {
                anyActive = true;
                break;
            }
        }
        if (!anyActive) {
            return;
        }

        // 相机法平面正交基向量（世界空间）
        Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camRotation);
        Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camRotation);
        Vector3f camFwd = new Vector3f(0f, 0f, -1f).rotate(camRotation);

        PoseStack.Pose pose = stagePose.last();

        // 严格分两趟顺序申请 RenderType，避免非 Iris 原版 BufferSource 共用 sharedBuffer 时交叉写入抛 Not building!

        // Pass 1：双层高能自发光光核 + 柔和泛光 Bloom 晕（entityTranslucentEmissive）
        VertexConsumer starVc = buf.getBuffer(RenderType.entityTranslucentEmissive(T_STAR));
        for (HitSpec h : specs) {
            float dt = elapsedSec - h.startSec();
            if (dt < 0f || dt >= h.duration()) {
                continue;
            }
            float k = dt / h.duration();
            float env = envelope(k);
            if (env <= 0.01f) {
                continue;
            }
            float cx = h.wx() - camFwd.x * 0.06f;
            float cy = h.wy() - camFwd.y * 0.06f;
            float cz = h.wz() - camFwd.z * 0.06f;

            float haloR = (0.42f + 0.85f * (float) Math.sqrt(k)) * h.sparkScale();
            float haloA = Math.min(1f, env * (h.heavy() ? 0.95f : 0.78f));
            putBillboardQuad(starVc, pose, cx, cy, cz, camRight, camUp, camFwd,
                    haloR, k * 1.1f + h.index() * 0.7f, h.r(), h.g(), h.b(), haloA);

            float coreR = (0.28f + 0.24f * (1f - k)) * h.sparkScale();
            float coreA = Math.min(1f, env * 1.15f);
            putBillboardQuad(starVc, pose,
                    cx - camFwd.x * 0.02f, cy - camFwd.y * 0.02f, cz - camFwd.z * 0.02f,
                    camRight, camUp, camFwd,
                    coreR, -k * 1.8f + h.index() * 1.3f, 1.0f, 1.0f, 1.0f, coreA);
        }

        // Pass 2：放射尖刺 + 双冲击波光环 + 3D 高速飞溅拉丝火星（lightning 加法混合）
        VertexConsumer addVc = buf.getBuffer(RenderType.lightning());
        for (HitSpec h : specs) {
            float dt = elapsedSec - h.startSec();
            if (dt < 0f || dt >= h.duration()) {
                continue;
            }
            float k = dt / h.duration();
            float env = envelope(k);
            if (env <= 0.01f) {
                continue;
            }
            float cx = h.wx() - camFwd.x * 0.06f;
            float cy = h.wy() - camFwd.y * 0.06f;
            float cz = h.wz() - camFwd.z * 0.06f;

            // 2. 街霸6 放射状锐利尖刺火花（长短错落的菱形光针）
            int spikeCount = h.parry() ? 8 : (h.heavy() ? 14 : 10);
            for (int i = 0; i < spikeCount; i++) {
                float hash1 = pseudoRand(h.index() * 31 + i * 17 + 3);
                float hash2 = pseudoRand(h.index() * 53 + i * 29 + 11);
                float angle = (float) (i * (Math.PI * 2.0 / spikeCount)) + (hash1 - 0.5f) * 0.42f;
                float stretch = (float) Math.pow(k, 0.45);
                float inner = (0.04f + 0.28f * k) * h.sparkScale();
                float len = (0.45f + 0.95f * hash2) * (0.38f + 0.92f * stretch) * h.sparkScale();
                float halfW = (0.028f + 0.032f * hash1) * (1f - 0.72f * k) * h.sparkScale();
                float sa = Math.min(1f, env * (0.70f + 0.30f * hash2));
                float sr = (i % 3 == 0) ? 1.0f : h.r();
                float sg = (i % 3 == 0) ? 1.0f : h.g();
                float sb = (i % 3 == 0) ? 1.0f : h.b();
                putSpikeDiamond(addVc, pose, cx, cy, cz, camRight, camUp,
                        angle, inner, inner + len, halfW, sr, sg, sb, sa);
            }

            // 3. 高速扩张双冲击波光环（Shockwave Ring）
            float ringEase = 1f - (1f - k) * (1f - k);
            float ringR1 = (0.14f + (h.heavy() ? 1.28f : 0.88f) * ringEase) * h.sparkScale();
            float ringThick1 = (0.055f * (1f - 0.75f * k)) * h.sparkScale();
            float ringA1 = Math.min(1f, env * (h.parry() ? 0.92f : 0.72f));
            putShockRing(addVc, pose, cx, cy, cz, camRight, camUp,
                    ringR1, ringThick1, h.r(), h.g(), h.b(), ringA1);

            if (h.heavy() || h.parry()) {
                float ringR2 = (0.08f + (h.heavy() ? 0.82f : 0.58f) * ringEase) * h.sparkScale();
                float ringThick2 = (0.040f * (1f - 0.65f * k)) * h.sparkScale();
                putShockRing(addVc, pose, cx, cy, cz, camRight, camUp,
                        ringR2, ringThick2, 1.0f, 1.0f, 1.0f, Math.min(1f, env * 0.85f));
            }

            // 4. 3D 立体高速飞溅拉丝火星 / 光粒
            int sparkCount = h.parry() ? 10 : (h.heavy() ? 18 : 12);
            for (int i = 0; i < sparkCount; i++) {
                float u1 = pseudoRand(h.index() * 97 + i * 41 + 7);
                float u2 = pseudoRand(h.index() * 67 + i * 73 + 19);
                float u3 = pseudoRand(h.index() * 43 + i * 89 + 23);
                float az = u1 * (float) (Math.PI * 2.0);
                float el = (u2 - 0.42f) * 1.45f;
                float ce = (float) Math.cos(el);
                float vx = (float) Math.cos(az) * ce;
                float vy = (float) Math.sin(el);
                float vz = (float) Math.sin(az) * ce;
                float speed = (2.2f + 3.4f * u3) * h.sparkScale();
                float travel = speed * dt * (1f - 0.35f * k);
                float grav = -2.4f * dt * dt;
                float px = cx + vx * travel;
                float py = cy + vy * travel + grav;
                float pz = cz + vz * travel;
                float tailLen = (0.14f + 0.16f * u3) * (1f - 0.55f * k) * h.sparkScale();
                float tx = px - vx * tailLen;
                float ty = py - vy * tailLen + 0.02f * k;
                float tz = pz - vz * tailLen;
                float pa = Math.min(1f, env * (0.65f + 0.35f * u1));
                float pr = (i % 2 == 0) ? 1.0f : h.r();
                float pg = (i % 2 == 0) ? Math.min(1f, h.g() + 0.18f) : h.g();
                float pb = (i % 2 == 0) ? Math.min(1f, h.b() + 0.12f) : h.b();
                put3dStreak(addVc, pose, px, py, pz, tx, ty, tz,
                        camFwd, 0.022f * (1f - 0.5f * k) * h.sparkScale(),
                        pr, pg, pb, pa);
            }
        }
    }

    private static void putBillboardQuad(VertexConsumer vc, PoseStack.Pose pose,
                                         float cx, float cy, float cz,
                                         Vector3f camRight, Vector3f camUp, Vector3f camFwd,
                                         float halfSize, float rotRad,
                                         float r, float g, float b, float a) {
        int ri = clampByte(r);
        int gi = clampByte(g);
        int bi = clampByte(b);
        int ai = clampByte(a);
        if (ai <= 2) {
            return;
        }
        float c = (float) Math.cos(rotRad) * halfSize;
        float s = (float) Math.sin(rotRad) * halfSize;
        float rx = camRight.x * c + camUp.x * s;
        float ry = camRight.y * c + camUp.y * s;
        float rz = camRight.z * c + camUp.z * s;
        float ux = -camRight.x * s + camUp.x * c;
        float uy = -camRight.y * s + camUp.y * c;
        float uz = -camRight.z * s + camUp.z * c;
        float nx = -camFwd.x;
        float ny = -camFwd.y;
        float nz = -camFwd.z;

        emitStarVertex(vc, pose, cx - rx - ux, cy - ry - uy, cz - rz - uz, 0f, 1f, ri, gi, bi, ai, nx, ny, nz);
        emitStarVertex(vc, pose, cx + rx - ux, cy + ry - uy, cz + rz - uz, 1f, 1f, ri, gi, bi, ai, nx, ny, nz);
        emitStarVertex(vc, pose, cx + rx + ux, cy + ry + uy, cz + rz + uz, 1f, 0f, ri, gi, bi, ai, nx, ny, nz);
        emitStarVertex(vc, pose, cx - rx + ux, cy - ry + uy, cz - rz + uz, 0f, 0f, ri, gi, bi, ai, nx, ny, nz);
    }

    private static void emitStarVertex(VertexConsumer vc, PoseStack.Pose pose,
                                       float x, float y, float z, float u, float v,
                                       int r, int g, int b, int a,
                                       float nx, float ny, float nz) {
        vc.addVertex(pose, x, y, z)
                .setColor(r, g, b, a)
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT)
                .setNormal(pose, nx, ny, nz);
    }

    private static void putSpikeDiamond(VertexConsumer vc, PoseStack.Pose pose,
                                        float cx, float cy, float cz,
                                        Vector3f camRight, Vector3f camUp,
                                        float angle, float r0, float r1, float halfW,
                                        float r, float g, float b, float a) {
        if (a <= 0.01f || r1 <= r0) {
            return;
        }
        float ca = (float) Math.cos(angle);
        float sa = (float) Math.sin(angle);
        // 沿尖刺方向的单位向量 d 与垂直向量 p
        float dx = camRight.x * ca + camUp.x * sa;
        float dy = camRight.y * ca + camUp.y * sa;
        float dz = camRight.z * ca + camUp.z * sa;
        float px = (-camRight.x * sa + camUp.x * ca) * halfW;
        float py = (-camRight.y * sa + camUp.y * ca) * halfW;
        float pz = (-camRight.z * sa + camUp.z * ca) * halfW;

        float rm = r0 + (r1 - r0) * 0.24f;
        float x0 = cx + dx * r0;
        float y0 = cy + dy * r0;
        float z0 = cz + dz * r0;
        float xm = cx + dx * rm;
        float ym = cy + dy * rm;
        float zm = cz + dz * rm;
        float x1 = cx + dx * r1;
        float y1 = cy + dy * r1;
        float z1 = cz + dz * r1;

        int ri = clampByte(r);
        int gi = clampByte(g);
        int bi = clampByte(b);
        int ai = clampByte(a);
        int tipA = clampByte(a * 0.08f);

        vc.addVertex(pose, x0, y0, z0).setColor(255, 255, 255, ai);
        vc.addVertex(pose, xm + px, ym + py, zm + pz).setColor(ri, gi, bi, ai);
        vc.addVertex(pose, x1, y1, z1).setColor(ri, gi, bi, tipA);
        vc.addVertex(pose, xm - px, ym - py, zm - pz).setColor(ri, gi, bi, ai);
    }

    private static void putShockRing(VertexConsumer vc, PoseStack.Pose pose,
                                     float cx, float cy, float cz,
                                     Vector3f camRight, Vector3f camUp,
                                     float radius, float thick,
                                     float r, float g, float b, float a) {
        int ai = clampByte(a);
        if (ai <= 2 || radius <= 0.01f || thick <= 0.002f) {
            return;
        }
        int ri = clampByte(r);
        int gi = clampByte(g);
        int bi = clampByte(b);
        float rIn = Math.max(0.01f, radius - thick * 0.5f);
        float rOut = radius + thick * 0.5f;
        double step = Math.PI * 2.0 / RING_SEGMENTS;
        for (int i = 0; i < RING_SEGMENTS; i++) {
            float a0 = (float) (i * step);
            float a1 = (float) ((i + 1) * step);
            float c0 = (float) Math.cos(a0);
            float s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1);
            float s1 = (float) Math.sin(a1);

            float d0x = camRight.x * c0 + camUp.x * s0;
            float d0y = camRight.y * c0 + camUp.y * s0;
            float d0z = camRight.z * c0 + camUp.z * s0;
            float d1x = camRight.x * c1 + camUp.x * s1;
            float d1y = camRight.y * c1 + camUp.y * s1;
            float d1z = camRight.z * c1 + camUp.z * s1;

            vc.addVertex(pose, cx + d0x * rIn, cy + d0y * rIn, cz + d0z * rIn).setColor(255, 255, 255, ai);
            vc.addVertex(pose, cx + d0x * rOut, cy + d0y * rOut, cz + d0z * rOut).setColor(ri, gi, bi, ai / 2);
            vc.addVertex(pose, cx + d1x * rOut, cy + d1y * rOut, cz + d1z * rOut).setColor(ri, gi, bi, ai / 2);
            vc.addVertex(pose, cx + d1x * rIn, cy + d1y * rIn, cz + d1z * rIn).setColor(255, 255, 255, ai);
        }
    }

    private static void put3dStreak(VertexConsumer vc, PoseStack.Pose pose,
                                    float x0, float y0, float z0,
                                    float x1, float y1, float z1,
                                    Vector3f camFwd, float halfW,
                                    float r, float g, float b, float a) {
        int ai = clampByte(a);
        if (ai <= 2) {
            return;
        }
        float dx = x0 - x1;
        float dy = y0 - y1;
        float dz = z0 - z1;
        // 垂直于飞行方向与视线的宽边向量
        float sx = dy * camFwd.z - dz * camFwd.y;
        float sy = dz * camFwd.x - dx * camFwd.z;
        float sz = dx * camFwd.y - dy * camFwd.x;
        float len = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
        if (len < 1e-4f) {
            return;
        }
        float sc = halfW / len;
        sx *= sc;
        sy *= sc;
        sz *= sc;
        int ri = clampByte(r);
        int gi = clampByte(g);
        int bi = clampByte(b);

        vc.addVertex(pose, x0 + sx, y0 + sy, z0 + sz).setColor(255, 255, 255, ai);
        vc.addVertex(pose, x0 - sx, y0 - sy, z0 - sz).setColor(255, 255, 255, ai);
        vc.addVertex(pose, x1 - sx * 0.2f, y1 - sy * 0.2f, z1 - sz * 0.2f).setColor(ri, gi, bi, 0);
        vc.addVertex(pose, x1 + sx * 0.2f, y1 + sy * 0.2f, z1 + sz * 0.2f).setColor(ri, gi, bi, 0);
    }

    private static float pseudoRand(int seed) {
        int x = seed * 747796405 + 289133645;
        x = ((x >>> ((x >>> 28) + 4)) ^ x) * 277803737;
        x = (x >>> 22) ^ x;
        return (x & 0xFFFF) / 65535.0f;
    }

    private static int clampByte(float v) {
        return Math.max(0, Math.min(255, Math.round(v * 255f)));
    }
}
