package com.besson.dice_game.client.target;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import net.neoforged.fml.loading.FMLPaths;

/**
 * 选择器偏好：<b>每个来源各自一份</b>配置，存 {@code config/dice_game/target_views.txt}。
 *
 * <p>来源（{@code key}）有两种：</p>
 * <ul>
 *   <li>{@code card:&lt;效果牌 id&gt;}：某一张效果牌用哪个视图；</li>
 *   <li>{@code role:&lt;charId&gt;}：某个角色的技能用哪个视图。</li>
 * </ul>
 *
 * <p>★ 2026-11 视图合并：原来的「平面图」与「玩家列表」已经合并成同一个界面
 * （列表在上、平面图在下，同时显示、双向联动），所以现在只剩两种分类：
 * <b>视线</b>（{@link #VIEW_GAZE}）与<b>平面</b>（{@link #VIEW_COMBINED}）。
 * 旧配置里的 {@code 1}（平面图）与 {@code 2}（列表）在读取时都会平滑映射为平面，
 * 客户端只会看到「平面」这一项，不会出现「全关之后什么都不弹」。</p>
 *
 * <p>为什么放客户端单独存：这是纯界面偏好，不同玩家不一样，走服务端配置或
 * {@code CommonConfig} 都不合适（会变成服务器说了算）。</p>
 */
public final class TargetConfig {

    /** 视线跟随（准星对准即选中，无界面） */
    public static final int VIEW_GAZE = 0;
    /** 平面：平面图 + 列表同屏（旧「平面图」与「玩家列表」合并到这里） */
    public static final int VIEW_COMBINED = 1;
    /** @deprecated 旧「平面图」视图号，已并入 {@link #VIEW_COMBINED}，仅为兼容旧调用点保留 */
    @Deprecated
    public static final int VIEW_MAP = VIEW_COMBINED;
    /** @deprecated 旧「玩家列表」视图号，已并入 {@link #VIEW_COMBINED}，仅为兼容旧调用点保留 */
    @Deprecated
    public static final int VIEW_LIST = VIEW_COMBINED;

    /** 默认来源键（老版本 {@code target_view.txt} 迁过来的那一份） */
    public static final String DEFAULT_KEY = "";

    private static final int BIT_GAZE = 1;
    private static final int BIT_COMBINED = 1 << 1;
    /** 旧版「列表」位（bit2）：读到就平滑映射成 {@link #BIT_COMBINED} */
    private static final int LEGACY_BIT_LIST = 1 << 2;
    /** 全部合法位 */
    private static final int MASK_ALL = BIT_GAZE | BIT_COMBINED;

    /** key → 位掩码 */
    private static final Map<String, Integer> MASKS = new LinkedHashMap<>();
    private static boolean loaded;

    private TargetConfig() {
    }

    private static Path file() {
        return FMLPaths.CONFIGDIR.get().resolve("dice_game").resolve("target_views.txt");
    }

    private static Path legacyFile() {
        return FMLPaths.CONFIGDIR.get().resolve("dice_game").resolve("target_view.txt");
    }

    // ------------------------------------------------------------------ 位掩码

    public static int bit(int view) {
        return clamp(view) == VIEW_GAZE ? BIT_GAZE : BIT_COMBINED;
    }

    /**
     * 旧掩码平滑迁移：bit0（视线）保留；bit1（旧平面图）与 bit2（旧列表）统一折成「平面」。
     *
     * <p>所以读旧配置文件的 {@code 1}（平面图）或 {@code 2}（玩家列表）都会落到平面上，
     * 不会出现「读取后既不是平面图也不是列表」的空档。</p>
     */
    private static int normalizeMask(int raw) {
        int m = 0;
        if ((raw & BIT_GAZE) != 0) {
            m |= BIT_GAZE;
        }
        if ((raw & (BIT_COMBINED | LEGACY_BIT_LIST)) != 0) {
            m |= BIT_COMBINED;
        }
        return m & MASK_ALL;
    }

    /** 某来源当前允许的视图集合（已迁移为合并后的两位） */
    public static int mask(String key) {
        load();
        int m = normalizeMask(MASKS.getOrDefault(normalize(key), 0));
        if (m != 0) {
            return m;
        }
        // 该来源没配过：沿用默认来源；默认也没有就只留平面
        int dm = normalizeMask(MASKS.getOrDefault(DEFAULT_KEY, 0));
        return dm == 0 ? BIT_COMBINED : dm;
    }

    public static boolean allows(String key, int view) {
        return (mask(key) & bit(view)) != 0;
    }

    public static void setMask(String key, int m) {
        load();
        int v = normalizeMask(m);
        if (v == 0) {
            v = BIT_COMBINED;   // 至少留一个，否则这个来源会永远没有界面
        }
        MASKS.put(normalize(key), v);
        save();
    }

