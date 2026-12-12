package com.besson.dice_game.client.arena;

import java.util.List;

import com.besson.dice_game.client.BitmapFont;
import com.besson.dice_game.client.render.ScreenChromeRenderer;
import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/**
 * 星斗场双圆环 HUD 渲染器（统一 MC 扁平像素阶梯风格，零外部贴图、零可选依赖）：
 * <ul>
 *   <li>左下角：己方像素分段能量圆环（攻粉红 / 守亮蓝，按上限均分扇片、等宽纯黑像素缝，
 *       已消耗转扁平深灰槽，中心仅显剩余点数）；</li>
 *   <li>右上角：固定青色顺时针像素倒计时圆环（帧间平滑插值，环内显剩余秒数，环下附紧凑黑底状态标签）。</li>
 * </ul>
 *
 * <p>全部圆环采用中心对称像素栅格 + 行内水平合并 {@link GuiGraphics#fill} 绘制，与
 * {@link ScreenChromeRenderer} 的「准备！」像素阶梯圆钮保持一致的美术语言；
 * 外围装饰特效已清空并预留，供后续技能卡「网络骇客」挂载专属外围特效。</p>
 */
public final class ArenaRingHud {

    private static final float DEG_TO_RAD = (float) (Math.PI / 180.0);
    /** 扇片消耗闪白时长（秒） */
    private static final float CONSUME_FX_SEC = 0.22f;

    // 配色对齐 ScreenChromeRenderer 与 preview_extra 定稿（扁平纯色，无渐变、无外围科幻细弧）
    private static final int COL_INK = ScreenChromeRenderer.INK;
    private static final int COL_SHADOW = 0x58000000;
    private static final int COL_CORE_ENERGY = 0xE20A0D16;
    private static final int COL_CORE_TIMER = 0xE00A0E16;

    private static final int COL_ATK_MAIN = ScreenChromeRenderer.PINK; // 0xFFE8307C
    private static final int COL_DEF_MAIN = ScreenChromeRenderer.BLUE; // 0xFF3B88F2
    private static final int COL_SPENT_MAIN = 0xFF353A49;

    private static final int COL_TIMER_TRACK = 0xFF283546;
    private static final int COL_TIMER_CYAN = 0xFF36E2FF;
    private static final int COL_TIMER_HI = 0xFF9AF6FF;
    private static final int COL_TIMER_TIP = 0xFFFFFFFF;
    private static final int COL_TIMER_LBL_BG = 0xCC090914;

    /** 中心剩余点数弹跳动画追踪（单会话内本地视觉状态） */
    private int lastShownRemain = -1;
    private long remainPopStartNs = 0L;

    public ArenaRingHud() {
    }

    /** 新回合或重开界面时重置本地动画状态。 */
    public void reset() {
        lastShownRemain = -1;
        remainPopStartNs = 0L;
    }

    // ==================================================================
    // 1. 左下角：己方像素分段能量圆环
    // ==================================================================

