package com.besson.dice_game.chip;

import javax.annotation.Nullable;

/**
 * 筹码体系。
 *
 * <p>体系名按《遗物对应效果》定稿：标记 / 疗愈 / 赏金 / 方块 / 能源 / 通用。
 * 通用系（{@link #GENERAL}）不受「同时只能装配两个体系」的限制。
 */
public enum ChipSystem {
    MARK("标记", 0xFF0000, "system_mark", "mark"),
    HEAL("疗愈", 0x0EB6BB, "system_heal", "heal"),
    BOUNTY("赏金", 0xFFC800, "system_bounty", "bounty"),
    BLOCK("方块", 0x3AF24C, "system_block", "block"),
    TECH("充能", 0xCFD8E3, "system_tech", "tech"),
    GENERAL("通用", 0x9E9E9E, null, "general"),
    NONE("无体系", 0xFFFFFF, null, "none");

    private final String label;
    private final int color;
    @Nullable
    private final String icon;
    /** 配置文件里用的 key（小写 ASCII，与 {@code Skills.Level#easier} 对应）。 */
    private final String configKey;

    ChipSystem(String label, int color, @Nullable String icon, String configKey) {
        this.label = label;
        this.color = color;
        this.icon = icon;
        this.configKey = configKey;
    }

    public String label() {
        return label;
    }

    /**
     * 配置文件里的体系 key（{@code "mark"} / {@code "heal"} / {@code "bounty"} /
     * {@code "block"} / {@code "tech"} / {@code "general"} / {@code "none"}）。
     *
     * <p>skills.json 里 {@code easier} 存的是这个 key，<b>不是</b> {@link #label()} 的中文。
     * 任何「按名字匹配体系」的地方都必须用本方法——拿 {@code label()} 去对英文 key
     * 永远 false（旧 {@code ChipShopManager} 的 easier 匹配就是这么失效的）。</p>
     */
    public String configKey() {
        return configKey;
    }

    /**
     * 按配置 key 找体系（大小写不敏感、允许空白），找不到返回 {@code null}。
     *
     * <p>空串 / null / 未知 key 一律返回 {@code null}，调用方据此走「无偏爱」分支。</p>
     */
    @Nullable
    public static ChipSystem byConfigKey(@Nullable String key) {
        if (key == null) {
            return null;
        }
        String k = key.trim();
        if (k.isEmpty()) {
            return null;
        }
        for (ChipSystem sys : values()) {
            if (sys.configKey.equalsIgnoreCase(k)) {
                return sys;
            }
        }
        return null;
    }

    /** RGB 颜色（用于 tooltip 与 UI）。 */
    public int color() {
        return color;
    }

    /** 体系图标文件名（不含扩展名），null = 暂无图标。 */
    @Nullable
    public String iconName() {
        return icon;
    }

    /** 是否有体系图标（通用 / 无体系没有）。 */
    public boolean hasIcon() {
        return icon != null;
    }

    /** 是否占用「体系名额」（通用 / 无体系不占）。 */
    public boolean restricted() {
        return this != GENERAL && this != NONE;
    }
}