    /**
     * 单选：把该来源的视图设成指定的那一个（现在只有「视线 / 综合」两项）。
     *
     * <p>点当前已选的那个不会取消——总得有一个视图可用。</p>
     */
    public static void select(String key, int view) {
        setMask(key, bit(view));
    }

    // ------------------------------------------------------------------ 生效视图

    /** 该来源实际生效的视图：允许视线就用视线，否则一律用平面（平面图 + 列表同屏） */
    public static int effectiveView(String key) {
        int m = mask(key);
        return (m & BIT_GAZE) != 0 ? VIEW_GAZE : VIEW_COMBINED;
    }

    /** 默认来源的生效视图（旧调用点用） */
    public static int effectiveView() {
        return effectiveView(DEFAULT_KEY);
    }

    /** 该视图是否已经实装（两种都可用；留着这个入口是为了以后加新视图时能先隐藏） */
    public static boolean available(int v) {
        return v == VIEW_GAZE || v == VIEW_COMBINED;
    }

    public static String name(int v) {
        return clamp(v) == VIEW_GAZE ? "视线" : "平面";
    }

    /** 两种视图的顺序列表（配置界面按这个顺序画列） */
    public static int[] views() {
        return new int[] { VIEW_GAZE, VIEW_COMBINED };
    }

    // ------------------------------------------------------------------ 来源键
    //
    // P1-A：来源键的格式是 "card:<完整卡牌 id>" / "role:<charId>"。
    // 完整卡牌 id 自带一个 ':'（"dice_game:attack_mid"），所以 cardKey 的结果
    // 里会出现两个冒号："card:dice_game:attack_mid"。
    //
    // 这【不影响】任何解析逻辑，因为：
    //   · 判「是不是角色来源」用的是 startsWith("role:")，与 card 键无交集；
    //   · 键只作为 Map 的字符串键整体比较（写进 target_views.txt 再读回来），不切分。
    // 用完整 id 而不是裸 path 是必要的：附属卡可能与内置卡同 path，
    // 用裸 path 会让两张牌的视图配置互相覆盖。

    public static String cardKey(String cardId) {
        return "card:" + (cardId == null ? "" : cardId);
    }

    public static String roleKey(int charId) {
        return "role:" + charId;
    }

    /** 空来源统一兜底到默认来源 */
    public static String normalize(String source) {
        return source == null ? DEFAULT_KEY : source;
    }

    private static int clamp(int v) {
        return (v < VIEW_GAZE || v > VIEW_COMBINED) ? VIEW_COMBINED : v;
    }

    // ------------------------------------------------------------------ 读写

    private static void load() {
        if (loaded) {
            return;
        }
        loaded = true;
        try {
            Path p = file();
            if (Files.isRegularFile(p)) {
                for (String line : Files.readAllLines(p, StandardCharsets.UTF_8)) {
                    String s = line.trim();
                    if (s.isEmpty() || s.startsWith("#")) {
                        continue;
                    }
                    int eq = s.indexOf('=');
                    if (eq <= 0) {
                        continue;
                    }
                    String k = s.substring(0, eq).trim();
                    // 旧配置里的 bit1（平面图）/ bit2（列表）在这里一起折成平面
                    int m = normalizeMask(Integer.parseInt(s.substring(eq + 1).trim()));
                    if (m != 0) {
                        MASKS.put(k, m);
                    }
                }
            }
            migrateLegacy();
        } catch (Exception ignored) {
            // 文件损坏/被手改成乱七八糟的值，直接用默认（只留平面），不给玩家报错
            MASKS.clear();
        }
    }

    /** 老版本只有全局一个整数：把它当成「默认来源」的掩码 */
    private static void migrateLegacy() {
        if (MASKS.containsKey(DEFAULT_KEY)) {
            return;
        }
        try {
            Path old = legacyFile();
            if (Files.isRegularFile(old)) {
                int v = clamp(Integer.parseInt(Files.readString(old, StandardCharsets.UTF_8).trim()));
                MASKS.put(DEFAULT_KEY, bit(v));
            }
        } catch (Exception ignored) {
            // 老文件读不出来就算了
        }
    }

    private static void save() {
        try {
            Path p = file();
            Files.createDirectories(p.getParent());
            StringBuilder sb = new StringBuilder();
            sb.append("# 骰子游戏 · 选择器视图配置（key=mask，bit0 视线 / bit1 平面；旧 bit2 列表读入时并入 bit1）\n");
            for (Map.Entry<String, Integer> e : MASKS.entrySet()) {
                sb.append(e.getKey()).append('=').append(e.getValue()).append('\n');
            }
            Files.writeString(p, sb.toString(), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            // 存不下就只在本次会话生效
        }
    }
}