    /**
     * 绘制左下角己方像素分段能量圆环（无外围装饰特效，预留给「网络骇客」技能）。
     *
     * @param g          GuiGraphics
     * @param rect       布局矩形 {x, y, w, h}
     * @param screenW    当前屏幕逻辑宽
     * @param screenH    当前屏幕逻辑高
     * @param isAttacker true = 攻方（粉红），false = 守方（亮蓝）
     * @param maxPts     己方能量槽上限（>= 1，均分为等量扇片）
     * @param usedPts    已消耗点数
     * @param pipFx      点数消耗动效列表（每项 {usedIndex, startNanos}）
     */
    public void renderEnergyRing(GuiGraphics g, float[] rect, int screenW, int screenH,
                                 boolean isAttacker, int maxPts, int usedPts,
                                 List<float[]> pipFx) {
        if (rect == null || rect.length < 4) {
            return;
        }
        int slots = Math.max(1, maxPts);
        int clampedUsed = Math.max(0, Math.min(slots, usedPts));
        int remain = slots - clampedUsed;

        float r = Math.max(18f, Math.min(rect[2], rect[3]) * 0.5f);
        float cx = rect[0] + rect[2] * 0.5f;
        float cy = rect[1] + rect[3] * 0.5f;
        // 窄屏安全边距保底，避免圆环外框贴边裁切
        cx = Math.max(r + 8f, Math.min(screenW - r - 8f, cx));
        cy = Math.max(r + 8f, Math.min(screenH - r - 8f, cy));

        long nowNs = System.nanoTime();
        if (lastShownRemain >= 0 && lastShownRemain != remain) {
            remainPopStartNs = nowNs;
        }
        lastShownRemain = remain;

        int step = r >= 22f ? 2 : 1;
        int halfCells = Math.max(9, Math.round(r / step));
        int cxi = Math.round(cx);
        int cyi = Math.round(cy);

        // 1) 右下 1 格像素硬投影（扁平不模糊）
        drawPixelDiscShadow(g, cxi + step, cyi + step, halfCells, step, COL_SHADOW);

        // 2) 预计算每个槽位的消耗闪白强度（避免像素级重复遍历 pipFx）
        float[] slotFlash = new float[slots];
        if (pipFx != null && !pipFx.isEmpty()) {
            for (int i = 0; i < slots; i++) {
                slotFlash[i] = consumeFxForSlot(pipFx, slots, i, nowNs);
            }
        }

        // 3) 像素栅格化绘制分段能量环（外黑描边 + 扁平纯色扇片 + 等宽黑缝 + 内黑描边 + 深暗中心盘）
        float outerEdge = halfCells;
        float borderCells = 1.35f;
        float bandOut = outerEdge - borderCells;
        float bandIn = Math.max(4.0f, outerEdge * 0.55f);
        float coreOut = Math.max(2.5f, bandIn - borderCells);

        float outerSq = outerEdge * outerEdge;
        float bandOutSq = bandOut * bandOut;
        float bandInSq = bandIn * bandIn;
        float coreOutSq = coreOut * coreOut;

        float stepDeg = 360f / slots;
        float halfGapCells = 0f;
        if (slots > 1) {
            float maxSafeGap = bandIn * (float) Math.sin(stepDeg * 0.24f * DEG_TO_RAD);
            halfGapCells = Math.min(0.68f, maxSafeGap);
        }

        int activeMain = isAttacker ? COL_ATK_MAIN : COL_DEF_MAIN;

        for (int gy = -halfCells; gy < halfCells; gy++) {
            float dy = gy + 0.5f;
            float dySq = dy * dy;
            if (dySq > outerSq) {
                continue;
            }
            int y0 = cyi + gy * step;
            int y1 = y0 + step;
            int runCol = 0;
            int runStart = -halfCells;

            for (int gx = -halfCells; gx < halfCells; gx++) {
                float dx = gx + 0.5f;
                float distSq = dx * dx + dySq;
                int col;
                if (distSq > outerSq) {
                    col = 0;
                } else if (distSq >= bandOutSq) {
                    col = COL_INK;
                } else if (distSq <= coreOutSq) {
                    col = COL_CORE_ENERGY;
                } else if (distSq < bandInSq) {
                    col = COL_INK;
                } else {
                    float dist = (float) Math.sqrt(distSq);
                    // 12 点钟方向顺时针 [0, 360)
                    float cwDeg = (float) Math.toDegrees(Math.atan2(dx, -dy));
                    if (cwDeg < 0f) {
                        cwDeg += 360f;
                    }
                    int slotIdx = slots == 1 ? 0 : Math.min(slots - 1, (int) (cwDeg / stepDeg));
                    boolean onSeam = false;
                    if (slots > 1) {
                        float dLeft = cwDeg - slotIdx * stepDeg;
                        float dRight = (slotIdx + 1) * stepDeg - cwDeg;
                        float edgeDeg = Math.min(dLeft, dRight);
                        float perp = dist * (float) Math.sin(edgeDeg * DEG_TO_RAD);
                        if (perp < halfGapCells) {
                            onSeam = true;
                        }
                    }
                    if (onSeam) {
                        col = COL_INK;
                    } else {
                        boolean active = slotIdx < remain;
                        col = active ? activeMain : COL_SPENT_MAIN;
                        float fx = slotFlash[slotIdx];
                        if (fx > 0.01f) {
                            col = lerpArgb(col, 0xFFFFFFFF, fx * 0.78f);
                        }
                    }
                }

                if (col != runCol) {
                    if (runCol != 0) {
                        g.fill(cxi + runStart * step, y0, cxi + gx * step, y1, runCol);
                    }
                    runCol = col;
                    runStart = gx;
                }
            }
            if (runCol != 0) {
                g.fill(cxi + runStart * step, y0, cxi + halfCells * step, y1, runCol);
            }
        }

        // 4) 环内数字：仅显示当前剩余点数（变动时轻弹跳，纯白黑描边）
        float pop = 1f;
        if (remainPopStartNs != 0L) {
            float dt = (nowNs - remainPopStartNs) / 1_000_000_000f;
            if (dt >= 0f && dt < 0.20f) {
                float k = dt / 0.20f;
                pop = 1f + 0.24f * (float) Math.sin(k * Math.PI);
            }
        }
        float corePx = coreOut * step;
        String numTxt = String.valueOf(remain);
        float baseNumH = corePx * (numTxt.length() >= 2 ? 0.94f : 1.12f);
        float drawH = baseNumH * pop;
        int fillCol = remain > 0 ? ScreenChromeRenderer.TEXT_WHITE : ScreenChromeRenderer.TEXT_MUTED;
        BitmapFont.HP.drawOutlined(g, numTxt, cxi, cyi - drawH * 0.50f, drawH, fillCol, COL_INK, true);
    }

