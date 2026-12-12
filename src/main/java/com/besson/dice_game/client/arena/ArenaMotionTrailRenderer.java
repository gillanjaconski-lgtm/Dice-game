package com.besson.dice_game.client.arena;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import javax.annotation.Nullable;

import com.besson.dice_game.DiceGameMod;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Quaternionf;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * 星斗场 CA「月牙醉崩」与「爆回」的 3D 拳脚挥动空气流光丝带渲染器（零 GeckoLib / 零 Iris 依赖）。
 *
 * <p>数据来源于 {@code assets/dice_game/cinematics/vfx_trails.json}（100Hz 精确 13 骨 FK 烘焙轨迹），
 * 使用双层 3D 弧形丝带网格复刻街霸6 / 史诗战斗风格的手脚挥动空气波动流光：</p>
 * <ul>
 *   <li><b>主气浪层</b>：{@code RenderType.entityTranslucentEmissive(motion_trail.png)} 双面渲染，
 *       呈现多频空气波纹条带与柔和羽化边缘，在 Iris 光影下直接激发原生 Bloom；</li>
 *   <li><b>外刃锋芒流丝层</b>：{@code RenderType.lightning()} 加法混合紧贴拳脚外刃高光锋线，
 *       叠加出白/金/橙/银的多色流动层次感。</li>
 * </ul>
 */
@OnlyIn(Dist.CLIENT)
public final class ArenaMotionTrailRenderer {

