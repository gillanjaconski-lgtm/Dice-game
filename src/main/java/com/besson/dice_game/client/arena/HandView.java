package com.besson.dice_game.client.arena;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.api.card.CardKind;
import com.besson.dice_game.battle.BattleHand;
import com.besson.dice_game.battle.BattleState;
import com.besson.dice_game.card.CardDef;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.registries.DeferredItem;
import org.lwjgl.opengl.GL11;

/**
 * 手牌渲染：扇形排布、悬停放大、拖动、打出渐隐、可用描边。
 */
public final class HandView {

    /** 卡面有效区宽高比（素材 88x128） */
    public static final float CARD = 88f / 128f;

    private static final ResourceLocation TEX_COST_SWORD =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "textures/gui/arena3/cost_sword.png");
    private static final ResourceLocation TEX_COST_SHIELD =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "textures/gui/arena3/cost_shield.png");

    private final BattleState S;
    private final BattleHand hand;
    private final ArenaFx fx;

    public HandView(BattleState state, BattleHand hand, ArenaFx fx) {
        this.S = state;
        this.hand = hand;
        this.fx = fx;
    }

    public int width;
    public int height;

    /** 界面尺寸（渲染前同步） */
    public void resize(int w, int h) {
        this.width = w;
        this.height = h;
    }

    public float[] cardCenter(int idx, int n) {
        float cardH = Math.min(width * 0.165f, height * 0.295f);
        float cardW = cardH * CARD;
        float baseY = height * 0.855f;
        float mid = (n - 1) / 2f;
        // 居中排布，在左下角能量圆环与右下角「准备！」按钮之间自适应收拢（1..11 张均不重叠）
        float maxSpan = Math.min(cardW * 0.85f, (width * 0.42f) / Math.max(1, n - 1));
        float dx = (idx - mid) * maxSpan;
        float drop = (float) Math.pow(Math.abs(idx - mid), 2) * cardH * 0.016f;
        float angle = (idx - mid) * 5.5f;
        return new float[]{width * 0.50f + dx, baseY + drop, cardW, cardH, angle};
    }

    public int handIndexAt(double mx, double my) {
        int n = hand.size();
        for (int i = n - 1; i >= 0; i--) {
            float[] c = cardCenter(i, n);
            if (mx >= c[0] - c[2] / 2f && mx <= c[0] + c[2] / 2f
                    && my >= c[1] - c[3] / 2f && my <= c[1] + c[3] / 2f) {
                return i;
            }
        }
        return -1;
    }

    public void drawHand(GuiGraphics g, int mx, int my) {
        int n = hand.size();
        int hover = S.dragIdx < 0 ? handIndexAt(mx, my) : -1;

        for (int i = 0; i < n; i++) {
            if (i == hover || i == S.dragIdx) {
                continue;
            }
            drawHandCard(g, hand.card(i), i, n, 1f, 0f, 1f);
        }
        if (hover >= 0) {
            drawHandCard(g, hand.card(hover), hover, n, 1.24f, -0.10f, 1f);
        }
        if (S.dragIdx >= 0 && S.dragIdx < n) {
            BattleHand.HandCard dragged = hand.card(S.dragIdx);
            float[] c = cardCenter(S.dragIdx, n);
            drawCardItem(g, dragged.stack, dragged.def, (float) S.dragX, (float) S.dragY, 0f,
                    c[3] * 1.24f, 1f, true);
        }


        // 已打出的完整物品模型在落点放大、闪白并淡出；不再绘制打牌专用四散星光。
        long now = System.nanoTime();
        for (BattleHand.FadingCard f : hand.fading) {
            float k = Math.max(0f, Math.min(1f, (now - f.start) / 1_000_000_000f / 0.22f));
            if (k < 1f) {
                float sc = 1f + 0.16f * k;
                float alpha = 1f - k;
                drawCardItem(g, f.stack, f.def, f.x, f.y, 0f, f.h * sc, alpha, true);
                int whiteAlpha = Math.round(150f * k * alpha);
                if (whiteAlpha > 0) {
                    int w = Math.round(f.w * sc);
                    int h = Math.round(f.h * sc);
                    g.fill(Math.round(f.x - w / 2f), Math.round(f.y - h / 2f),
                            Math.round(f.x + w / 2f), Math.round(f.y + h / 2f),
                            (whiteAlpha << 24) | 0xFFFFFF);
                }
            }
        }
    }

    public void drawHandCard(GuiGraphics g, BattleHand.HandCard c, int idx, int n,
                              float scale, float liftFrac, float alpha) {
        float[] p = cardCenter(idx, n);
        float cx = p[0];
        float cy = p[1] + p[3] * liftFrac;
        float ang = p[4];
        float sc = scale;
        // 入场动画：从屏幕中央飞到扇形位置
        long born = c.born != 0L ? c.born : S.dealStart;
        if (born == 0L) {
            drawCardItem(g, c.stack, c.def, p[0], p[1] + p[3] * liftFrac, p[4], p[3] * scale, alpha,
                    hand.canAfford(idx));
            return;
        }
        float age = (System.nanoTime() - born) / 1_000_000_000f;
        if (age < 0.20f) {
            float k = age / 0.20f;
            k = 1f - (1f - k) * (1f - k);   // ease out
            float sx = width * 0.5f;
            float sy = height * 0.52f;
            cx = sx + (cx - sx) * k;
            cy = sy + (cy - sy) * k;
            ang = ang * k;
            sc *= 0.55f + 0.45f * k;
        }
        drawCardItem(g, c.stack, c.def, cx, cy, ang, p[3] * sc, alpha, hand.canAfford(idx));
    }

    /** 兼容入口：按 CardDef 解析对应物品栈后走物品模型渲染。 */
    public void drawCardTexture(GuiGraphics g, CardDef def, float cx, float cy,
                                 float angle, float contentH, float alpha, boolean usable) {
        drawCardItem(g, resolveCardStack(def), def, cx, cy, angle, contentH, alpha, usable);
    }

    /**
     * 渲染手牌：优先走 ItemStack 的真实物品模型（GuiGraphics.renderItem），
     * 确保星斗场手牌与背包/手持四层卡牌模型 1:1 一致；仅在未注册物品时回退旧贴图。
     */
    public void drawCardItem(GuiGraphics g, ItemStack stack, CardDef def, float cx, float cy,
                              float angle, float contentH, float alpha, boolean usable) {
        if (alpha <= 0.01f) {
            return;
        }
        ItemStack renderStack = (stack != null && !stack.isEmpty()) ? stack : resolveCardStack(def);
        float contentW = contentH * CARD;
        PoseStack ps = g.pose();

        // 先刷出前面已提交的 2D 图层，再清深度缓冲：保证扇形叠放按绘制顺序遮挡，
        // 避免底层牌的图标/前景层透过上层牌穿出，同时单张牌内部四层正常做深度排序。
        g.flush();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);

        ps.pushPose();
        ps.translate(cx, cy, 0f);
        ps.mulPose(Axis.ZP.rotationDegrees(angle));
        if (!renderStack.isEmpty()) {
            float itemScale = contentH / 16f;
            ps.pushPose();
            // 只缩放 X/Y，保持 Z=1f（renderItem 内部固定平移 z=150），防止放大后越出正交视锥
            ps.scale(itemScale, itemScale, 1f);
            g.setColor(1f, 1f, 1f, alpha);
            g.renderItem(renderStack, -8, -8);
            g.setColor(1f, 1f, 1f, 1f);
            ps.popPose();
            // 清掉物品写入的 z=150 深度值，确保后续描边/粒子/HUD 正常叠画在手牌上方
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        } else if (def != null) {
            int draw = Math.round(contentH);
            ResourceLocation tex = ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID,
                    "textures/item/card/layer/base.png");
            g.setColor(1f, 1f, 1f, alpha);
            g.blit(tex, -draw / 2, -draw / 2, 0f, 0f, draw, draw, draw, draw);
            g.setColor(1f, 1f, 1f, 1f);
        }
        if (usable) {
            int a = Math.max(0, Math.min(255, Math.round(alpha * 255f)));
            int col = (a << 24) | 0x007FD8FF;
            int t = Math.max(1, Math.round(contentW / 70f));
            int x0 = Math.round(-contentW / 2);
            int x1 = Math.round(contentW / 2);
            int y0 = Math.round(-contentH / 2);
            int y1 = Math.round(contentH / 2);
            int r = Math.round(contentW * 0.10f);   // 卡牌圆角半径
            roundedOutline(g, x0, y0, x1, y1, r, t, col);
            g.flush();
        }
        if (def != null) {
            int effectiveCost = hand.cardCost(def);
            if (effectiveCost > 0 && (def.type() == CardKind.ATTACK || def.type() == CardKind.DEFENSE)) {
                drawCombatCostIcons(g, def.type() == CardKind.ATTACK ? TEX_COST_SWORD : TEX_COST_SHIELD,
                        effectiveCost, contentW, contentH, alpha);
            }
            if (effectiveCost < def.cost()) {
                drawReducedCostBadge(g, effectiveCost, contentW, contentH, alpha);
            }
        }
        ps.popPose();
    }

    /**
     * 在战斗牌（攻击/防御）下方灰色区域内横向居中绘制耗能图标（红剑 / 蓝盾）。
     * 下方灰区范围 y ∈ [+0.125h, +0.4375h]，中心 cy = +0.28125h，内框宽 0.80w。
     */
    private static void drawCombatCostIcons(GuiGraphics g, ResourceLocation tex, int count,
                                            float contentW, float contentH, float alpha) {
        if (count <= 0 || alpha <= 0.01f) {
            return;
        }
        float maxW = contentW * 0.80f;
        float availH = contentH * 0.3125f; // 0.4375f - 0.125f
        float centerY = contentH * 0.28125f;

        // 1~3 费舒展显示；4~5 费及以上自动微缩尺寸与间距确保严格不越界
        float baseSize = Math.min(availH * 0.68f, contentW * 0.23f);
        float gapRatio = count <= 3 ? 0.14f : 0.06f;
        float iconSize = baseSize;
        float gap = iconSize * gapRatio;
        float totalW = count * iconSize + Math.max(0, count - 1) * gap;
        if (totalW > maxW) {
            float denom = count + Math.max(0, count - 1) * gapRatio;
            iconSize = maxW / denom;
            gap = iconSize * gapRatio;
            totalW = count * iconSize + Math.max(0, count - 1) * gap;
        }

        float startX = -totalW * 0.5f;
        float topY = centerY - iconSize * 0.5f;
        float scale = iconSize / 16f;

        PoseStack ps = g.pose();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        g.setColor(1f, 1f, 1f, alpha);
        for (int i = 0; i < count; i++) {
            float ix = startX + i * (iconSize + gap);
            ps.pushPose();
            ps.translate(ix, topY, 0f);
            ps.scale(scale, scale, 1f);
            g.blit(tex, 0, 0, 0f, 0f, 16, 16, 16, 16);
            ps.popPose();
        }
        g.setColor(1f, 1f, 1f, 1f);
        RenderSystem.disableBlend();
        g.flush();
    }

    /** 卡牌触发减费被动（如太刀侍卫居合斩 4→3）时，在卡面左上角叠加醒目减费角标。 */
    private static void drawReducedCostBadge(GuiGraphics g, int cost, float contentW, float contentH, float alpha) {
        int a = Math.max(0, Math.min(255, Math.round(alpha * 255f)));
        if (a <= 4) {
            return;
        }
        var font = Minecraft.getInstance().font;
        String text = Integer.toString(cost);
        float textScale = Math.max(0.75f, contentH / 86f);
        int textW = font.width(text);
        int padX = Math.max(3, Math.round(contentW * 0.055f));
        int padY = Math.max(2, Math.round(contentH * 0.025f));
        int boxW = Math.round(textW * textScale) + padX * 2;
        int boxH = Math.round(font.lineHeight * textScale) + padY * 2;
        int x0 = Math.round(-contentW * 0.44f);
        int y0 = Math.round(-contentH * 0.46f);
        int x1 = x0 + boxW;
        int y1 = y0 + boxH;
        int bgAlpha = Math.round(a * 0.85f);
        g.fill(x0, y0, x1, y1, (bgAlpha << 24) | 0x00102A1E);
        g.fill(x0, y0, x1, y0 + 1, (a << 24) | 0x0055FF88);
        g.fill(x0, y1 - 1, x1, y1, (a << 24) | 0x0055FF88);
        g.fill(x0, y0, x0 + 1, y1, (a << 24) | 0x0055FF88);
        g.fill(x1 - 1, y0, x1, y1, (a << 24) | 0x0055FF88);

        PoseStack ps = g.pose();
        ps.pushPose();
        float tx = x0 + (boxW - textW * textScale) * 0.5f;
        float ty = y0 + (boxH - font.lineHeight * textScale) * 0.5f + 0.5f;
        ps.translate(tx, ty, 0f);
        ps.scale(textScale, textScale, 1f);
        g.drawString(font, text, 0, 0, (a << 24) | 0x0066FF99, true);
        ps.popPose();
        g.flush();
    }

    private static ItemStack resolveCardStack(CardDef def) {
        if (def == null) {
            return ItemStack.EMPTY;
        }
        DeferredItem<Item> holder = DiceGameMod.cardItem(def.id());
        return holder != null ? new ItemStack(holder.get()) : ItemStack.EMPTY;
    }

    public void roundedOutline(GuiGraphics g, int x0, int y0, int x1, int y1, int r, int t, int col) {
        g.fill(x0 + r, y0, x1 - r, y0 + t, col);
        g.fill(x0 + r, y1 - t, x1 - r, y1, col);
        g.fill(x0, y0 + r, x0 + t, y1 - r, col);
        g.fill(x1 - t, y0 + r, x1, y1 - r, col);
        int steps = 12;
        for (int i = 0; i <= steps; i++) {
            double a = Math.PI / 2 * i / steps;
            int dx = (int) Math.round(r * (1 - Math.cos(a)));
            int dy = (int) Math.round(r * (1 - Math.sin(a)));
            g.fill(x0 + dx, y0 + dy, x0 + dx + t, y0 + dy + t, col);
            g.fill(x1 - dx - t, y0 + dy, x1 - dx, y0 + dy + t, col);
            g.fill(x0 + dx, y1 - dy - t, x0 + dx + t, y1 - dy, col);
            g.fill(x1 - dx - t, y1 - dy - t, x1 - dx, y1 - dy, col);
        }
    }
}
