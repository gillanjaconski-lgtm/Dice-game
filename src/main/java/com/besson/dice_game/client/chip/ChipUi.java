package com.besson.dice_game.client.chip;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

/**
 * 筹码装配 / 角色属性界面的布局常量与绘制小工具。
 *
 * <p>数值必须与 {@code textures/gui/chip/assembly.png} 以及
 * {@code 工具/review/gen_chip_panel_v3.py} 保持一致。</p>
 */
public final class ChipUi {

    public static final int W = 344;
    public static final int H = 220;

    /** 7 个槽位（筹码格 / 骰点格共用）。 */
    public static final int SLOT_X = 28;
    public static final int SLOT_Y = 28;
    public static final int SLOT_N = 7;
    public static final int CELL = 18;

    public static final int ARROW_L_X = 8;
    public static final int ARROW_R_X = 166;
    public static final int ARROW_Y = 28;

    /** 充能条（筹码 = 剩余点数，角色 = 升级经验）。 */
    public static final int BAR_X = 28;
    public static final int BAR_Y = 48;
    public static final int BAR_W = 124;
    public static final int BAR_H = 8;
    public static final int BAR_TEXT_X = 158;

    /** 右上角金币，以及紧贴筹码栏右侧的页码。 */
    public static final int COIN_ICON_X = 292;
    public static final int COIN_ICON_Y = 5;
    public static final int COIN_RIGHT = 336;
    public static final int PAGE_X = 190;
    public static final int PAGE_Y = 31;

    /** 选中筹码的标题行（体系图标 + 名字）。 */
    public static final int HEAD_X = 28;
    public static final int HEAD_Y = 62;

    /** 说明框。 */
    public static final int INFO_X = 8;
    public static final int INFO_Y = 78;
    public static final int INFO_W = 328;
    public static final int INFO_H = 48;
    public static final int INFO_PAD = 6;

    /** 背包 3 行 + 快捷栏 1 行。 */
    public static final int INV_X = 8;
    public static final int INV_Y = 132;
    public static final int HOT_Y = INV_Y + 3 * CELL;
    public static final int INV_COLS = 9;

    /** 两个操作按钮：A = 装备 / 升级，B = 卸下 / 突破。 */
    public static final int BTN_A_X = 176;
    public static final int BTN_A_Y = 132;
    public static final int BTN_B_X = 176;
    public static final int BTN_B_Y = 160;
    public static final int BTN_W = 72;
    public static final int BTN_H = 24;

    /** 右下角「技能卡」按钮。 */
    /** 角色页「装备 / 卸下」按钮 */
    public static final int EQUIP_X = 176;
    public static final int EQUIP_Y = 188;
    public static final int EQUIP_W = 72;
    public static final int EQUIP_H = 22;

    public static final int CARD_X = 256;
    public static final int CARD_Y = 132;
    public static final int CARD_W = 80;
    public static final int CARD_H = 70;

    private ChipUi() {
    }

    public static ResourceLocation tex(String path) {
        return ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "textures/gui/chip/" + path);
    }

    /** 筹码「消耗点数」用的圆点贴图（8×8 白色实心圆，运行时按体系色 tint）。 */
    public static final ResourceLocation DOT = tex("dot.png");

    /**
     * 画 {@code count} 个「体系色圆点」代表筹码消耗点数（用户 2026-11-21 反馈⑤）。
     *
     * <p>把原来标题行里的「标记 · 3」这种「体系名 + 数字」压缩成视觉符号：
     * 体系名由圆点<b>颜色</b>表达（标记=红、疗愈=青、赏金=金、方块=绿、能源=紫、通用=灰），
     * 点数由圆点<b>个数</b>表达。信息量不变，占位从几十像素降到 {@code count×8}。</p>
     *
     * @param argb 体系色（{@code ChipSystem.color()}）；白圆贴图由 {@code setShaderColor} 上色
     */
    public static void dots(GuiGraphics g, int x, int y, int count, int argb, int size) {
        if (count <= 0) {
            return;
        }
        float r = ((argb >> 16) & 0xFF) / 255f;
        float gg = ((argb >> 8) & 0xFF) / 255f;
        float b = (argb & 0xFF) / 255f;
        com.mojang.blaze3d.systems.RenderSystem.setShaderColor(r, gg, b, 1f);
        for (int i = 0; i < count; i++) {
            g.blit(DOT, x + i * (size + 1), y, size, size, 0f, 0f, 8, 8, 8, 8);
        }
        com.mojang.blaze3d.systems.RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
    }

    /** {@link #dots} 画出来占的总宽度（含间距），供后续元素定位。 */
    public static int dotsWidth(int count, int size) {
        return count <= 0 ? 0 : count * size + (count - 1);
    }

    /**
     * 金币缩写：1 万以下原样，1 万~1 亿用「万」，1 亿以上用「亿」，最多一位小数。
     */
    public static String formatCoins(int coins) {
        if (coins < 10_000) {
            return String.valueOf(coins);
        }
        if (coins < 100_000_000) {
            return trim(coins / 10_000.0) + "万";
        }
        return trim(coins / 100_000_000.0) + "亿";
    }

    private static String trim(double value) {
        String s = String.format(java.util.Locale.ROOT, "%.1f", value);
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }
}
