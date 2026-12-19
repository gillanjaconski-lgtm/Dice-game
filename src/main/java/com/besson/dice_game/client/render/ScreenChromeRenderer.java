package com.besson.dice_game.client.render;

import java.util.List;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;

/**
 * Production screen chrome shared by the shop, selectors, assembly screen and battle HUD.
 * Contains only the drawing and hit-testing operations used by those screens; geometry is
 * supplied by the caller in GUI-scaled pixels. Amount styling belongs to CoinAmountRenderer.
 */
public final class ScreenChromeRenderer {
    private ScreenChromeRenderer() {
    }

    public static final int INK = 0xFF090914;
    private static final int SHADOW = 0x7A000000;
    public static final int SLOT_BG = 0xEB101218;
    public static final int SLOT_HOVER = 0xF01C2230;
    public static final int SLOT_PICKED = 0xF5182A18;
    public static final int SLOT_LOCKED = 0xB814161C;
    public static final int INNER_LINE = 0xFF4B5060;
    public static final int DESC_BG = 0xEB0C0E14;
    private static final int CHECKER_A = 0xF21B1F2A;
    private static final int CHECKER_B = 0xF2242937;
    private static final int HEADER_STRIP = 0x70000000;
    private static final int LOBBY_TOP = 0xFA543284;
    private static final int LOBBY_MID = 0xFA34266A;
    private static final int LOBBY_BOT = 0xFA1B3070;
    private static final int LOBBY_STAR = 0x52DCE6FF;
    public static final int LOBBY_MAST = 0xC4161530;
    public static final int LOBBY_BOX = 0xE6141428;
    public static final int LOBBY_LINE = 0xFF3A3B61;
    public static final int PINK = 0xFFE8307C;
    public static final int PINK_HI = 0xFFFF5C9F;
    public static final int BLUE = 0xFF3B88F2;
    public static final int BLUE_HI = 0xFF66A6FF;
    public static final int YELLOW = 0xFFF5C02E;
    public static final int YELLOW_HI = 0xFFFFE033;
    public static final int LIME = 0xFF8FF034;
    public static final int LIME_TEXT = 0xFF0A1408;
    public static final int TEXT_WHITE = 0xFFFFFFFF;
    public static final int TEXT_SOFT = 0xFFE4EAFA;
    public static final int TEXT_MUTED = 0xFF9AA3B8;
    public static final int TEXT_STRIKE = 0xFFB4BACB;
    public static final int TEXT_GOLD = 0xFFFFD359;
    public static final int TEXT_BAD = 0xFFFF6E7A;
    public static final int TEXT_CYAN = 0xFF6CE8FF;
    public static final int BOUNTY_GOLD = 0xFFC47400;
    private static final int DIM_OVERWORLD = 0xFF80C987;
    private static final int DIM_NETHER = 0xFFEA7266;
    private static final int DIM_END = 0xFFEEE4A9;
    private static final int DIM_OTHER = 0xFF8FB4FF;
    public static final int STD_BTN_W = 112;
    public static final int TARGET_BTN_W = 168;

    /** 扁平附着黑边按钮配色预设。 */
    public enum BtnStyle {
        PINK(ScreenChromeRenderer.PINK, TEXT_WHITE, ScreenChromeRenderer.LIME, LIME_TEXT),
        BLUE(ScreenChromeRenderer.BLUE, TEXT_WHITE, ScreenChromeRenderer.LIME, LIME_TEXT),
        YELLOW(ScreenChromeRenderer.YELLOW, LIME_TEXT, ScreenChromeRenderer.LIME, LIME_TEXT),
        LIME(ScreenChromeRenderer.LIME, LIME_TEXT, YELLOW_HI, LIME_TEXT),
        DISABLED(0xFF2B2E38, 0xFF777E92, 0xFF2B2E38, 0xFF777E92);

        public final int bg;
        public final int fg;
        public final int hoverBg;
        public final int hoverFg;

        BtnStyle(int bg, int fg, int hoverBg, int hoverFg) {
            this.bg = bg;
            this.fg = fg;
            this.hoverBg = hoverBg;
            this.hoverFg = hoverFg;
        }
    }

    /** 按维度资源路径返回维度主色（主世界绿 / 下界红 / 末地石淡黄 / 其它浅蓝）。 */
    public static int dimensionColor(String dimKey) {
        if (dimKey == null || dimKey.isEmpty()) {
            return DIM_OVERWORLD;
        }
        String lower = dimKey.toLowerCase();
        if (lower.contains("nether")) {
            return DIM_NETHER;
        }
        if (lower.contains("end")) {
            return DIM_END;
        }
        if (lower.contains("overworld")) {
            return DIM_OVERWORLD;
        }
        return DIM_OTHER;
    }

    /** 按维度资源路径返回当前语言的简短标签。 */
    public static String dimensionLabel(String dimKey) {
        String lower = dimKey == null ? "" : dimKey.toLowerCase(java.util.Locale.ROOT);
        if (lower.isEmpty() || lower.contains("overworld")) {
            return net.minecraft.client.resources.language.I18n.get("gui.dice_game.dimension.overworld");
        }
        if (lower.contains("nether")) {
            return net.minecraft.client.resources.language.I18n.get("gui.dice_game.dimension.nether");
        }
        if (lower.contains("end")) {
            return net.minecraft.client.resources.language.I18n.get("gui.dice_game.dimension.end");
        }
        int colon = dimKey.indexOf(':');
        return colon >= 0 && colon + 1 < dimKey.length() ? dimKey.substring(colon + 1) : dimKey;
    }

