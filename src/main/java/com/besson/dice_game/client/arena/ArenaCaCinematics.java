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
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * 星斗场「CA 月牙醉崩」客户端分镜数据加载器与 2D 电影后期渲染层（零 GeckoLib 依赖）。
 *
 * <p>数据来源于 {@code assets/dice_game/cinematics/ca.json}，在资源热重载（F3+T）时
 * 自动感知 {@link ResourceManager} 切换并重新加载，保证与 GeckoLib 动画/模型同步刷新。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class ArenaCaCinematics {

    public static final ResourceLocation CA_JSON = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "cinematics/ca.json");
    private static final ResourceLocation T_STAR = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "textures/gui/arena2/star.png");

    public record Shot(
            String id,
            float startSec,
            float endSec,
            boolean letterbox,
            String filter,
            boolean hideDefender,
            float[] startEye,
            float[] startRot,
            float startFov,
            float[] endEye,
            float[] endRot,
            float endFov) {
    }

    public record CameraSample(
            String shotId,
            float eyeX, float eyeY, float eyeZ,
            float rotX, float rotY, float rotZ,
            float fov,
            boolean letterbox,
            String filter,
            boolean hideDefender) {
    }

    public record DefBodySample(
            float x, float y, float z,
            float rx, float ry, float rz) {
    }

    private final float totalSeconds;
    private final float mainDamageSeconds;
    private final float flowSeconds;
    private final List<Shot> shots;
    private final float[][] defBodyTrack; // [i] = {t, x, y, z, rx, ry, rz}

    private static volatile ResourceManager cachedRm;
    private static volatile ArenaCaCinematics cachedInstance;

    private ArenaCaCinematics(float totalSeconds, float mainDamageSeconds, float flowSeconds,
                              List<Shot> shots, float[][] defBodyTrack) {
        this.totalSeconds = totalSeconds;
        this.mainDamageSeconds = mainDamageSeconds;
        this.flowSeconds = flowSeconds;
        this.shots = shots;
        this.defBodyTrack = defBodyTrack;
    }

    /** 读取或复用当前资源包下的 {@code cinematics/ca.json}；缺失或解析失败返回 {@code null}。 */
    @Nullable
    public static ArenaCaCinematics get() {
        Minecraft mc = Minecraft.getInstance();
        ResourceManager rm = mc != null ? mc.getResourceManager() : null;
        if (rm == null) {
            return cachedInstance;
        }
        if (cachedInstance != null && cachedRm == rm) {
            return cachedInstance;
        }
        ArenaCaCinematics loaded = loadFrom(rm);
        cachedRm = rm;
        cachedInstance = loaded;
        return loaded;
    }

    /** 主动清空缓存并释放黑白后处理资源（配合会话重置或资源热重载）。 */
    public static void invalidate() {
        cachedRm = null;
        cachedInstance = null;
        ArenaCaPostFx.close();
        ArenaCaFinisherOverlay.invalidate();
        ArenaMotionTrailRenderer.invalidate();
    }

    @Nullable
    private static ArenaCaCinematics loadFrom(ResourceManager rm) {
        try {
            Optional<Resource> resOpt = rm.getResource(CA_JSON);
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
                float totalSec = getFloat(root, "totalSeconds", 10.86f);
                float dmgSec = getFloat(root, "mainDamageSeconds", 9.18f);
                float flowSec = getFloat(root, "flowSeconds", 9.98f);

                List<Shot> shots = new ArrayList<>();
                JsonArray shotArr = root.getAsJsonArray("shots");
                if (shotArr != null) {
                    for (JsonElement el : shotArr) {
                        if (!el.isJsonObject()) {
                            continue;
                        }
                        JsonObject s = el.getAsJsonObject();
                        shots.add(new Shot(
                                getString(s, "id", "S01"),
                                getFloat(s, "startSec", 0f),
                                getFloat(s, "endSec", 1f),
                                getBool(s, "letterbox", false),
                                getString(s, "filter", "normal_bright"),
                                getBool(s, "hideDefender", false),
                                getVec3(s, "startEye"),
                                getVec3(s, "startRot"),
                                getFloat(s, "startFov", 44f),
                                getVec3(s, "endEye"),
                                getVec3(s, "endRot"),
                                getFloat(s, "endFov", 44f)
                        ));
                    }
                }
                if (shots.isEmpty()) {
                    return null;
                }

                float[][] defTrack = new float[0][];
                JsonArray defArr = root.getAsJsonArray("defBodyTrack");
                if (defArr != null && !defArr.isEmpty()) {
                    defTrack = new float[defArr.size()][7];
                    for (int i = 0; i < defArr.size(); i++) {
                        JsonArray row = defArr.get(i).getAsJsonArray();
                        for (int c = 0; c < 7 && c < row.size(); c++) {
                            defTrack[i][c] = row.get(c).getAsFloat();
                        }
                    }
                }
                return new ArenaCaCinematics(totalSec, dmgSec, flowSec,
                        Collections.unmodifiableList(shots), defTrack);
            }
        } catch (Throwable t) {
            DiceGameMod.LOGGER.warn("[星斗场] 加载 CA 分镜 cinematics/ca.json 失败", t);
            return null;
        }
    }

    public float totalSeconds() {
        return totalSeconds;
    }

    public float mainDamageSeconds() {
        return mainDamageSeconds;
    }

    public float flowSeconds() {
        return flowSeconds;
    }

    public List<Shot> shots() {
        return shots;
    }

    /**
     * 按连续时间 {@code t}（秒）采样当前镜头（镜间严格硬切，仅 S08 镜内做平滑线性推拉）。
     */
    public CameraSample sampleCamera(float t) {
        float tc = Math.max(0f, Math.min(totalSeconds, t));
        Shot chosen = shots.get(shots.size() - 1);
        for (int i = 0; i < shots.size(); i++) {
            Shot sh = shots.get(i);
            float nextStart = (i + 1 < shots.size()) ? shots.get(i + 1).startSec() : (totalSeconds + 1f);
            if (tc < nextStart - 1e-4f) {
                chosen = sh;
                break;
            }
        }
        float span = Math.max(1e-4f, chosen.endSec() - chosen.startSec());
        float u = Math.max(0f, Math.min(1f, (tc - chosen.startSec()) / span));
        return new CameraSample(
                chosen.id(),
                lerp(chosen.startEye()[0], chosen.endEye()[0], u),
                lerp(chosen.startEye()[1], chosen.endEye()[1], u),
                lerp(chosen.startEye()[2], chosen.endEye()[2], u),
                lerp(chosen.startRot()[0], chosen.endRot()[0], u),
                lerp(chosen.startRot()[1], chosen.endRot()[1], u),
                lerp(chosen.startRot()[2], chosen.endRot()[2], u),
                lerp(chosen.startFov(), chosen.endFov(), u),
                chosen.letterbox(),
                chosen.filter(),
                chosen.hideDefender()
        );
    }

    /**
     * 判断当前镜头是否启用全屏黑白电影滤镜：
     * 从 S08（3.90s 电影黑边切入·水墨搭桥对峙）起全程黑白，
     * 直至三段扯喉最后一段 S15（9.96s）结束，切入 S16（9.98s）恢复全彩。
     */
    public static boolean isMonochromeShot(@Nullable CameraSample cam) {
        return cam != null && cam.letterbox();
    }

    /**
     * 判断当前帧是否处于结尾最后一段扯喉终爆的高反差黑白窗口（S15 且到达主伤害节点 9.18s 起），
     * 用更凌厉的高对比浓墨水墨切换取代原结尾闪红效果。
     */
    public boolean isMonochromePeak(float elapsedSec, @Nullable CameraSample cam) {
        if (!isMonochromeShot(cam)) {
            return false;
        }
        return "cinema_flash_peak2_ink".equals(cam.filter())
                && elapsedSec >= mainDamageSeconds - 0.01f;
    }

    /** 采样非人形守方在时刻 {@code t} 的 BB 空间位移与姿态（像素与度；大跨度切镜不插值）。 */
    public DefBodySample sampleDefBody(float t) {
        if (defBodyTrack.length == 0) {
            return new DefBodySample(-14f, 0f, 0f, 0f, 0f, 0f);
        }
        float tc = Math.max(0f, Math.min(totalSeconds, t));
        int lo = 0;
        int hi = defBodyTrack.length - 1;
        if (tc <= defBodyTrack[0][0]) {
            float[] r = defBodyTrack[0];
            return new DefBodySample(r[1], r[2], r[3], r[4], r[5], r[6]);
        }
        if (tc >= defBodyTrack[hi][0]) {
            float[] r = defBodyTrack[hi];
            return new DefBodySample(r[1], r[2], r[3], r[4], r[5], r[6]);
        }
        while (lo + 1 < hi) {
            int mid = (lo + hi) >>> 1;
            if (defBodyTrack[mid][0] <= tc) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        float[] a = defBodyTrack[lo];
        float[] b = defBodyTrack[hi];
        // 硬切重播点（如 S14a->S14b / S15->S16）若瞬移 > 5px 或旋角 > 45°，直接阶跃防残影
        float dp = Math.abs(b[1] - a[1]) + Math.abs(b[2] - a[2]) + Math.abs(b[3] - a[3]);
        float dr = Math.abs(b[4] - a[4]) + Math.abs(b[5] - a[5]) + Math.abs(b[6] - a[6]);
        if (dp > 5f || dr > 45f) {
            return new DefBodySample(a[1], a[2], a[3], a[4], a[5], a[6]);
        }
        float u = (tc - a[0]) / Math.max(1e-5f, b[0] - a[0]);
        return new DefBodySample(
                lerp(a[1], b[1], u), lerp(a[2], b[2], u), lerp(a[3], b[3], u),
                lerp(a[4], b[4], u), lerp(a[5], b[5], u), lerp(a[6], b[6], u)
        );
    }

    /**
     * 绘制 CA 电影级 2D 后期层：滤镜色罩、暗角、电影上下黑边、亮峰 1/2 冲击闪白与打击星芒粒子。
     * 必须在 3D 舞台恢复 2D 正交投影之后调用。
     */
    public void drawCinematicOverlay(GuiGraphics g, int w, int h, float elapsedSec, CameraSample cam) {
        if (w <= 0 || h <= 0) {
            return;
        }
        // 1. 镜头氛围色罩 + 四周电影暗角
        int washColor = 0;
        int vigAlpha = 0;
        int vigRgb = 0x000000;
        switch (cam.filter()) {
            case "warm_red_dark" -> {
                washColor = 0x26480C08;
                vigAlpha = 0x98;
                vigRgb = 0x160402;
            }
            case "dark_impact" -> {
                washColor = 0x22381208;
                vigAlpha = 0x84;
                vigRgb = 0x120502;
            }
            case "dark_orange_floor" -> {
                washColor = 0x24421A06;
                vigAlpha = 0x7A;
                vigRgb = 0x180802;
            }
            case "normal_night" -> {
                washColor = 0x1E0A1022;
                vigAlpha = 0x62;
                vigRgb = 0x060812;
            }
            case "cinema_cold_smoke" -> {
                washColor = 0x28101A24;
                vigAlpha = 0x8A;
                vigRgb = 0x060A10;
            }
            case "cinema_ink_smoke" -> {
                // S08–S10b / S14a 轻量电影黑白段：极轻暗罩与柔和暗角，保持画面通透清晰
                washColor = 0x0A080808;
                vigAlpha = 0x52;
                vigRgb = 0x000000;
            }
            case "cinema_topdown" -> {
                // S11 / S14b 黑白高空俯拍段：轻度暗角
                washColor = 0x08080808;
                vigAlpha = 0x48;
                vigRgb = 0x000000;
            }
            case "cinema_dark_tension" -> {
                // S12 扣喉凝视蓄力：略微收暗突出紧张感，避免糊黑
                washColor = 0x14060606;
                vigAlpha = 0x6A;
                vigRgb = 0x000000;
            }
            case "cinema_flash_peak1" -> {
                // S13 亮峰 1 震喉：轻墨灰暗角，无色偏
                washColor = 0x0A080808;
                vigAlpha = 0x56;
                vigRgb = 0x000000;
            }
            case "cinema_flash_peak2_ink" -> {
                // S15 亮峰 2 终爆扯喉：彻底去除原紫红罩与暗红暗角，保持清晰轻墨质感
                washColor = 0x10060606;
                vigAlpha = 0x66;
                vigRgb = 0x000000;
            }
            default -> {
                // normal_bright (S02 / S16): 保持清晰明亮原色，仅极轻暗角
                washColor = 0;
                vigAlpha = 0x26;
                vigRgb = 0x000000;
            }
        }
        if (washColor != 0) {
            g.fill(0, 0, w, h, washColor);
        }
        if (vigAlpha > 0) {
            int bandH = Math.max(12, Math.round(h * 0.16f));
            int topCol = (vigAlpha << 24) | vigRgb;
            int zeroCol = vigRgb;
            g.fillGradient(0, 0, w, bandH, topCol, zeroCol);
            g.fillGradient(0, h - bandH, w, h, zeroCol, topCol);
        }

        // 2. 打击瞬时微闪与 S16 落地尘（已移除 8.26s / 9.18s 两颗 2D 星星贴图，由 3D 命中点光效与光影 Bloom 接管）
        drawBurstFlash(g, w, h, elapsedSec, 8.26f, 0.18f, 0xFFFFFFFF, 0.22f, false);
        drawBurstFlash(g, w, h, elapsedSec, 9.18f, 0.24f, 0xFFFFFFFF, 0.30f, false);
        drawBurstFlash(g, w, h, elapsedSec, 1.62f, 0.12f, 0xFFFFC866, 0.18f, false);
        drawBurstFlash(g, w, h, elapsedSec, 5.00f, 0.12f, 0xFFE8E8E8, 0.16f, false);
        drawBurstFlash(g, w, h, elapsedSec, 6.08f, 0.14f, 0xFFF2F2F2, 0.20f, false);
        drawGroundDust(g, w, h, elapsedSec, 10.54f, 0.32f);
        // 3. 电影宽银幕上下黑边（S08 3.90s 平滑滑入 → S15 9.96s 平滑退场，高度 11%）
        float lb = computeLetterboxFraction(elapsedSec);
        if (lb > 0.005f) {
            int barH = Math.max(1, Math.round(h * 0.112f * lb));
            g.fill(0, 0, w, barH, 0xFF000000);
            g.fill(0, h - barH, w, h, 0xFF000000);
        }
    }

    private static float computeLetterboxFraction(float t) {
        if (t < 3.86f || t > 10.14f) {
            return 0f;
        }
        if (t < 4.04f) {
            float u = (t - 3.86f) / 0.18f;
            return u * u * (3f - 2f * u);
        }
        if (t <= 9.96f) {
            return 1f;
        }
        float u = 1f - Math.min(1f, (t - 9.96f) / 0.18f);
        return u * u * (3f - 2f * u);
    }

    private static void drawBurstFlash(GuiGraphics g, int w, int h, float t,
                                       float peakT, float dur, int rgb, float maxAlpha, boolean rays) {
        float dt = t - peakT;
        if (dt < 0f || dt >= dur) {
            return;
        }
        float k = dt / dur;
        float inv = 1f - k;
        float alpha = maxAlpha * inv * inv;
        int aByte = Math.max(0, Math.min(255, Math.round(alpha * 255f)));
        if (aByte > 2) {
            g.fill(0, 0, w, h, (aByte << 24) | (rgb & 0x00FFFFFF));
        }
        if (rays) {
            float cx = w * 0.5f;
            float cy = h * 0.46f;
            float size = Math.min(w, h) * (0.28f + 0.95f * k);
            float r = ((rgb >> 16) & 0xFF) / 255f;
            float gr = ((rgb >> 8) & 0xFF) / 255f;
            float b = (rgb & 0xFF) / 255f;
            PoseStack p = g.pose();
            p.pushPose();
            p.translate(cx, cy, 0f);
            p.mulPose(Axis.ZP.rotationDegrees(k * 75f));
            float sc = size / 320f;
            p.scale(sc, sc, 1f);
            g.setColor(r, gr, b, Math.min(1f, alpha * 1.1f));
            g.blit(T_STAR, -160, -160, 0f, 0f, 320, 320, 320, 320);
            g.setColor(1f, 1f, 1f, 1f);
            p.popPose();
        }
    }

    private static void drawGroundDust(GuiGraphics g, int w, int h, float t, float startT, float dur) {
        float dt = t - startT;
        if (dt < 0f || dt >= dur) {
            return;
        }
        float k = dt / dur;
        float alpha = 0.65f * (1f - k);
        float baseX = w * 0.68f;
        float baseY = h * 0.75f;
        for (int i = 0; i < 8; i++) {
            float side = (i % 2 == 0) ? -1f : 1f;
            float spread = (0.18f + 0.14f * (i / 2)) * Math.min(w, h) * k;
            float px = baseX + side * spread;
            float py = baseY - (14f + 8f * (i % 3)) * (float) Math.sin(k * Math.PI);
            float sz = (10f + 6f * (i % 3)) * (1f - 0.35f * k);
            g.setColor(0.88f, 0.85f, 0.78f, alpha);
            g.blit(T_STAR, Math.round(px - sz / 2f), Math.round(py - sz / 2f),
                    0f, 0f, Math.round(sz), Math.round(sz), Math.round(sz), Math.round(sz));
        }
        g.setColor(1f, 1f, 1f, 1f);
    }

    private static float lerp(float a, float b, float u) {
        return a + (b - a) * u;
    }

    private static float getFloat(JsonObject obj, String key, float def) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsFloat() : def;
    }

    private static boolean getBool(JsonObject obj, String key, boolean def) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsBoolean() : def;
    }

    private static String getString(JsonObject obj, String key, String def) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsString() : def;
    }

    private static float[] getVec3(JsonObject obj, String key) {
        float[] out = new float[3];
        if (obj.has(key) && obj.get(key).isJsonArray()) {
            JsonArray arr = obj.getAsJsonArray(key);
            for (int i = 0; i < 3 && i < arr.size(); i++) {
                out[i] = arr.get(i).getAsFloat();
            }
        }
        return out;
    }
}
