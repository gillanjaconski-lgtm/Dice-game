package com.besson.dice_game.client.render;

import com.besson.dice_game.DiceGameMod;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

/** Shared production amount styling for shop balances and the coin notification HUD. */
public final class CoinAmountRenderer {
    public static final ResourceLocation COIN_TEXTURE = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "textures/gui/shop/coin.png");
    public static final float FONT_SCALE = 1.35f;
    public static final int ICON_SIZE = 16;
    public static final int TEXT_COLOR = 0xFFFFD359;
    public static final int OUTLINE_COLOR = 0xFF090914;
    private static final int ICON_GAP = 5;
    private static final int TEXT_PRICE = 0xFFF5C02E;
    private static final int TEXT_MUTED = 0xFF9AA3B8;
    private static final int TEXT_STRIKE = 0xFFB4BACB;

    private CoinAmountRenderer() {
    }

    /** Width in GUI pixels, including the 16x16 icon and its gap. */
    public static int width(Font font, String amountText) {
        return ICON_SIZE + ICON_GAP + Math.round(font.width(amountText) * FONT_SCALE);
    }

    /** Draw a right-aligned balance with the existing shop font and icon sizes. */
    public static void drawBalanceRight(GuiGraphics g, Font font, int rightX, int centerY, long coins) {
        drawAmountRight(g, font, rightX, centerY, Long.toString(coins));
    }

    /**
     * Draw right-aligned amount text (including a caller-formatted signed delta) at a vertical center.
     * The caller owns balance state, delta accumulation and animation; this method only draws.
     */
    public static void drawAmountRight(GuiGraphics g, Font font, int rightX, int centerY, String amountText) {
        int startX = rightX - width(font, amountText);
        g.blit(COIN_TEXTURE, startX, centerY - ICON_SIZE / 2, ICON_SIZE, ICON_SIZE,
                0, 0, 32, 32, 32, 32);
        PoseStack ps = g.pose();
        ps.pushPose();
        try {
            ps.translate(startX + ICON_SIZE + ICON_GAP, centerY - 4f * FONT_SCALE, 0f);
            ps.scale(FONT_SCALE, FONT_SCALE, 1f);
            ScreenChromeRenderer.drawOutlinedString(g, font, amountText, 0, 0, TEXT_COLOR, OUTLINE_COLOR);
        } finally {
            ps.popPose();
        }
    }

    /** Shelf price: preserve the smaller price tag and crossed-out original price on discounts. */
    public static void drawPriceCentered(GuiGraphics g, Font font, int cx, int y, int price, int origPrice) {
        int iconSz = 11;
        int gap = 3;
        boolean discounted = origPrice > price && origPrice > 0;
        String origStr = discounted ? String.valueOf(origPrice) : "";
        String curStr = String.valueOf(price);
        int origW = discounted ? font.width(origStr) : 0;
        int curW = font.width(curStr);
        int midGap = discounted ? 4 : 0;
        int totalW = iconSz + gap + origW + midGap + curW;
        int x = cx - totalW / 2;

        g.blit(COIN_TEXTURE, x, y - 1, iconSz, iconSz, 0, 0, 32, 32, 32, 32);
        int tx = x + iconSz + gap;
        if (discounted) {
            ScreenChromeRenderer.drawOutlinedString(g, font, origStr, tx, y, TEXT_MUTED, OUTLINE_COLOR);
            g.fill(tx - 1, y + 3, tx + origW + 1, y + 5, TEXT_STRIKE);
            tx += origW + midGap;
        }
        ScreenChromeRenderer.drawOutlinedString(g, font, curStr, tx, y, TEXT_PRICE, OUTLINE_COLOR);
    }
}