    /** 计算指定扇片当前是否处于消耗闪白窗口内，返回强度 0..1。 */
    private static float consumeFxForSlot(List<float[]> pipFx, int slots, int slotIdx, long nowNs) {
        if (pipFx == null || pipFx.isEmpty()) {
            return 0f;
        }
        float peak = 0f;
        for (int i = 0; i < pipFx.size(); i++) {
            float[] fx = pipFx.get(i);
            if (fx == null || fx.length < 2) {
                continue;
            }
            int mapped = slots - 1 - (int) fx[0];
            if (mapped != slotIdx) {
                continue;
            }
            float age = (nowNs - (long) fx[1]) / 1_000_000_000f;
            if (age >= 0f && age < CONSUME_FX_SEC) {
                float k = 1f - age / CONSUME_FX_SEC;
                peak = Math.max(peak, k * k);
            }
        }
        return peak;
    }

    // ==================================================================
    // 2. 右上角：固定青色顺时针像素倒计时圆环
    // ==================================================================

    /**
     * 绘制右上角固定青色像素倒计时圆环（顺时针减少，无外围刻度与细环特效，预留给「网络骇客」技能）。
     *
     * @param g                 GuiGraphics
     * @param font              原版字体（用于 s 单位、状态标签与挂机惩罚小字）
     * @param rect              布局矩形 {x, y, w, h}
     * @param screenW           当前屏幕逻辑宽
     * @param screenH           当前屏幕逻辑高
     * @param remainRatio       剩余时间比例 0..1（1 = 满圈，随时间顺时针减少至 0）
     * @param displaySec        环内显示的剩余整秒数（>= 0）
     * @param label             环下方状态标签（如 "确认" / "抉择" / "对手抉择"，可空）
     * @param idlePenaltyStacks 挂机惩罚层数（> 0 时追加紧凑提示）
     */
    public void renderTimerRing(GuiGraphics g, Font font, float[] rect, int screenW, int screenH,
                                float remainRatio, int displaySec, String label, int idlePenaltyStacks) {
        if (rect == null || rect.length < 4) {
            return;
        }
        float ratio = Math.max(0f, Math.min(1f, remainRatio));
        float r = Math.max(16f, Math.min(rect[2], rect[3]) * 0.5f);
        float cx = rect[0] + rect[2] * 0.5f;
        float cy = rect[1] + rect[3] * 0.5f;
        cx = Math.max(r + 8f, Math.min(screenW - r - 10f, cx));
        cy = Math.max(r + 8f, Math.min(screenH - r - 24f, cy));

        int step = r >= 22f ? 2 : 1;
        int halfCells = Math.max(8, Math.round(r / step));
        int cxi = Math.round(cx);
        int cyi = Math.round(cy);

        // 1) 右下 1 格像素硬投影
        drawPixelDiscShadow(g, cxi + step, cyi + step, halfCells, step, COL_SHADOW);

        // 2) 像素栅格化绘制青色倒计时环（外黑描边 + 暗青灰底轨 + 纯青剩余弧 + 内黑描边 + 深暗中心盘）
        float outerEdge = halfCells;
        float borderCells = 1.35f;
        float bandOut = outerEdge - borderCells;
        float hiIn = bandOut - 1.05f;
        float bandIn = Math.max(4.0f, outerEdge * 0.61f);
        float coreOut = Math.max(2.5f, bandIn - borderCells);

        float outerSq = outerEdge * outerEdge;
        float bandOutSq = bandOut * bandOut;
        float bandInSq = bandIn * bandIn;
        float coreOutSq = coreOut * coreOut;

        // 剩余弧从 12 点钟方向顺时针减少：有效区间为 [startDeg, 360]
        boolean hasRemain = ratio > 0.002f;
        boolean showTip = hasRemain && ratio < 0.995f;
        float startDeg = 360f * (1f - ratio);
        float tipSpanDeg = Math.min(10f, Math.max(4f, 65f / Math.max(8f, bandOut)));

        for (int gy = -halfCells; gy < halfCells; gy++) {
            float dy = gy + 0.5f;
            float dySq = dy * dy;
            if (dySq > outerSq) {
                continue;
            }
            int y0 = cyi + gy * step;
            int y1 = y0 + step;
            int runCol = 0;
            int runStart = -halfCells;

            for (int gx = -halfCells; gx < halfCells; gx++) {
                float dx = gx + 0.5f;
                float distSq = dx * dx + dySq;
                int col;
                if (distSq > outerSq) {
                    col = 0;
                } else if (distSq >= bandOutSq) {
                    col = COL_INK;
                } else if (distSq <= coreOutSq) {
                    col = COL_CORE_TIMER;
                } else if (distSq < bandInSq) {
                    col = COL_INK;
                } else if (!hasRemain) {
                    col = COL_TIMER_TRACK;
                } else {
                    float cwDeg = (float) Math.toDegrees(Math.atan2(dx, -dy));
                    if (cwDeg < 0f) {
                        cwDeg += 360f;
                    }
                    if (cwDeg >= startDeg) {
                        if (showTip && cwDeg - startDeg <= tipSpanDeg) {
                            col = COL_TIMER_TIP;
                        } else {
                            float dist = (float) Math.sqrt(distSq);
                            col = (dist >= hiIn) ? COL_TIMER_HI : COL_TIMER_CYAN;
                        }
                    } else {
                        col = COL_TIMER_TRACK;
                    }
                }

                if (col != runCol) {
                    if (runCol != 0) {
                        g.fill(cxi + runStart * step, y0, cxi + gx * step, y1, runCol);
                    }
                    runCol = col;
                    runStart = gx;
                }
            }
            if (runCol != 0) {
                g.fill(cxi + runStart * step, y0, cxi + halfCells * step, y1, runCol);
            }
        }

        // 3) 环内剩余时间：白色大号粗体数字 + 右侧紧贴冰青小 "s"，整体严格居中
        float corePx = coreOut * step;
        String secStr = String.valueOf(Math.max(0, displaySec));
        float numH = corePx * (secStr.length() >= 2 ? 0.86f : 1.04f);
        float numW = BitmapFont.HP.width(secStr, numH);
        float unitScale = Math.max(0.65f, numH / 16.5f);
        float unitW = font.width("s") * unitScale;
        float gap = Math.max(0.5f, numH * 0.03f);
        float totalW = numW + gap + unitW;
        float startX = cxi - totalW * 0.5f;
        float numY = cyi - numH * 0.50f;

        BitmapFont.HP.drawOutlined(g, secStr, startX, numY, numH, ScreenChromeRenderer.TEXT_WHITE, COL_INK, false);

        PoseStack ps = g.pose();
        ps.pushPose();
        float unitX = startX + numW + gap;
        float unitY = numY + numH - 8.5f * unitScale;
        ps.translate(unitX, unitY, 0f);
        ps.scale(unitScale, unitScale, 1f);
        ScreenChromeRenderer.drawOutlinedString(g, font, "s", 0, 0, ScreenChromeRenderer.TEXT_CYAN, COL_INK);
        ps.popPose();

        // 4) 环正下方紧凑黑底像素标签（对齐 preview_extra .arena-timer-lbl）与挂机惩罚提示
        int belowY = cyi + halfCells * step + 3;
        if (label != null && !label.isEmpty()) {
            int lw = font.width(label);
            int padX = 5;
            int boxW = lw + padX * 2;
            int boxH = 11;
            int boxX = cxi - boxW / 2;
            ScreenChromeRenderer.drawBox(g, boxX, belowY, boxW, boxH, COL_TIMER_LBL_BG, COL_INK, 1);
            g.drawString(font, label, boxX + padX, belowY + 2, ScreenChromeRenderer.TEXT_CYAN, false);
            belowY += boxH + 2;
        }
        if (idlePenaltyStacks > 0) {
            int pct = Math.min(60, 20 * idlePenaltyStacks);
            String pen = "挂机 -" + pct + "%";
            int pw = font.width(pen);
            int padX = 4;
            int boxW = pw + padX * 2;
            int boxH = 11;
            int boxX = cxi - boxW / 2;
            ScreenChromeRenderer.drawBox(g, boxX, belowY, boxW, boxH, COL_TIMER_LBL_BG, COL_INK, 1);
            g.drawString(font, pen, boxX + padX, belowY + 2, 0xFFFFB266, false);
        }
    }

