package com.besson.dice_game.chip;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;

/**
 * 筹码文案的颜色标记解析（用户 m04442：文案里想用不同颜色）。
 *
 * <p>支持两种写法，可以混用：</p>
 * <ul>
 *   <li>原版 § 代码：{@code §c红 §a绿 §6金 §l粗 §o斜 §r重置}（颜色/格式都支持）</li>
 *   <li>十六进制：{@code {#FF5555}这一段是任意颜色{/}}，{@code {/}} 回到默认色</li>
 * </ul>
 *
 * <p>默认底色为灰色（与原筹码说明一致），所以不写标记时观感不变。</p>
 */
public final class ChipText {

    private ChipText() {
    }

    public static MutableComponent parse(String raw) {
        return parse(raw, ChatFormatting.GRAY);
    }

    /** 取客户端语言里的一条文本（找不到就原样返回，便于发现漏翻的 key）。 */
    public static String resolve(String key) {
        if (key == null || key.isEmpty()) {
            return "";
        }
        return net.minecraft.locale.Language.getInstance().getOrDefault(key);
    }

    /** 能力配置和筹码店共用的展示名，配置与存档仍使用原有键。 */
    public static String systemName(ChipSystem system) {
        return resolve(switch (system) {
            case MARK -> "advancements.dice_game.mark.title";
            case HEAL -> "advancements.dice_game.healing_layer.title";
            case BOUNTY -> "advancements.dice_game.bounty_layer.title";
            case TECH -> "advancements.dice_game.energy.title";
            case BLOCK -> "gui.dice_game.assembly.system.block";
            case GENERAL -> "gui.dice_game.assembly.system.general";
            case NONE -> "gui.dice_game.assembly.system.none";
        });
    }

    /** 体系词 → 体系色（用户 m04649：文案里的「赏金」要是金黄色这类）。 */
    private static final String[][] SYSTEM_WORDS = {
            {"方块值", "3AF24C"},
            {"赏金", "FFC800"},
            {"疗愈", "0EB6BB"},
            {"标记", "FF0000"},
            {"充能", "CFD8E3"},
    };

    /**
     * 把文案里的体系词包上对应的十六进制色标；文案里已经手写了 {@code {#...}} 的则原样不动，
     * 避免和作者的着色打架。
     */
    public static String colorSystems(String raw) {
        if (raw == null || raw.isEmpty() || raw.contains("{#")) {
            return raw;
        }
        StringBuilder sb = new StringBuilder(raw.length() + 32);
        int i = 0;
        while (i < raw.length()) {
            String hit = null;
            String color = null;
            for (String[] w : SYSTEM_WORDS) {
                if (raw.startsWith(w[0], i)) {
                    hit = w[0];
                    color = w[1];
                    break;
                }
            }
            if (hit != null) {
                sb.append("{#").append(color).append('}').append(hit).append("{/}");
                i += hit.length();
            } else {
                sb.append(raw.charAt(i));
                i++;
            }
        }
        return sb.toString();
    }

    /** 去掉所有颜色标记，给只能画单色的界面用。 */
    public static String strip(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < raw.length()) {
            char c = raw.charAt(i);
            if (c == '\u00a7' && i + 1 < raw.length()) {
                i += 2;
                continue;
            }
            if (c == '{') {
                if (raw.startsWith("{/}", i)) {
                    i += 3;
                    continue;
                }
                if (i + 8 < raw.length() && raw.charAt(i + 1) == '#') {
                    i += 9;
                    continue;
                }
            }
            sb.append(c);
            i++;
        }
        return sb.toString();
    }

    public static MutableComponent parse(String raw, ChatFormatting base) {
        MutableComponent out = Component.empty();
        if (raw == null || raw.isEmpty()) {
            return out;
        }
        Style style = Style.EMPTY.applyFormat(base);
        StringBuilder buf = new StringBuilder();
        int i = 0;
        while (i < raw.length()) {
            char c = raw.charAt(i);
            // {#RRGGBB} 或 {/}
            if (c == '{') {
                if (raw.startsWith("{/}", i)) {
                    flush(out, buf, style);
                    style = Style.EMPTY.applyFormat(base);
                    i += 3;
                    continue;
                }
                if (i + 8 < raw.length() && raw.charAt(i + 1) == '#') {
                    String hex = raw.substring(i + 2, i + 8);
                    Integer rgb = parseHex(hex);
                    if (rgb != null) {
                        flush(out, buf, style);
                        style = Style.EMPTY.applyFormat(base).withColor(TextColor.fromRgb(rgb));
                        i += 9;
                        continue;
                    }
                }
            }
            // § 代码
            if (c == '\u00a7' && i + 1 < raw.length()) {
                ChatFormatting fmt = ChatFormatting.getByCode(raw.charAt(i + 1));
                if (fmt != null) {
                    flush(out, buf, style);
                    style = fmt == ChatFormatting.RESET
                            ? Style.EMPTY.applyFormat(base)
                            : style.applyFormat(fmt);
                    i += 2;
                    continue;
                }
            }
            buf.append(c);
            i++;
        }
        flush(out, buf, style);
        return out;
    }

    private static void flush(MutableComponent out, StringBuilder buf, Style style) {
        if (buf.length() > 0) {
            out.append(Component.literal(buf.toString()).setStyle(style));
            buf.setLength(0);
        }
    }

    private static Integer parseHex(String hex) {
        try {
            return Integer.parseInt(hex, 16) & 0xFFFFFF;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