    public static final ResourceLocation TRAILS_JSON = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "cinematics/vfx_trails.json");
    private static final ResourceLocation T_MOTION_TRAIL = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "textures/vfx/motion_trail.png");

    public static final String ANIM_KEY_CA = "ca";
    public static final String ANIM_KEY_BAKKAI = "bakkai";

    private record TrailArc(
            String anim,
            float startSec,
            float endSec,
            float fadeOutSec,
            float windowSec,
            float outR, float outG, float outB,
            float inR, float inG, float inB,
            float alphaScale,
            float[][] samples) { // [i] = {t, bx, by, bz, tx, ty, tz}
    }

    private record LoadedData(java.util.Map<String, List<TrailArc>> arcsByAnim,
                              java.util.Map<String, List<ArenaCaHitVfx.HitSpec>> hitsByAnim) {
    }
    @Nullable
    private static volatile ResourceManager cachedRm;
    @Nullable
    private static volatile LoadedData cachedData;

    private ArenaMotionTrailRenderer() {
    }

    public static void invalidate() {
        cachedRm = null;
        cachedData = null;
    }

    /**
     * 在当前 3D 局部/世界舞台矩阵下，绘制指定招式（{@code "ca"} 或 {@code "bakkai"}）
     * 在连续时刻 {@code elapsedSec} 活跃的全部 3D 拳脚空气流光丝带。
     */
    public static void renderTrails(PoseStack stagePose, MultiBufferSource buf,
                                    String animKey, float elapsedSec) {
        LoadedData data = getData();
        if (data == null || stagePose == null || buf == null) {
            return;
        }
        List<TrailArc> arcs = data.arcsByAnim().getOrDefault(animKey, Collections.emptyList());
        if (arcs.isEmpty()) {
            return;
        }

        // 先检测是否有任意活跃弧线，避免无流光帧申请空的 VertexConsumer
        boolean any = false;
        for (TrailArc arc : arcs) {
            if (elapsedSec >= arc.startSec() && elapsedSec <= arc.endSec() + arc.fadeOutSec()) {
                any = true;
                break;
            }
        }
        if (!any) {
            return;
        }

        PoseStack.Pose pose = stagePose.last();
        float[] p0 = new float[6];
        float[] p1 = new float[6];
        // 复用点序列缓存：最多 48 个采样段足够 100Hz 0.35s 窗口丝滑如绢
        float[][] pts = new float[48][7]; // {u, bx, by, bz, tx, ty, tz}
        float uvPhase = (elapsedSec * 1.4f) % 1.0f;

        // 注意：未开 Iris 光影时，原版 MultiBufferSource.BufferSource 对非固定 RenderType 共用同一 sharedBuffer，
        // 连续获取 entityTranslucentEmissive 与 lightning 并交替写入会在 BufferBuilder.ensureBuilding 抛 Not building!。
        // 因此严格拆成两趟顺序提交：第一趟写完主气浪丝带，第二趟再申请并写完外刃加法流光。

        // Pass 1：主气浪空气波动带（双面绘制确保任意机位清晰可见，不背面剔除）
        VertexConsumer ribbonVc = buf.getBuffer(RenderType.entityTranslucentEmissive(T_MOTION_TRAIL));
        for (TrailArc arc : arcs) {
            if (elapsedSec < arc.startSec() || elapsedSec > arc.endSec() + arc.fadeOutSec()) {
                continue;
            }
            float headT = Math.min(elapsedSec, arc.endSec());
            float tailT = Math.max(arc.startSec(), elapsedSec - arc.windowSec());
            if (headT - tailT < 0.006f) {
                continue;
            }
            float fade = computeArcFade(arc, elapsedSec);
            if (fade <= 0.01f) {
                continue;
            }
            int count = extractWindowPoints(arc.samples(), tailT, headT, pts);
            if (count < 2) {
                continue;
            }
            int or = clampByte(arc.outR());
            int og = clampByte(arc.outG());
            int ob = clampByte(arc.outB());
            int ir = clampByte(arc.inR());
            int ig = clampByte(arc.inG());
            int ib = clampByte(arc.inB());

            for (int i = 0; i < count - 1; i++) {
                float uA = pts[i][0];
                float uB = pts[i + 1][0];
                System.arraycopy(pts[i], 1, p0, 0, 6);
                System.arraycopy(pts[i + 1], 1, p1, 0, 6);
                float dTipSq = sq(p1[3] - p0[3]) + sq(p1[4] - p0[4]) + sq(p1[5] - p0[5]);
                if (dTipSq > 4.0f) {
                    continue;
                }
                float aA = fade * arcAlphaAlongU(uA);
                float aB = fade * arcAlphaAlongU(uB);

                float ex1 = p1[3] - p0[3];
                float ey1 = p1[4] - p0[4];
                float ez1 = p1[5] - p0[5];
                float ex2 = p0[0] - p0[3];
                float ey2 = p0[1] - p0[4];
                float ez2 = p0[2] - p0[5];
                float nx = ey1 * ez2 - ez1 * ey2;
                float ny = ez1 * ex2 - ex1 * ez2;
                float nz = ex1 * ey2 - ey1 * ex2;
                float nLen = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                if (nLen > 1e-4f) {
                    nx /= nLen;
                    ny /= nLen;
                    nz /= nLen;
                } else {
                    nx = 0f;
                    ny = 1f;
                    nz = 0f;
                }

                float uTexA = Math.max(0.01f, Math.min(0.99f, uA));
                float uTexB = Math.max(0.01f, Math.min(0.99f, uB));
                int iaA = clampByte(aA * 0.92f);
                int iaB = clampByte(aB * 0.92f);
                int innerAlphaA = clampByte(aA * 0.58f);
                int innerAlphaB = clampByte(aB * 0.58f);

                // 正面：内缘用 outerRgb（暖橙/气浪色），外刃用 innerRgb（高亮白金锋芒）
                emitRibbonQuad(ribbonVc, pose,
                        p0[0], p0[1], p0[2], p0[3], p0[4], p0[5],
                        p1[0], p1[1], p1[2], p1[3], p1[4], p1[5],
                        uTexA, uTexB,
                        or, og, ob, innerAlphaA, innerAlphaB,
                        ir, ig, ib, iaA, iaB,
                        nx, ny, nz);
                // 背面：反向缠绕防背面剔除
                emitRibbonQuad(ribbonVc, pose,
                        p1[0], p1[1], p1[2], p1[3], p1[4], p1[5],
                        p0[0], p0[1], p0[2], p0[3], p0[4], p0[5],
                        uTexB, uTexA,
                        or, og, ob, innerAlphaB, innerAlphaA,
                        ir, ig, ib, iaB, iaA,
                        -nx, -ny, -nz);
            }
        }

        // Pass 2：外刃极亮流光核心丝带（加法混合 Additive，紧贴外 32% 锋芒）
        VertexConsumer edgeVc = buf.getBuffer(RenderType.lightning());
        for (TrailArc arc : arcs) {
            if (elapsedSec < arc.startSec() || elapsedSec > arc.endSec() + arc.fadeOutSec()) {
                continue;
            }
            float headT = Math.min(elapsedSec, arc.endSec());
            float tailT = Math.max(arc.startSec(), elapsedSec - arc.windowSec());
            if (headT - tailT < 0.006f) {
                continue;
            }
            float fade = computeArcFade(arc, elapsedSec);
            if (fade <= 0.01f) {
                continue;
            }
            int count = extractWindowPoints(arc.samples(), tailT, headT, pts);
            if (count < 2) {
                continue;
            }
            int or = clampByte(arc.outR());
            int og = clampByte(arc.outG());
            int ob = clampByte(arc.outB());
            int ir = clampByte(arc.inR());
            int ig = clampByte(arc.inG());
            int ib = clampByte(arc.inB());

            for (int i = 0; i < count - 1; i++) {
                float uA = pts[i][0];
                float uB = pts[i + 1][0];
                System.arraycopy(pts[i], 1, p0, 0, 6);
                System.arraycopy(pts[i + 1], 1, p1, 0, 6);
                float dTipSq = sq(p1[3] - p0[3]) + sq(p1[4] - p0[4]) + sq(p1[5] - p0[5]);
                if (dTipSq > 4.0f) {
                    continue;
                }
                float aA = fade * arcAlphaAlongU(uA);
                float aB = fade * arcAlphaAlongU(uB);
                int edgeA = clampByte(aA * 0.72f);
                int edgeB = clampByte(aB * 0.72f);
                if (edgeA <= 2 && edgeB <= 2) {
                    continue;
                }
                float midFrac = 0.68f + 0.04f * (float) Math.sin((uA + uvPhase) * Math.PI * 4.0);
                float m0x = p0[0] + (p0[3] - p0[0]) * midFrac;
                float m0y = p0[1] + (p0[4] - p0[1]) * midFrac;
                float m0z = p0[2] + (p0[5] - p0[2]) * midFrac;
                float m1x = p1[0] + (p1[3] - p1[0]) * midFrac;
                float m1y = p1[1] + (p1[4] - p1[1]) * midFrac;
                float m1z = p1[2] + (p1[5] - p1[2]) * midFrac;

                // 正反双面加法高光丝
                edgeVc.addVertex(pose, m0x, m0y, m0z).setColor(or, og, ob, 0);
                edgeVc.addVertex(pose, p0[3], p0[4], p0[5]).setColor(ir, ig, ib, edgeA);
                edgeVc.addVertex(pose, p1[3], p1[4], p1[5]).setColor(ir, ig, ib, edgeB);
                edgeVc.addVertex(pose, m1x, m1y, m1z).setColor(or, og, ob, 0);

                edgeVc.addVertex(pose, m1x, m1y, m1z).setColor(or, og, ob, 0);
                edgeVc.addVertex(pose, p1[3], p1[4], p1[5]).setColor(ir, ig, ib, edgeB);
                edgeVc.addVertex(pose, p0[3], p0[4], p0[5]).setColor(ir, ig, ib, edgeA);
                edgeVc.addVertex(pose, m0x, m0y, m0z).setColor(or, og, ob, 0);
            }
        }
    }

    /** 计算单条流光弧在当前时刻的整体衰减系数（起手淡入 + 结束后二次方淡出）。 */
    private static float computeArcFade(TrailArc arc, float elapsedSec) {
        float fade = arc.alphaScale();
        float ageIn = elapsedSec - arc.startSec();
        if (ageIn < 0.035f) {
            fade *= Math.max(0f, ageIn / 0.035f);
        }
        if (elapsedSec > arc.endSec()) {
            float over = (elapsedSec - arc.endSec()) / Math.max(0.01f, arc.fadeOutSec());
            float inv = Math.max(0f, 1f - over);
            fade *= inv * inv;
        }
        return fade;
    }

    /** 在当前局部/世界舞台矩阵下渲染指定招式（爆回 7 击或剑/斧/锤/三叉戟命中）的 3D 打击光点。 */
    public static void renderHitSparksForAnim(PoseStack stagePose, MultiBufferSource buf,
                                              String animKey, float elapsedSec, Quaternionf camRotation) {
        LoadedData data = getData();
        if (data == null || animKey == null || animKey.isEmpty()) {
            return;
        }
        List<ArenaCaHitVfx.HitSpec> hits = data.hitsByAnim().get(animKey);
        if (hits == null || hits.isEmpty()) {
            return;
        }
        ArenaCaHitVfx.render3dHitSparksForSpecs(stagePose, buf, elapsedSec, camRotation, hits);
    }

    /** 兼容入口：渲染爆回 7 击 3D 打击光点。 */
    public static void renderBakkaiHitSparks(PoseStack stagePose, MultiBufferSource buf,
                                             float elapsedSec, Quaternionf camRotation) {
        renderHitSparksForAnim(stagePose, buf, ANIM_KEY_BAKKAI, elapsedSec, camRotation);
    }

    /** 采样指定招式（爆回或剑/斧/锤/三叉戟）在当前帧的世界空间点光源（用于照亮 3D 地台与角色受击面）。 */
    @Nullable
    public static ArenaCaHitVfx.ActivePointLight sampleActiveLightForAnim(String animKey, float elapsedSec,
                                                                          float offsetX, float scale) {
        LoadedData data = getData();
        if (data == null || animKey == null || animKey.isEmpty()) {
            return null;
        }
        List<ArenaCaHitVfx.HitSpec> hits = data.hitsByAnim().get(animKey);
        if (hits == null || hits.isEmpty()) {
            return null;
        }
        return ArenaCaHitVfx.sampleActiveLightForSpecs(elapsedSec, hits, offsetX, scale);
    }

    /** 兼容入口：采样爆回 7 击的世界空间点光源。 */
    @Nullable
    public static ArenaCaHitVfx.ActivePointLight sampleBakkaiActiveLight(float elapsedSec,
                                                                         float offsetX, float scale) {
        return sampleActiveLightForAnim(ANIM_KEY_BAKKAI, elapsedSec, offsetX, scale);
    }
    private static float arcAlphaAlongU(float u) {
        float tail = (float) Math.pow(Math.max(0f, Math.min(1f, u / 0.85f)), 1.35);
        float tip = Math.max(0f, Math.min(1f, (1f - u) / 0.08f));
        return tail * (0.35f + 0.65f * tip);
    }

    private static int extractWindowPoints(float[][] samples, float tailT, float headT, float[][] out) {
        if (samples.length < 2) {
            return 0;
        }
        int maxOut = out.length;
        float span = Math.max(1e-4f, headT - tailT);
        int idx = 0;

        // 起点精确插值（u = 0）
        sampleAt(samples, tailT, out[idx], 0f);
        idx++;

        // 中间所有落入 (tailT, headT) 的 100Hz 烘焙节点
        for (float[] row : samples) {
            float t = row[0];
            if (t <= tailT + 1e-4f) {
                continue;
            }
            if (t >= headT - 1e-4f) {
                break;
            }
            if (idx >= maxOut - 1) {
                break;
            }
            float u = (t - tailT) / span;
            out[idx][0] = u;
            out[idx][1] = row[1];
            out[idx][2] = row[2];
            out[idx][3] = row[3];
            out[idx][4] = row[4];
            out[idx][5] = row[5];
            out[idx][6] = row[6];
            idx++;
        }

        // 终点精确插值（u = 1）
        sampleAt(samples, headT, out[idx], 1f);
        idx++;
        return idx;
    }

    private static void sampleAt(float[][] samples, float t, float[] dst, float uVal) {
        dst[0] = uVal;
        int n = samples.length;
        if (t <= samples[0][0]) {
            System.arraycopy(samples[0], 1, dst, 1, 6);
            return;
        }
        if (t >= samples[n - 1][0]) {
            System.arraycopy(samples[n - 1], 1, dst, 1, 6);
            return;
        }
        int lo = 0;
        int hi = n - 1;
        while (lo + 1 < hi) {
            int mid = (lo + hi) >>> 1;
            if (samples[mid][0] <= t) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        float[] a = samples[lo];
        float[] b = samples[hi];
        float frac = (t - a[0]) / Math.max(1e-5f, b[0] - a[0]);
        for (int c = 1; c <= 6; c++) {
            dst[c] = a[c] + (b[c] - a[c]) * frac;
        }
    }

    private static void emitRibbonQuad(VertexConsumer vc, PoseStack.Pose pose,
                                       float b0x, float b0y, float b0z,
                                       float t0x, float t0y, float t0z,
                                       float b1x, float b1y, float b1z,
                                       float t1x, float t1y, float t1z,
                                       float u0, float u1,
                                       int or, int og, int ob, int aIn0, int aIn1,
                                       int ir, int ig, int ib, int aOut0, int aOut1,
                                       float nx, float ny, float nz) {
        vc.addVertex(pose, b0x, b0y, b0z).setColor(or, og, ob, aIn0)
                .setUv(u0, 0.0f).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT).setNormal(pose, nx, ny, nz);
        vc.addVertex(pose, t0x, t0y, t0z).setColor(ir, ig, ib, aOut0)
                .setUv(u0, 1.0f).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT).setNormal(pose, nx, ny, nz);
        vc.addVertex(pose, t1x, t1y, t1z).setColor(ir, ig, ib, aOut1)
                .setUv(u1, 1.0f).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT).setNormal(pose, nx, ny, nz);
        vc.addVertex(pose, b1x, b1y, b1z).setColor(or, og, ob, aIn1)
                .setUv(u1, 0.0f).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT).setNormal(pose, nx, ny, nz);
    }

    @Nullable
    private static LoadedData getData() {
        Minecraft mc = Minecraft.getInstance();
        ResourceManager rm = mc != null ? mc.getResourceManager() : null;
        if (rm == null) {
            return cachedData;
        }
        if (cachedData != null && cachedRm == rm) {
            return cachedData;
        }
        LoadedData loaded = loadFrom(rm);
        cachedRm = rm;
        cachedData = loaded;
        return loaded;
    }

    @Nullable
    private static LoadedData loadFrom(ResourceManager rm) {
        try {
            Optional<Resource> resOpt = rm.getResource(TRAILS_JSON);
            if (resOpt.isEmpty()) {
                return null;
            }
            try (InputStream in = resOpt.get().open();
                 InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                JsonElement rootEl = JsonParser.parseReader(reader);
                if (rootEl == null || !rootEl.isJsonObject()) {
                    return null;
                }
                JsonObject root = rootEl.getAsJsonObject();
                java.util.Map<String, List<TrailArc>> arcsByAnim = new java.util.HashMap<>();
                JsonArray arcArr = root.getAsJsonArray("arcs");
                if (arcArr != null) {
                    for (JsonElement el : arcArr) {
                        if (!el.isJsonObject()) {
                            continue;
                        }
                        JsonObject o = el.getAsJsonObject();
                        String anim = getStr(o, "anim", "ca");
                        float[] outRgb = getRgb(o, "outerRgb", 1f, 0.65f, 0.25f);
                        float[] inRgb = getRgb(o, "innerRgb", 1f, 1f, 1f);
                        JsonArray sampArr = o.getAsJsonArray("samples");
                        if (sampArr == null || sampArr.size() < 2) {
                            continue;
                        }
                        float[][] samples = new float[sampArr.size()][7];
                        for (int i = 0; i < sampArr.size(); i++) {
                            JsonArray row = sampArr.get(i).getAsJsonArray();
                            for (int c = 0; c < 7 && c < row.size(); c++) {
                                samples[i][c] = row.get(c).getAsFloat();
                            }
                        }
                        TrailArc arc = new TrailArc(
                                anim,
                                getF(o, "startSec", 0f),
                                getF(o, "endSec", 0f),
                                getF(o, "fadeOutSec", 0.14f),
                                getF(o, "windowSec", 0.18f),
                                outRgb[0], outRgb[1], outRgb[2],
                                inRgb[0], inRgb[1], inRgb[2],
                                getF(o, "alphaScale", 0.85f),
                                samples);
                        arcsByAnim.computeIfAbsent(anim, k -> new ArrayList<>()).add(arc);
                    }
                }

                java.util.Map<String, List<ArenaCaHitVfx.HitSpec>> hitsByAnim = new java.util.HashMap<>();
                JsonArray bkHitArr = root.getAsJsonArray("bakkaiHits");
                if (bkHitArr != null) {
                    hitsByAnim.put(ANIM_KEY_BAKKAI, parseHitSpecArray(bkHitArr));
                }
                if (root.has("weaponHits") && root.get("weaponHits").isJsonObject()) {
                    JsonObject whObj = root.getAsJsonObject("weaponHits");
                    for (String key : whObj.keySet()) {
                        if (whObj.get(key).isJsonArray()) {
                            hitsByAnim.put(key, parseHitSpecArray(whObj.getAsJsonArray(key)));
                        }
                    }
                }
                return new LoadedData(
                        Collections.unmodifiableMap(arcsByAnim),
                        Collections.unmodifiableMap(hitsByAnim));
            }
        } catch (Throwable t) {
            DiceGameMod.LOGGER.warn("[星斗场] 加载拳脚流光轨迹 cinematics/vfx_trails.json 失败", t);
            return null;
        }
    }

    private static List<ArenaCaHitVfx.HitSpec> parseHitSpecArray(JsonArray hitArr) {
        List<ArenaCaHitVfx.HitSpec> out = new ArrayList<>();
        for (JsonElement el : hitArr) {
            if (!el.isJsonObject()) {
                continue;
            }
            JsonObject o = el.getAsJsonObject();
            float[] rgb = getRgb(o, "rgb", 1f, 0.72f, 0.28f);
            boolean heavy = o.has("heavy") && o.get("heavy").getAsBoolean();
            out.add(new ArenaCaHitVfx.HitSpec(
                    o.has("index") ? o.get("index").getAsInt() : out.size(),
                    getF(o, "startSec", 0f),
                    getF(o, "duration", 0.22f),
                    getF(o, "wx", 0f),
                    getF(o, "wy", 1f),
                    getF(o, "wz", 0f),
                    heavy ? 4.5f : 3.0f,
                    heavy ? 1.8f : 1.2f,
                    rgb[0], rgb[1], rgb[2],
                    getF(o, "sparkScale", 1.0f),
                    heavy,
                    false));
        }
        return Collections.unmodifiableList(out);
    }

    private static float getF(JsonObject o, String k, float def) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsFloat() : def;
    }

    private static String getStr(JsonObject o, String k, String def) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : def;
    }

    private static float[] getRgb(JsonObject o, String k, float r, float g, float b) {
        float[] out = {r, g, b};
        if (o.has(k) && o.get(k).isJsonArray()) {
            JsonArray arr = o.getAsJsonArray(k);
            for (int i = 0; i < 3 && i < arr.size(); i++) {
                out[i] = arr.get(i).getAsFloat();
            }
        }
        return out;
    }

    private static float sq(float v) {
        return v * v;
    }

    private static int clampByte(float v) {
        return Math.max(0, Math.min(255, Math.round(v * 255f)));
    }
}
