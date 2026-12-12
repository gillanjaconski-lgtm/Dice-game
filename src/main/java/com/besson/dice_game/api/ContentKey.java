package com.besson.dice_game.api;

import java.util.Objects;

import net.minecraft.resources.ResourceLocation;

/**
 * 内容键：{@link ResourceLocation} 的包装，带命名空间/路径校验。
 *
 * <p><b>为什么需要这一层</b>：卡牌 id 会进网络包（{@code ShopOpenPayload} 用
 * {@code ':'} 和 {@code '|'} 做字段分隔符）。如果附属模组把 {@code ':'}、{@code '|'}
 * 或空白塞进 id，包解析会错位、客户端拿到的是半截 id。校验放在<b>注册那一刻</b>，
 * 比运行时莫名其妙解析失败好排查得多。</p>
 *
 * <p><b>铁律 3</b>：本包只依赖 Minecraft / NeoForge，不 import 任何内部包。</p>
 */
public record ContentKey(ResourceLocation id) {

    /** 网络包分隔符，禁止出现在 path 里（见类注释）。 */
    private static final String FORBIDDEN_IN_PATH = ":|";

    public ContentKey {
        Objects.requireNonNull(id, "id");
        requireValidNamespace(id.getNamespace());
        requireValidPath(id.getPath());
    }

    /** 用 {@code namespace:path} 字符串构造。 */
    public static ContentKey parse(String value) {
        return new ContentKey(ResourceLocation.parse(value));
    }

    /** 用命名空间 + 路径构造（与 {@code ResourceLocation.fromNamespaceAndPath} 等价）。 */
    public static ContentKey of(String namespace, String path) {
        return new ContentKey(ResourceLocation.fromNamespaceAndPath(namespace, path));
    }

    public String namespace() {
        return id.getNamespace();
    }

    public String path() {
        return id.getPath();
    }

    @Override
    public String toString() {
        return id.toString();
    }

    // ------------------------------------------------------------------ 校验

    /**
     * 命名空间：小写字母 / 数字 / {@code _ - .}，2~64 字符。
     *
     * <p>规则与原版 {@code ResourceLocation} 一致，这里只是提前给出可读的报错。</p>
     */
    private static void requireValidNamespace(String ns) {
        if (ns.length() < 2 || ns.length() > 64) {
            throw new IllegalArgumentException("命名空间长度必须 2~64：" + ns);
        }
        for (int i = 0; i < ns.length(); i++) {
            char c = ns.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '-' || c == '.';
            if (!ok) {
                throw new IllegalArgumentException(
                        "命名空间只能用小写字母/数字/_/-/.：" + ns + "（非法字符 '" + c + "'）");
            }
        }
    }

    /**
     * 路径：小写字母 / 数字 / {@code _ - . /}，1~128 字符，且不含 {@code ':'} {@code '|'}。
     *
     * <p>{@code ':'} 被 {@code ResourceLocation} 本身当分隔符吃掉了，能出现在这里的
     * 只有 {@code '|'}，但两个都拦——宁可注册期报错，也不要网络包解析错位。</p>
     */
    private static void requireValidPath(String path) {
        if (path.isEmpty() || path.length() > 128) {
            throw new IllegalArgumentException("路径长度必须 1~128：" + path);
        }
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (FORBIDDEN_IN_PATH.indexOf(c) >= 0) {
                throw new IllegalArgumentException(
                        "路径不能包含网络分隔符 ':' 或 '|'：" + path);
            }
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '-' || c == '.' || c == '/';
            if (!ok) {
                throw new IllegalArgumentException(
                        "路径只能用小写字母/数字/_/-/./ ：" + path + "（非法字符 '" + c + "'）");
            }
        }
    }
}