    /** 确保 24-bit RGB 补全为不透明 ARGB。 */
    public static int opaque(int rgb) {
        return 0xFF000000 | (rgb & 0x00FFFFFF);
    }

    /** 绘制带实心附着边框的矩形框。 */
    public static void drawBox(GuiGraphics g, int x, int y, int w, int h,
                               int fillArgb, int borderArgb, int borderPx) {
        if (w <= 0 || h <= 0) {
            return;
        }
        int b = Math.max(0, Math.min(borderPx, Math.min(w / 2, h / 2)));
        if (b > 0) {
            g.fill(x, y, x + w, y + b, borderArgb);
            g.fill(x, y + h - b, x + w, y + h, borderArgb);
            g.fill(x, y + b, x + b, y + h - b, borderArgb);
            g.fill(x + w - b, y + b, x + w, y + h - b, borderArgb);
        }
        if (w > b * 2 && h > b * 2 && (fillArgb >>> 24) != 0) {
            g.fill(x + b, y + b, x + w - b, y + h - b, fillArgb);
        }
    }

    /** 仅绘制指定厚度的实心矩形描边（可向内或向外）。 */
    public static void drawBorder(GuiGraphics g, int x, int y, int w, int h, int argb, int thickness) {
        if (w <= 0 || h <= 0 || thickness <= 0) {
            return;
        }
        int t = Math.min(thickness, Math.min(w / 2, h / 2));
        if (t <= 0) {
            return;
        }
        g.fill(x, y, x + w, y + t, argb);
        g.fill(x, y + h - t, x + w, y + h, argb);
        g.fill(x, y + t, x + t, y + h - t, argb);
        g.fill(x + w - t, y + t, x + w, y + h - t, argb);
    }

    /** 绘制标准凹槽框：2px 纯黑外边 + 1px 浅灰内线 + 深黑底。 */
    public static void drawInsetBox(GuiGraphics g, int x, int y, int w, int h, int fillArgb) {
        drawBox(g, x, y, w, h, fillArgb, INK, 2);
        if (w > 6 && h > 6) {
            drawBorder(g, x + 2, y + 2, w - 4, h - 4, INNER_LINE, 1);
        }
    }