    // ==================================================================
    // 像素圆硬投影与色彩工具
    // ==================================================================

    /** 绘制中心对称像素阶梯实心圆阴影（逐行水平合并绘制）。 */
    private static void drawPixelDiscShadow(GuiGraphics g, int cxi, int cyi, int halfCells, int step, int argb) {
        float outerSq = (float) halfCells * halfCells;
        for (int gy = -halfCells; gy < halfCells; gy++) {
            float dy = gy + 0.5f;
            float remSq = outerSq - dy * dy;
            if (remSq <= 0f) {
                continue;
            }
            int span = (int) Math.floor((float) Math.sqrt(remSq) + 0.5f);
            if (span <= 0) {
                continue;
            }
            int clamped = Math.min(halfCells, span);
            int y0 = cyi + gy * step;
            g.fill(cxi - clamped * step, y0, cxi + clamped * step, y0 + step, argb);
        }
    }

    private static int lerpArgb(int c0, int c1, float t) {
        float k = Math.max(0f, Math.min(1f, t));
        int a = Math.round(((c0 >>> 24) & 0xFF) + (((c1 >>> 24) & 0xFF) - ((c0 >>> 24) & 0xFF)) * k);
        int r = Math.round(((c0 >> 16) & 0xFF) + (((c1 >> 16) & 0xFF) - ((c0 >> 16) & 0xFF)) * k);
        int g = Math.round(((c0 >> 8) & 0xFF) + (((c1 >> 8) & 0xFF) - ((c0 >> 8) & 0xFF)) * k);
        int b = Math.round((c0 & 0xFF) + ((c1 & 0xFF) - (c0 & 0xFF)) * k);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