    /**
     * 绘制商店统一像素棋盘格底板（含右下硬投影、3px 附着黑外框与 8px 像素棋盘格）。
     */
    public static void drawCheckerPanel(GuiGraphics g, int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) {
            return;
        }
        // 像素硬投影
        g.fill(x + 5, y + 5, x + w + 5, y + h + 5, SHADOW);
        // 纯黑外框
        drawBox(g, x, y, w, h, CHECKER_A, INK, 3);
        int ix = x + 3;
        int iy = y + 3;
        int iw = w - 6;
        int ih = h - 6;
        if (iw <= 0 || ih <= 0) {
            return;
        }
        int cell = 10;
        for (int cy = 0; cy < ih; cy += cell) {
            int rowIdx = cy / cell;
            int y0 = iy + cy;
            int y1 = Math.min(iy + ih, y0 + cell);
            for (int cx = (rowIdx & 1) * cell; cx < iw; cx += cell * 2) {
                int x0 = ix + cx;
                int x1 = Math.min(ix + iw, x0 + cell);
                g.fill(x0, y0, x1, y1, CHECKER_B);
            }
        }
    }

    /**
     * 绘制「能力配置」紫蓝星光渐变像素底板（3px 附着黑框 + 阶梯紫蓝渐变 + 像素十字星点）。
     */
    public static void drawStarryLobbyPanel(GuiGraphics g, int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) {
            return;
        }
        g.fill(x + 4, y + 4, x + w + 4, y + h + 4, SHADOW);
        drawBox(g, x, y, w, h, LOBBY_MID, INK, 3);
        int ix = x + 3;
        int iy = y + 3;
        int iw = w - 6;
        int ih = h - 6;
        if (iw <= 0 || ih <= 0) {
            return;
        }
        int midY = iy + ih / 2;
        g.fillGradient(ix, iy, ix + iw, midY, LOBBY_TOP, LOBBY_MID);
        g.fillGradient(ix, midY, ix + iw, iy + ih, LOBBY_MID, LOBBY_BOT);

        // 平铺确定性 MC 像素十字星点（128×96 周期）
        int tileW = 128;
        int tileH = 96;
        for (int ty = 0; ty < ih; ty += tileH) {
            for (int tx = 0; tx < iw; tx += tileW) {
                drawPixelStar(g, ix + tx + 18, iy + ty + 14, 3, ix, iy, ix + iw, iy + ih);
                drawPixelStar(g, ix + tx + 96, iy + ty + 58, 2, ix, iy, ix + iw, iy + ih);
                drawPixelStar(g, ix + tx + 48, iy + ty + 74, 2, ix, iy, ix + iw, iy + ih);
                drawPixelDot(g, ix + tx + 72, iy + ty + 24, 2, ix, iy, ix + iw, iy + ih);
                drawPixelDot(g, ix + tx + 112, iy + ty + 16, 1, ix, iy, ix + iw, iy + ih);
                drawPixelDot(g, ix + tx + 26, iy + ty + 54, 1, ix, iy, ix + iw, iy + ih);
            }
        }
    }

    private static void drawPixelStar(GuiGraphics g, int cx, int cy, int arm,
                                      int minX, int minY, int maxX, int maxY) {
        fillClamped(g, cx, cy - arm, cx + 1, cy + arm + 1, minX, minY, maxX, maxY, LOBBY_STAR);
        fillClamped(g, cx - arm, cy, cx + arm + 1, cy + 1, minX, minY, maxX, maxY, LOBBY_STAR);
    }

    private static void drawPixelDot(GuiGraphics g, int x, int y, int sz,
                                     int minX, int minY, int maxX, int maxY) {
        fillClamped(g, x, y, x + sz, y + sz, minX, minY, maxX, maxY, LOBBY_STAR);
    }

    private static void fillClamped(GuiGraphics g, int x0, int y0, int x1, int y1,
                                    int minX, int minY, int maxX, int maxY, int argb) {
        int ax0 = Math.max(minX, x0);
        int ay0 = Math.max(minY, y0);
        int ax1 = Math.min(maxX, x1);
        int ay1 = Math.min(maxY, y1);
        if (ax0 < ax1 && ay0 < ay1) {
            g.fill(ax0, ay0, ax1, ay1, argb);
        }
    }

    /**
     * 绘制商店标准顶栏，返回顶栏底部 Y 坐标。
     * <ul>
     *   <li>居中紧贴面板内顶边（无顶黑边）的粉红标题牌；</li>
     *   <li>右上角放大金币块（大金币图标 + 大号粗金字）。</li>
     * </ul>
     */
    public static int drawShopHeader(GuiGraphics g, Font font,
                                     int panelX, int panelY, int panelW,
                                     String title, int coins) {
        int innerX = panelX + 3;
        int innerY = panelY + 3;
        int innerW = panelW - 6;
        int hdrH = 30;
        // 半透暗顶带 + 底 2px 附着黑分割线
        g.fill(innerX, innerY, innerX + innerW, innerY + hdrH, HEADER_STRIP);
        g.fill(innerX, innerY + hdrH, innerX + innerW, innerY + hdrH + 2, INK);

        // 居中贴顶粉红标题牌
        float titleScale = 1.25f;
        int titleW = Math.round(font.width(title) * titleScale);
        int tagW = Math.max(94, titleW + 34);
        int tagH = 22;
        int tagX = panelX + (panelW - tagW) / 2;
        int tagY = innerY;
        g.fill(tagX, tagY, tagX + tagW, tagY + tagH, PINK);
        // 左/右/下 2px 黑边（顶边贴死面板内顶，无顶边）
        g.fill(tagX, tagY, tagX + 2, tagY + tagH, INK);
        g.fill(tagX + tagW - 2, tagY, tagX + tagW, tagY + tagH, INK);
        g.fill(tagX, tagY + tagH - 2, tagX + tagW, tagY + tagH, INK);
        drawScaledCentered(g, font, title, tagX + tagW / 2f, tagY + (tagH - 2) / 2f,
                titleScale, TEXT_WHITE, true);

        // 右上角放大金币显示
        CoinAmountRenderer.drawBalanceRight(g, font, innerX + innerW - 8, innerY + hdrH / 2, coins);
        return innerY + hdrH + 2;
    }

    /**
     * 填充低清像素阶梯实心圆（逐水平阶梯带绘制，颗粒度 {@code step} 产生原版 MC 阶梯弧度）。
     */
    public static void fillPixelCircle(GuiGraphics g, int cx, int cy, int radius, int step, int argb) {
        if (radius <= 0 || (argb >>> 24) == 0) {
            return;
        }
        int s = Math.max(1, step);
        int r = radius;
        for (int dy = -r; dy < r; dy += s) {
            int y0 = cy + dy;
            int y1 = Math.min(cy + r, y0 + s);
            float sampleY = (dy + Math.min(r, dy + s)) * 0.5f;
            float sq = (float) r * r - sampleY * sampleY;
            if (sq <= 0f) {
                continue;
            }
            int halfW = Math.round((float) Math.sqrt(sq) / s) * s;
            if (halfW <= 0) {
                halfW = s;
            }
            g.fill(cx - halfW, y0, cx + halfW, y1, argb);
        }
    }

    /** 绘制带附着黑边的低清像素阶梯圆。 */
    public static void drawPixelCircle(GuiGraphics g, int cx, int cy, int radius, int step,
                                       int borderPx, int fillArgb, int borderArgb) {
        if (radius <= 0) {
            return;
        }
        fillPixelCircle(g, cx, cy, radius, step, borderArgb);
        int innerR = radius - Math.max(1, borderPx);
        if (innerR > 0) {
            fillPixelCircle(g, cx, cy, innerR, step, fillArgb);
        }
    }

    /**
     * 在像素阶梯圆槽内绘制 MC 原版风格的「从上往下降」半透明白幕冷却遮罩。
     *
     * @param frac 剩余冷却比例 {@code (0..1]}：1.0 整圆覆盖，随倒计时推进顶边从上往下平滑下降
     */
    public static void fillPixelCircleCooldownCurtain(GuiGraphics g, int cx, int cy, int radius, int step, float frac) {
        if (radius <= 0 || frac <= 0.001f) {
            return;
        }
        float f = Mth.clamp(frac, 0f, 1f);
        int s = Math.max(1, step);
        int r = radius;
        int topCut = (cy - r) + Mth.floor(2f * r * (1f - f));
        int col = 0x82FFFFFF;
        for (int dy = -r; dy < r; dy += s) {
            int y0 = cy + dy;
            int y1 = Math.min(cy + r, y0 + s);
            if (y1 <= topCut) {
                continue;
            }
            int drawY0 = Math.max(y0, topCut);
            float sampleY = (dy + Math.min(r, dy + s)) * 0.5f;
            float sq = (float) r * r - sampleY * sampleY;
            if (sq <= 0f) {
                continue;
            }
            int halfW = Math.round((float) Math.sqrt(sq) / s) * s;
            if (halfW <= 0) {
                halfW = s;
            }
            g.fill(cx - halfW, drawY0, cx + halfW, y1, col);
        }
    }

    /**
     * 填充 MC 原版像素阶梯胶囊（左右两端按阶梯圆弧内缩，严格对称）。
     *
     * @param leftRound  左端是否像素胶囊圆弧
     * @param rightRound 右端是否像素胶囊圆弧
     */
    private static void fillPixelCapsule(GuiGraphics g, int x, int y, int w, int h,
                                        int step, boolean leftRound, boolean rightRound, int argb) {
        if (w <= 0 || h <= 0 || (argb >>> 24) == 0) {
            return;
        }
        int s = Math.max(1, step);
        int r = Math.min(h / 2, w / 2);
        for (int dy = 0; dy < h; dy += s) {
            int y0 = y + dy;
            int y1 = Math.min(y + h, y0 + s);
            int inset = capsuleInsetForRow(dy, y1 - y, h, r, s);
            int x0 = x + (leftRound ? inset : 0);
            int x1 = x + w - (rightRound ? inset : 0);
            if (x0 < x1) {
                g.fill(x0, y0, x1, y1, argb);
            }
        }
    }

    /** 绘制带黑边的 MC 原版像素阶梯胶囊。 */
    public static void drawPixelCapsule(GuiGraphics g, int x, int y, int w, int h,
                                        int borderPx, int step,
                                        boolean leftRound, boolean rightRound,
                                        int fillArgb, int borderArgb) {
        if (w <= 0 || h <= 0) {
            return;
        }
        fillPixelCapsule(g, x, y, w, h, step, leftRound, rightRound, borderArgb);
        int b = Math.max(1, borderPx);
        int iw = w - b * 2;
        int ih = h - b * 2;
        if (iw > 0 && ih > 0) {
            fillPixelCapsule(g, x + b, y + b, iw, ih, step, leftRound, rightRound, fillArgb);
        }
    }

    /** 计算胶囊某一条阶梯带距端部的水平像素阶梯内缩量。 */
    private static int capsuleInsetForRow(int dy0, int dy1, int h, int r, int step) {
        if (r <= 1) {
            return 0;
        }
        float midY = (dy0 + dy1) * 0.5f;
        float distY;
        if (midY < r) {
            distY = r - midY;
        } else if (midY > h - r) {
            distY = midY - (h - r);
        } else {
            return 0;
        }
        float sq = (float) r * r - distY * distY;
        float halfW = sq > 0f ? (float) Math.sqrt(sq) : 0f;
        int inset = Math.round((r - halfW) / step) * step;
        return Mth.clamp(inset, 0, Math.max(0, r - step));
    }

    /**
     * 绘制「筹码装配」专用：无间隙连续多体系色像素胶囊点数条（0 点全空，满 6 点铺满整个胶囊）。
     *
     * @param unitColors 每个已消耗 1 点对应的体系 ARGB 颜色列表（例如 2 点能源筹码贡献 2 项体系颜色）
     * @param maxPoints  总点数上限（通常 6）
     */
    public static void drawSeamlessPointsBar(GuiGraphics g, int x, int y, int w, int h,
                                             List<Integer> unitColors, int maxPoints) {
        drawSeamlessPointsBar(g, x, y, w, h, unitColors, maxPoints, false);
    }

    /**
     * 绘制「筹码装配」专用：无间隙连续多体系色像素胶囊点数条；超容时外框高亮为告警红。
     */
    public static void drawSeamlessPointsBar(GuiGraphics g, int x, int y, int w, int h,
                                             List<Integer> unitColors, int maxPoints, boolean overCapacity) {
        if (w <= 6 || h <= 6) {
            return;
        }
        int step = h >= 14 ? 2 : 1;
        int b = 2;
        int borderCol = overCapacity ? TEXT_BAD : INK;
        drawPixelCapsule(g, x, y, w, h, b, step, true, true, 0xFF151726, borderCol);
        if (unitColors == null || unitColors.isEmpty() || maxPoints <= 0) {
            return;
        }
        int ix = x + b;
        int iy = y + b;
        int iw = w - b * 2;
        int ih = h - b * 2;
        int r = Math.min(ih / 2, iw / 2);
        int count = Math.min(unitColors.size(), maxPoints);

        // 逐水平阶梯带填充各连续颜色段，严格按胶囊内弧边界裁剪
        for (int dy = 0; dy < ih; dy += step) {
            int y0 = iy + dy;
            int y1 = Math.min(iy + ih, y0 + step);
            int inset = capsuleInsetForRow(dy, y1 - iy, ih, r, step);
            int rowLeft = ix + inset;
            int rowRight = ix + iw - inset;
            if (rowLeft >= rowRight) {
                continue;
            }
            for (int i = 0; i < count; i++) {
                int segX0 = ix + Math.round((float) iw * i / maxPoints);
                int segX1 = ix + Math.round((float) iw * (i + 1) / maxPoints);
                int fx0 = Math.max(rowLeft, segX0);
                int fx1 = Math.min(rowRight, segX1);
                if (fx0 < fx1) {
                    int col = opaque(unitColors.get(i));
                    g.fill(fx0, y0, fx1, y1, col);
                    // 顶部 1 阶梯柔高光
                    if (dy == 0 && ih >= 6) {
                        g.fill(fx0, y0, fx1, Math.min(y1, y0 + 1), 0x44FFFFFF);
                    }
                }
            }
        }
    }

    /**
     * 绘制「体系名 + 分段像素胶囊点数条」（有段间空隙、首尾像素胶囊头、体系色填充）。
     *
     * @param anchorX 当 {@code alignRight == true} 时为右边缘 X；否则为左起点 X
     * @param centerY    垂直中心 Y
     */
    public static void drawCostMeter(GuiGraphics g, Font font,
                                     int anchorX, int centerY,
                                     String sysName, int sysColor, int cost,
                                     boolean alignRight) {
        int segs = Math.max(1, cost);
        int segW = 14;
        int segH = 10;
        int segGap = 2;
        int pillsW = segs * segW + (segs - 1) * segGap;
        int nameW = font.width(sysName);
        int gap = 6;
        int totalW = nameW + gap + pillsW;
        int startX = alignRight ? anchorX - totalW : anchorX;

        int col = opaque(sysColor);
        g.drawString(font, sysName, startX, centerY - 4, col, true);

        int px = startX + nameW + gap;
        int py = centerY - segH / 2;
        for (int i = 0; i < segs; i++) {
            boolean leftR = (i == 0);
            boolean rightR = (i == segs - 1);
            drawPixelCapsule(g, px, py, segW, segH, 2, 1, leftR, rightR, col, INK);
            // 细顶高光
            g.fill(px + 2, py + 2, px + segW - 2, py + 3, 0x48FFFFFF);
            px += segW + segGap;
        }
    }

    /** 绘制「角色属性」MC 像素阶梯胶囊经验条。 */
    public static void drawPixelXpBar(GuiGraphics g, int x, int y, int w, int h,
                                      float ratio, int fillArgb) {
        if (w <= 6 || h <= 6) {
            return;
        }
        int step = h >= 14 ? 2 : 1;
        int b = 2;
        drawPixelCapsule(g, x, y, w, h, b, step, true, true, 0xFF151726, INK);
        float clamped = Mth.clamp(ratio, 0f, 1f);
        if (clamped <= 0.001f) {
            return;
        }
        int ix = x + b;
        int iy = y + b;
        int iw = w - b * 2;
        int ih = h - b * 2;
        int r = Math.min(ih / 2, iw / 2);
        int fillEnd = ix + Math.max(2, Math.round(iw * clamped));
        for (int dy = 0; dy < ih; dy += step) {
            int y0 = iy + dy;
            int y1 = Math.min(iy + ih, y0 + step);
            int inset = capsuleInsetForRow(dy, y1 - iy, ih, r, step);
            int rowLeft = ix + inset;
            int rowRight = Math.min(ix + iw - inset, fillEnd);
            if (rowLeft < rowRight) {
                g.fill(rowLeft, y0, rowRight, y1, fillArgb);
                if (dy == 0 && ih >= 6) {
                    g.fill(rowLeft, y0, rowRight, Math.min(y1, y0 + 1), 0x4CFFFFFF);
                }
            }
        }
    }

    /**
     * 绘制「筹码装配」3-4-3 单个像素阶梯圆槽。
     *
     * <p>遵循最新定稿：空槽不绘制六齿底纹，仅保留干净的像素外圆框、深暗内圆与简洁的中心圆。</p>
     */
    public static void drawChipSocket(GuiGraphics g, int cx, int cy, int radius,
                                      boolean selected, boolean hovered, boolean occupied) {
        int step = radius >= 18 ? 2 : 1;
        int ringCol = selected ? LIME : (hovered ? 0xFFB8C4FF : 0xFF6F7292);
        int innerCol = selected ? 0xFF1B2B22 : 0xFF202238;
        drawPixelCircle(g, cx, cy, radius, step, 2, innerCol, ringCol);
        if (!occupied) {
            int dotR = Math.max(3, Math.round(radius * 0.34f));
            drawPixelCircle(g, cx, cy, dotR, 1, 1, 0xFF2D314E, 0xFF474C70);
        }
    }

    /**
     * 绘制扁平纯色附着黑边按钮，返回是否被鼠标悬停且可用。
     */
    public static boolean drawButton(GuiGraphics g, Font font, String label,
                                     int x, int y, int w, int h,
                                     double mx, double my, boolean enabled, BtnStyle style) {
        boolean hover = enabled && hit(mx, my, x, y, w, h);
        BtnStyle eff = enabled ? style : BtnStyle.DISABLED;
        int bg = hover ? eff.hoverBg : eff.bg;
        int fg = hover ? eff.hoverFg : eff.fg;
        drawBox(g, x, y, w, h, bg, INK, 2);
        // 顶部 1px 轻高光 + 底部 1px 轻压边（保持扁平同时有像素块触感）
        if (w > 6 && h > 6) {
            g.fill(x + 2, y + 2, x + w - 2, y + 3, 0x33FFFFFF);
            g.fill(x + 2, y + h - 3, x + w - 2, y + h - 2, 0x33000000);
        }
        int tw = font.width(label);
        boolean shadow = (fg != LIME_TEXT);
        g.drawString(font, label, x + (w - tw) / 2, y + (h - 8) / 2, fg, shadow);
        return hover;
    }

    /**
     * 绘制带价格后缀的购买按钮（例如 {@code 购买！ -18 [金币]}），返回是否悬停且可用。
     */
    public static boolean drawPriceButton(GuiGraphics g, Font font, String prefix, int price,
                                          int x, int y, int w, int h,
                                          double mx, double my, boolean enabled, BtnStyle style) {
        boolean hover = enabled && hit(mx, my, x, y, w, h);
        BtnStyle eff = enabled ? style : BtnStyle.DISABLED;
        int bg = hover ? eff.hoverBg : eff.bg;
        int fg = hover ? eff.hoverFg : eff.fg;
        drawBox(g, x, y, w, h, bg, INK, 2);
        if (w > 6 && h > 6) {
            g.fill(x + 2, y + 2, x + w - 2, y + 3, 0x33FFFFFF);
            g.fill(x + 2, y + h - 3, x + w - 2, y + h - 2, 0x33000000);
        }
        String text = prefix + " -" + price;
        int iconSz = 10;
        int gap = 3;
        int totalW = font.width(text) + gap + iconSz;
        int sx = x + (w - totalW) / 2;
        int sy = y + (h - 8) / 2;
        boolean shadow = (fg != LIME_TEXT);
        g.drawString(font, text, sx, sy, fg, shadow);
        g.blit(CoinAmountRenderer.COIN_TEXTURE, sx + font.width(text) + gap, y + (h - iconSz) / 2, iconSz, iconSz,
                0, 0, 118, 120, 118, 120);
        return hover;
    }

    /**
     * 绘制抽奖格参考风格的「白边像素胶囊按钮」（如「买 1 张 / 买 10 张」，右侧附金币图标与黑底价格圆标）。
     */
    public static boolean drawGachaPillButton(GuiGraphics g, Font font,
                                              String label, int price,
                                              int x, int y, int w, int h,
                                              double mx, double my, boolean enabled) {
        boolean hover = enabled && hit(mx, my, x, y, w, h);
        int step = h >= 22 ? 2 : 1;
        int bg = !enabled ? 0xFF4B4532 : (hover ? 0xFFFFDF4D : 0xFFFFC818);
        int fg = !enabled ? 0xFF9C947C : 0xFF141218;
        int rimCol = !enabled ? 0xFF8C8C98 : 0xFFFFFFFF;

        // 柔和像素硬投影 + 1px 外黑廓（保证白边在亮/暗场景都锐利）+ 2px 亮白胶囊外框 + 金黄填充
        fillPixelCapsule(g, x + 1, y + 2, w, h, step, true, true, 0x66000000);
        fillPixelCapsule(g, x - 1, y - 1, w + 2, h + 2, step, true, true, 0xCC090914);
        drawPixelCapsule(g, x, y, w, h, 2, step, true, true, bg, rimCol);
        // 顶部柔和像素光泽带
        if (w > 18 && h > 10) {
            int hiInset = Math.min(h / 2, 10);
            g.fill(x + hiInset, y + 3, x + w - hiInset, y + 4, 0x55FFFFFF);
        }

        String priceStr = String.valueOf(price);
        int iconSz = Math.min(14, Math.max(10, h - 10));
        int priceW = font.width(priceStr);
        int rightBlockW = iconSz + 3 + priceW;
        int labelW = font.width(label);
        int midGap = 6;
        int contentW = labelW + midGap + rightBlockW;
        int startX = x + (w - contentW) / 2;
        int labelY = y + (h - 8) / 2;

        g.drawString(font, label, startX, labelY, fg, false);

        int iconX = startX + labelW + midGap;
        int iconY = y + (h - iconSz) / 2;
        g.blit(CoinAmountRenderer.COIN_TEXTURE, iconX, iconY, iconSz, iconSz, 0, 0, 118, 120, 118, 120);

        // 无黑底价格数字（紧贴金币图标右侧，深黑清晰可读）
        g.drawString(font, priceStr, iconX + iconSz + 3, labelY, fg, false);
        return hover;
    }

    /**
     * 绘制纯文字白边像素胶囊按钮（用于抽奖格居中「离去」按钮，与两侧金黄胶囊风格统一）。
     */
    public static boolean drawWhiteRimCapsuleButton(GuiGraphics g, Font font,
                                                    String label,
                                                    int x, int y, int w, int h,
                                                    double mx, double my, boolean enabled,
                                                    int fillArgb, int hoverFillArgb,
                                                    int textArgb, int hoverTextArgb) {
        boolean hover = enabled && hit(mx, my, x, y, w, h);
        int step = h >= 22 ? 2 : 1;
        int bg = !enabled ? 0xFF2D3040 : (hover ? hoverFillArgb : fillArgb);
        int fg = !enabled ? 0xFF83889E : (hover ? hoverTextArgb : textArgb);
        fillPixelCapsule(g, x + 1, y + 2, w, h, step, true, true, 0x66000000);
        fillPixelCapsule(g, x - 1, y - 1, w + 2, h + 2, step, true, true, 0xCC090914);
        drawPixelCapsule(g, x, y, w, h, 2, step, true, true, bg, 0xFFFFFFFF);
        if (w > 16 && h > 10) {
            int hiInset = Math.min(h / 2, 10);
            g.fill(x + hiInset, y + 3, x + w - hiInset, y + 4, 0x38FFFFFF);
        }
        int tw = font.width(label);
        g.drawString(font, label, x + (w - tw) / 2, y + (h - 8) / 2, fg, fg == TEXT_WHITE);
        return hover;
    }

    /**
     * 绘制星斗场专用静态像素阶梯圆钮（「准备！」「防御！」「闪避！」）：
     * <ul>
     *   <li>外圆绝对静止不旋转（低清像素阶梯实心圆 + 附着黑框 + 浅高光内圈）；</li>
     *   <li>仅内部文字绕圆心逆时针倾斜 {@code -16°}；</li>
     *   <li>光学居中：正文 {@code mainWord} 严格居中于圆心，{@code bang}（「！」）静态紧跟正文右侧，绝不把正文推左。</li>
     * </ul>
     */
    public static void drawTiltedActionOrb(GuiGraphics g, Font font,
                                           float cx, float cy, float radius,
                                           String mainWord, String bang, String subAbove,
                                           int fillArgb, int hoverFillArgb,
                                           int textArgb, int hoverTextArgb,
                                           boolean hovered, float pressScale) {
        float r = Math.max(12f, radius * pressScale);
        int ri = Math.round(r);
        int cxi = Math.round(cx);
        int cyi = Math.round(cy);
        int step = ri >= 28 ? 3 : 2;
        int bg = hovered ? hoverFillArgb : fillArgb;
        int fg = hovered ? hoverTextArgb : textArgb;

        // 像素硬投影 + 静止像素阶梯外黑框 + 主色填充（不旋转！）
        fillPixelCircle(g, cxi + 2, cyi + 3, ri, step, 0x66000000);
        drawPixelCircle(g, cxi, cyi, ri, step, 3, bg, INK);

        // 内圈柔和亮环（仅顶部受光视觉感，仍严格静止）
        if (ri >= 20) {
            fillPixelCircle(g, cxi, cyi - 1, ri - 5, step, 0x16FFFFFF);
            fillPixelCircle(g, cxi, cyi + 1, ri - 6, step, bg);
        }

        // 仅文字倾斜 -16°：正文严格光学居中，感叹号静态贴在正文右侧
        PoseStack ps = g.pose();
        ps.pushPose();
        ps.translate(cx, cy, 0f);
        ps.mulPose(Axis.ZP.rotationDegrees(-16f));
        float fs = Math.max(0.95f, r / 20.5f);
        ps.scale(fs, fs, 1f);

        int mainW = font.width(mainWord);
        boolean shadow = (fg != LIME_TEXT);
        if (subAbove != null && !subAbove.isEmpty()) {
            int subW = font.width(subAbove);
            int subCol = hovered ? 0xFF1A2A06 : 0xFFFFF36B;
            g.drawString(font, subAbove, -subW / 2, -12, subCol, shadow);
            int mainX = -mainW / 2;
            g.drawString(font, mainWord, mainX, 0, fg, shadow);
            if (bang != null && !bang.isEmpty()) {
                g.drawString(font, bang, mainX + mainW, 0, fg, shadow);
            }
        } else {
            int mainX = -mainW / 2;
            g.drawString(font, mainWord, mainX, -4, fg, shadow);
            if (bang != null && !bang.isEmpty()) {
                g.drawString(font, bang, mainX + mainW, -4, fg, shadow);
            }
        }
        ps.popPose();
    }

    /**
     * 绘制「能力配置」右下角正向像素阶梯圆钮（装配 / 卸下 / 升级 / 突破 / 已突破）。
     */
    public static boolean drawStraightActionOrb(GuiGraphics g, Font font,
                                                int cx, int cy, int radius,
                                                String iconGlyph, String label,
                                                int fillArgb, int hoverFillArgb,
                                                int textArgb, int hoverTextArgb,
                                                double mx, double my, boolean enabled) {
        boolean hover = enabled && hitCircle(mx, my, cx, cy, radius);
        int bg = !enabled ? 0xFF2B2E3E : (hover ? hoverFillArgb : fillArgb);
        int fg = !enabled ? 0xFF7B8198 : (hover ? hoverTextArgb : textArgb);
        int step = radius >= 26 ? 2 : 1;
        fillPixelCircle(g, cx + 2, cy + 2, radius, step, 0x55000000);
        drawPixelCircle(g, cx, cy, radius, step, 2, bg, INK);

        boolean shadow = (fg != LIME_TEXT);
        if (iconGlyph != null && !iconGlyph.isEmpty()) {
            int iw = font.width(iconGlyph);
            int lw = font.width(label);
            g.drawString(font, iconGlyph, cx - iw / 2, cy - 10, fg, shadow);
            g.drawString(font, label, cx - lw / 2, cy + 1, fg, shadow);
        } else {
            int lw = font.width(label);
            g.drawString(font, label, cx - lw / 2, cy - 4, fg, shadow);
        }
        return hover;
    }

    /** 4 向纯黑描边文字（清晰锐利，用于无底框标题与框下价签）。 */
    public static void drawOutlinedString(GuiGraphics g, Font font, String text,
                                          int x, int y, int fillArgb, int outlineArgb) {
        g.drawString(font, text, x - 1, y, outlineArgb, false);
        g.drawString(font, text, x + 1, y, outlineArgb, false);
        g.drawString(font, text, x, y - 1, outlineArgb, false);
        g.drawString(font, text, x, y + 1, outlineArgb, false);
        g.drawString(font, text, x, y, fillArgb, false);
    }

    /** 水平居中的 4 向描边文字。 */
    public static void drawOutlinedCentered(GuiGraphics g, Font font, String text,
                                            int cx, int y, int fillArgb, int outlineArgb) {
        drawOutlinedString(g, font, text, cx - font.width(text) / 2, y, fillArgb, outlineArgb);
    }

    /** 缩放绘制文本（左上锚点）。 */
    public static void drawScaledString(GuiGraphics g, Font font, String text,
                                        float x, float y, float scale, int color, boolean shadow) {
        PoseStack ps = g.pose();
        ps.pushPose();
        ps.translate(x, y, 0f);
        ps.scale(scale, scale, 1f);
        g.drawString(font, text, 0, 0, color, shadow);
        ps.popPose();
    }

    /** 缩放居中绘制文本（中心锚点）。 */
    public static void drawScaledCentered(GuiGraphics g, Font font, String text,
                                          float cx, float cy, float scale, int color, boolean shadow) {
        float w = font.width(text) * scale;
        float h = 8f * scale;
        drawScaledString(g, font, text, cx - w * 0.5f, cy - h * 0.5f, scale, color, shadow);
    }

    /** 绘制水平像素滚动条（深黑槽 + 粉红滑块）。 */
    public static void drawScrollbarH(GuiGraphics g, int x, int y, int w, int h,
                                      float scroll, float maxScroll, float viewRatio) {
        if (w <= 4 || h <= 2 || maxScroll <= 0.5f) {
            return;
        }
        g.fill(x, y, x + w, y + h, 0x88000000);
        int thumbW = Math.max(18, Math.round(w * Mth.clamp(viewRatio, 0.12f, 0.95f)));
        int span = Math.max(0, w - thumbW);
        int tx = x + Math.round(span * Mth.clamp(scroll / maxScroll, 0f, 1f));
        g.fill(tx, y, tx + thumbW, y + h, PINK);
    }

    /** 绘制垂直像素滚动条（深黑槽 + 粉红滑块）。 */
    public static void drawScrollbarV(GuiGraphics g, int x, int y, int w, int h,
                                      float scroll, float maxScroll, float viewRatio) {
        if (w <= 2 || h <= 4 || maxScroll <= 0.5f) {
            return;
        }
        g.fill(x, y, x + w, y + h, 0x88000000);
        int thumbH = Math.max(16, Math.round(h * Mth.clamp(viewRatio, 0.12f, 0.95f)));
        int span = Math.max(0, h - thumbH);
        int ty = y + Math.round(span * Mth.clamp(scroll / maxScroll, 0f, 1f));
        g.fill(x, ty, x + w, ty + thumbH, PINK);
    }

    /** 多行自动换行绘制并返回下一行 Y。 */
    public static int drawWrapped(GuiGraphics g, Font font, String text,
                                  int x, int y, int maxWidth, int color, int lineH, int maxLines) {
        if (text == null || text.isEmpty()) {
            return y;
        }
        return drawWrapped(g, font, Component.literal(text), x, y, maxWidth, color, lineH, maxLines);
    }

    /** 多行自动换行绘制富文本 Component（保留 Style 多色）并返回下一行 Y。 */
    public static int drawWrapped(GuiGraphics g, Font font, Component text,
                                  int x, int y, int maxWidth, int defaultColor, int lineH, int maxLines) {
        if (text == null || maxWidth <= 8) {
            return y;
        }
        int drawn = 0;
        for (FormattedCharSequence line : font.split(text, maxWidth)) {
            if (maxLines > 0 && drawn >= maxLines) {
                break;
            }
            g.drawString(font, line, x, y, defaultColor, false);
            y += lineH;
            drawn++;
        }
        return y;
    }

    /** 测量富文本 Component 自动换行后的行数。 */
    public static int wrappedLines(Font font, Component text, int maxWidth) {
        if (text == null || maxWidth <= 8) {
            return 0;
        }
        return font.split(text, maxWidth).size();
    }

    /** 矩形命中检测。 */
    public static boolean hit(double mx, double my, float x, float y, float w, float h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    /** 圆形命中检测。 */
    public static boolean hitCircle(double mx, double my, float cx, float cy, float radius) {
        double dx = mx - cx;
        double dy = my - cy;
        return dx * dx + dy * dy <= (double) radius * radius;
    }
}
