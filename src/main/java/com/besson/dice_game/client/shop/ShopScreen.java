package com.besson.dice_game.client.shop;

import java.util.UUID;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.lwjgl.glfw.GLFW;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.api.card.CardKind;
import com.besson.dice_game.card.CardDef;
import com.besson.dice_game.card.CardDefs;
import com.besson.dice_game.client.UiSound;
import com.besson.dice_game.client.chip.ChipClientState;
import com.besson.dice_game.client.render.ScreenChromeRenderer;
import com.besson.dice_game.client.render.CoinAmountRenderer;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.net.ShopBuyPayload;
import com.besson.dice_game.net.ShopOpenPayload;
import com.besson.dice_game.shop.ShopManager;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 卡牌商店（统一像素风格定稿版）。
 *
 * <ul>
 *   <li>居中像素棋盘格底板 + 居中贴顶粉红标题牌 + 右上角放大金币；</li>
 *   <li>取消 6 张上限：横向单排无框大卡牌展示（少卡居中，超宽支持左键水平拖动、滚轮与细玫红滚动条）；</li>
 *   <li>取消槽位卡框，放大卡牌 1:1 物品模型展示，卡名置卡面下方，下方无黑底金币价签（折扣原价灰字删线 + 右侧亮金现价）；</li>
 *   <li>新会话入场在面板展开至 50% 时，卡牌由背面（180°）从左到右错峰 3D 翻面至正面（0°）并伴随翻面音效；</li>
 *   <li>悬停仅微放大卡面并高亮卡名，多选仅保留贴合卡面的清晰亮绿描边（无浅色幕布、无上移），命中区严格贴合实际卡面；</li>
 *   <li>底部统一尺寸按钮：「离开 / 购买！」对称居中，「转账」右对齐并保留会话切换至 {@link TransferScreen}。</li>
 * </ul>
 */
public final class ShopScreen extends Screen {

    /** 一张货架商品 */
    public record Card(String id, int count, int price, boolean sold) {
        public Card(String id, int price, boolean sold) {
            this(id, 1, price, sold);
        }
    }

    private static final double DRAG_THRESHOLD = 4.0;

    /** 卡牌出场 3D 翻面动画参数（单位：秒） */
    private static final float FLIP_START_DELAY_SEC = ShopIntro.DURATION * 0.5f;
    private static final float FLIP_STAGGER_SEC = 0.07f;
    private static final float FLIP_DURATION_SEC = 0.28f;
    private static final float FLIP_PEAK_ZOOM_ADD = 0.12f;

    private static ShopScreen instance;

    private List<Card> cards = new ArrayList<>();
    private UUID sessionId;
    private int coins;
    private int selected = -1;
    private final Set<Integer> picked = new TreeSet<>();

    /** 卡牌翻面会话状态（仅首次打开商店初始化一次，转账切回与购买刷新均不重置） */
    private long flipOriginNs;
    private final Set<Integer> flipSoundPlayed = new HashSet<>();

    /** 横向滚动与拖动状态 */
    private double scrollX;
    private boolean draggingShelf;
    private boolean movedWhileDrag;
    private double dragStartMouseX;
    private double dragStartScrollX;

    private final ShopCountdown countdown = new ShopCountdown();
    private boolean closed;
    /** 换页到转账界面时不通知服务端关闭会话 */
    private boolean handoff;

    public ShopScreen() {
        super(Component.translatable("gui.dice_game.card_shop"));
    }

    /** 转账页与货架共用同一截止时间和最后 5 秒提示。 */
    ShopCountdown sessionCountdown() {
        return countdown;
    }

    // ==================================================================
    // 服务端交互
    // ==================================================================

    public static void openFromServer(ShopOpenPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof ShopScreen screen) {
            screen.apply(payload);
            return;
        }
        ShopScreen screen = new ShopScreen();
        screen.apply(payload);
        instance = screen;
        com.besson.dice_game.client.UiTakeover.open(screen);
    }

    public static void refresh(ShopOpenPayload payload) {
        if (Minecraft.getInstance().screen instanceof ShopScreen screen) {
            screen.apply(payload);
        }
    }

    private void apply(ShopOpenPayload payload) {
        if (!payload.sessionId().equals(sessionId)) {
            TransferScreen.clear();
            countdown.reset();
        }
        this.sessionId = payload.sessionId();
        List<Card> list = new ArrayList<>(payload.quotes().size());
        for (ShopOpenPayload.Quote quote : payload.quotes()) {
            list.add(new Card(quote.id(), quote.count(), quote.price(), quote.sold()));
        }
        applyCards(list, payload.coins());
    }

    private void applyCards(List<Card> list, int coins) {
        this.cards = list;
        this.coins = coins;
        picked.removeIf(i -> i < 0 || i >= list.size() || list.get(i).sold());
        if (selected >= list.size() || (selected >= 0 && list.get(selected).sold())) {
            selected = -1;
        }
        if (selected < 0 && !picked.isEmpty()) {
            selected = picked.iterator().next();
        }
    }

    // ==================================================================
    // 生命周期
    // ==================================================================

    @Override
    protected void init() {
        handoff = false;
        if (!closed) {
            ShopIntro.begin(this);
            if (flipOriginNs == 0L) {
                flipOriginNs = System.nanoTime();
                flipSoundPlayed.clear();
            }
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        notifyClosed();
        super.onClose();
    }

    @Override
    public void removed() {
        notifyClosed();
        super.removed();
    }

    private void notifyClosed() {
        if (handoff) {
            return;
        }
        if (closed) {
            return;
        }
        closed = true;
        instance = null;
        com.besson.dice_game.net.ClientNet.send(
                new com.besson.dice_game.net.ShopClosePayload());
    }

    @Override
    protected void renderBlurredBackground(float partialTick) {
        // 禁用 1.21.1 模糊后处理，保持清晰像素边缘
    }

    // ==================================================================
    // 几何布局（屏幕严格水平/垂直居中，自适应分辨率）
    // ==================================================================

    private record Layout(int px, int py, int pw, int ph,
                          int hdrBottom,
                          int viewX, int viewY, int viewW, int viewH,
                          int cardW, int cardBoxH, int priceH, int cardGap, int padX,
                          int scrollBarY,
                          int infoX, int infoY, int infoW, int infoH,
                          int leaveX, int buyX, int xferX, int btnY, int btnW, int btnH) {
    }

    private Layout computeLayout() {
        int pw = Mth.clamp((int) (width * 0.80f), 320, 488);
        int ph = Mth.clamp((int) (height * 0.82f), 218, 286);
        int px = (width - pw) / 2;
        int py = (height - ph) / 2;
        int hdrBottom = py + 3 + 32;

        int pad = 12;
        int innerX = px + pad;
        int innerW = pw - pad * 2;

        int btnH = Mth.clamp(ph / 10, 20, 26);
        int btnW = Mth.clamp(Math.round(ScreenChromeRenderer.STD_BTN_W * (btnH / 32f)), 74, 102);
        int btnGap = 14;
        int btnY = py + ph - pad - btnH;
        // 下方紧凑说明框（略收紧高度以给上方卡牌框留出更充裕的内边距空间）
        int infoH = Mth.clamp(ph / 6, 34, 44);
        int infoY = btnY - infoH - 6;

        // 货架区位于顶栏与说明框之间
        int viewX = innerX;
        int viewY = hdrBottom + 4;
        int scrollBarH = 5;
        int viewH = Math.max(94, infoY - viewY - scrollBarH - 4);
        int scrollBarY = viewY + viewH + 2;

        int priceH = 14;
        int topPad = 6;
        int cardBoxH = Math.max(72, viewH - priceH - topPad - 2);
        int nameH = 11;
        // 无卡框方案：将纵向空间充分留给放大后的卡牌物品模型，列宽贴合卡面比例并兼顾卡名/价签
        int artSide = Math.max(54, cardBoxH - nameH - 4);
        int cardW = Mth.clamp(Math.round(artSide * 0.80f), 60, 96);
        int cardGap = 8;
        int padX = 10;
        // 底部按钮：离开 / 购买！对称居中，转账严格右对齐内容右缘
        int cx = px + pw / 2;
        int leaveX = cx - btnGap / 2 - btnW;
        int buyX = cx + btnGap / 2;
        int xferX = innerX + innerW - btnW;
        // 极窄屏防购买与转账碰撞：微左移离开与购买
        if (buyX + btnW + 8 > xferX) {
            int shift = (buyX + btnW + 8) - xferX;
            leaveX = Math.max(innerX, leaveX - shift);
            buyX = leaveX + btnW + Math.max(6, btnGap - 4);
        }

        return new Layout(px, py, pw, ph, hdrBottom,
                viewX, viewY, innerW, viewH,
                cardW, cardBoxH, priceH, cardGap, padX,
                scrollBarY,
                innerX, infoY, innerW, infoH,
                leaveX, buyX, xferX, btnY, btnW, btnH);
    }

    private double shelfContentWidth(Layout L) {
        int n = cards.size();
        if (n <= 0) {
            return 0;
        }
        return L.padX * 2.0 + n * (double) L.cardW + Math.max(0, n - 1) * (double) L.cardGap;
    }

    private double maxScrollX(Layout L) {
        return Math.max(0.0, shelfContentWidth(L) - L.viewW);
    }

    private void clampScroll(Layout L) {
        double max = maxScrollX(L);
        if (scrollX < 0.0) {
            scrollX = 0.0;
        } else if (scrollX > max) {
            scrollX = max;
        }
    }

    private int cardScreenX(Layout L, int idx) {
        double cw = shelfContentWidth(L);
        double startX = cw <= L.viewW
                ? (L.viewX + (L.viewW - cw) * 0.5 + L.padX)
                : (L.viewX + L.padX - scrollX);
        return (int) Math.round(startX + idx * (double) (L.cardW + L.cardGap));
    }

    private int cardAt(Layout L, double mx, double my) {
        if (!ScreenChromeRenderer.hit(mx, my, L.viewX, L.viewY, L.viewW, L.viewH)) {
            return -1;
        }
        int cardY = L.viewY + 6;
        for (int i = 0; i < cards.size(); i++) {
            int cx = cardScreenX(L, i);
            int[] face = cardFaceRect(cx, cardY, L.cardW, L.cardBoxH);
            if (ScreenChromeRenderer.hit(mx, my, face[0], face[1], face[2], face[3])) {
                return i;
            }
        }
        return -1;
    }

    // ==================================================================
    // 渲染
    // ==================================================================

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        renderBackground(g, mx, my, partial);
        Layout L = computeLayout();
        clampScroll(L);

        float[] introRect = new float[]{L.px, L.py, L.pw, L.ph};
        boolean pushed = ShopIntro.push(g, this, introRect);

        // 1) 像素棋盘格底板 + 居中贴顶粉红标题 + 右上角放大金币
        ScreenChromeRenderer.drawCheckerPanel(g, L.px, L.py, L.pw, L.ph);
        ScreenChromeRenderer.drawShopHeader(g, font, L.px, L.py, L.pw, getTitle().getString(), coins);

        // 2) 横向单排无框放大卡牌（无 6 张上限，可左键拖动与滚轮）
        int hoveredIdx = draggingShelf ? -1 : cardAt(L, mx, my);
        int cardY = L.viewY + 6;
        long nowNs = System.nanoTime();
        g.enableScissor(L.viewX, L.viewY, L.viewX + L.viewW, L.viewY + L.viewH);
        for (int i = 0; i < cards.size(); i++) {
            int cx = cardScreenX(L, i);
            if (cx + L.cardW < L.viewX - 24 || cx > L.viewX + L.viewW + 24) {
                continue;
            }
            drawCardSlot(g, L, i, cx, cardY, i == hoveredIdx, nowNs);
        }
        // 第二遍在 3D 物品批刷新后于 Z=200 层绘制「已售空」浮层，确保遮罩与文字稳居最上层
        g.flush();
        String soldText = com.besson.dice_game.data.Lang.t("text.dice_game.shopscreen.3");
        int soldW = font.width(soldText);
        g.pose().pushPose();
        g.pose().translate(0f, 0f, 200f);
        for (int i = 0; i < cards.size(); i++) {
            if (!cards.get(i).sold()) {
                continue;
            }
            int cx = cardScreenX(L, i);
            if (cx + L.cardW < L.viewX - 24 || cx > L.viewX + L.viewW + 24) {
                continue;
            }
            int[] face = cardFaceRect(cx, cardY, L.cardW, L.cardBoxH);
            g.fill(face[0], face[1], face[0] + face[2], face[1] + face[3], 0x8C000000);
            int tx = cx + (L.cardW - soldW) / 2;
            int ty = face[1] + (face[3] - 8) / 2;
            ScreenChromeRenderer.drawOutlinedString(g, font, soldText, tx, ty,
                    ScreenChromeRenderer.TEXT_SOFT, ScreenChromeRenderer.INK);
        }
        g.pose().popPose();
        g.disableScissor();
        // 水平细玫红滚动条（仅超出视口宽时绘制）
        double maxSc = maxScrollX(L);
        if (maxSc > 0.5) {
            float ratio = (float) (L.viewW / shelfContentWidth(L));
            ScreenChromeRenderer.drawScrollbarH(g, L.viewX, L.scrollBarY, L.viewW, 4,
                    (float) scrollX, (float) maxSc, ratio);
        }

        // 3) 紧凑卡牌详情栏（显示悬停或最近选中的卡牌说明）
        int infoIdx = hoveredIdx >= 0 ? hoveredIdx : selected;
        drawInfoBox(g, L, infoIdx);

        // 4) 底部按钮：离开（蓝） / 购买！（粉）对称居中，转账（黄）右对齐
        ScreenChromeRenderer.drawButton(g, font, Component.translatable("gui.dice_game.shop_leave").getString(),
                L.leaveX, L.btnY, L.btnW, L.btnH,
                mx, my, true, ScreenChromeRenderer.BtnStyle.BLUE);

        int total = pickedTotalPrice();
        String buyLabel = Component.translatable("gui.dice_game.shop_buy").getString();
        boolean canBuy = !picked.isEmpty() && Coins.isButtonLit(coins, total, ChipClientState.isQueen());
        if (picked.isEmpty()) {
            ScreenChromeRenderer.drawButton(g, font, buyLabel,
                    L.buyX, L.btnY, L.btnW, L.btnH,
                    mx, my, false, ScreenChromeRenderer.BtnStyle.PINK);
        } else {
            ScreenChromeRenderer.drawPriceButton(g, font, buyLabel, total,
                    L.buyX, L.btnY, L.btnW, L.btnH,
                    mx, my, canBuy, ScreenChromeRenderer.BtnStyle.PINK);
        }

        ScreenChromeRenderer.drawButton(g, font, Component.translatable("text.dice_game.transfer.tab_transfer").getString(),
                L.xferX, L.btnY, L.btnW, L.btnH,
                mx, my, true, ScreenChromeRenderer.BtnStyle.YELLOW);

        if (pushed) {
            ShopIntro.pop(g);
        }
        // 5) 屏幕最底部统一 75s 倒计时像素进度条（位于面板之外，给按钮腾出下对齐空间）
        if (!countdown.render(g, width, height)) {
            onClose();
        }
    }

    private void drawCardSlot(GuiGraphics g, Layout L, int idx, int x, int y, boolean hover, long nowNs) {
        Card c = cards.get(idx);
        boolean isPicked = picked.contains(idx);
        int w = L.cardW;
        int h = L.cardBoxH;

        // 计算出场 3D 翻面进度：商店展开到 50% 时开始，从左到右错峰 180° → 0° 并叠加透视微放大
        float elapsed = flipOriginNs == 0L
                ? FLIP_DURATION_SEC
                : (nowNs - flipOriginNs) / 1_000_000_000.0f - (FLIP_START_DELAY_SEC + idx * FLIP_STAGGER_SEC);
        float angleDeg;
        float flipZoom;
        if (elapsed < 0f) {
            angleDeg = 180f;
            flipZoom = 1.0f;
        } else {
            if (flipSoundPlayed.add(idx) && elapsed < FLIP_DURATION_SEC + 0.15f) {
                UiSound.play(DiceGameMod.SND_UI_CARD_FLIP.get(), 1.0f, 2.0f);
            }
            float rawFlip = Mth.clamp(elapsed / FLIP_DURATION_SEC, 0f, 1f);
            float inv = 1f - rawFlip;
            float eased = 1f - inv * inv * inv;
            angleDeg = 180f * (1f - eased);
            flipZoom = 1.0f + FLIP_PEAK_ZOOM_ADD * (float) Math.sin(Math.PI * rawFlip);
        }
        boolean faceUp = angleDeg < 90f;

        // 取消选中与悬停上移，所有卡牌底边与中心严格齐平
        int lift = 0;
        float hoverZoom = (faceUp && !c.sold() && hover) ? 1.06f
                : ((faceUp && !c.sold() && isPicked) ? 1.03f : 1.0f);
        float totalZoom = hoverZoom * flipZoom;
        int drawY = y - lift;

        int[] art = cardArtRect(x, drawY, w, h);
        int artSide = art[2];
        float artCenterX = art[0] + artSide * 0.5f;
        float artCenterY = art[1] + artSide * 0.5f;

        // 翻过 90° 后选中态仅保留贴合卡面的 2px 亮绿描边，彻底去除悬停/选中浅色幕布
        if (faceUp && !c.sold() && isPicked) {
            int[] face = cardFaceRect(x, drawY, w, h);
            int fw = Math.round(face[2] * totalZoom);
            int fh = Math.round(face[3] * totalZoom);
            int fx = Math.round(artCenterX - fw * 0.5f);
            int fy = Math.round(artCenterY - fh * 0.5f);
            ScreenChromeRenderer.drawBorder(g, fx - 2, fy - 2, fw + 4, fh + 4, ScreenChromeRenderer.LIME, 2);
        }

        // 3D 卡牌物品模型（以卡面中心为锚点旋转缩放，兼容货架 scissor 裁切）
        ItemStack stack = stackOf(c.id(), c.count());
        if (!stack.isEmpty()) {
            renderCard3D(g, stack, artCenterX, artCenterY, artSide * totalZoom, angleDeg, c.sold());
        }

        // 翻过 90° 后再显示 xN 数量角标，抬升至 Z=200 避免被 3D 卡面遮挡
        if (faceUp && c.count() > 1) {
            int[] face = cardFaceRect(x, drawY, w, h);
            String quantity = "x" + c.count();
            int quantityX = face[0] + face[2] - font.width(quantity) - 2;
            int quantityY = face[1] + face[3] - 10;
            g.pose().pushPose();
            g.pose().translate(0f, 0f, 200f);
            g.fill(quantityX - 2, quantityY - 1, quantityX + font.width(quantity) + 2, quantityY + 9, 0xCC20202A);
            g.drawString(font, quantity, quantityX, quantityY, ScreenChromeRenderer.TEXT_GOLD, true);
            g.pose().popPose();
        }

        // 卡名直接带描边居中位于卡面下方（无卡框、无分割线）
        int nameH = 11;
        int nameY = y + h - nameH + 1;
        CardDef def = CardDefs.byId(c.id());
        String name = def != null ? def.cn()
                : ((CardDefs.NS + "blank_card").equals(c.id())
                        ? Component.translatable("item.dice_game.blank_card").getString() : c.id());
        String shownName = trimToWidth(name, w + 4);
        int nameCol = c.sold() ? ScreenChromeRenderer.TEXT_MUTED
                : (isPicked ? ScreenChromeRenderer.LIME
                        : (hover ? ScreenChromeRenderer.TEXT_WHITE : ScreenChromeRenderer.TEXT_SOFT));
        ScreenChromeRenderer.drawOutlinedString(g, font, shownName,
                x + (w - font.width(shownName)) / 2, nameY, nameCol, ScreenChromeRenderer.INK);

        // 下方无黑底金币价签（含折扣原价灰字带删除线 + 亮金现价）
        int origPrice = c.price() < ShopManager.BASE_PRICE ? ShopManager.BASE_PRICE : 0;
        CoinAmountRenderer.drawPriceCentered(g, font, x + w / 2, y + h + 3, c.price(), origPrice);
    }

    /**
     * 以 3D 物品形式绘制货架卡牌并支持绕 Y 轴翻面（180° 背面 → 0° 正面）。
     *
     * <p>渲染管线严格对齐 {@link ChipShopScreen} 的 3D 翻面实现，调用前后 flush 批次
     * 以兼容外层 {@code enableScissor} 裁切与已售空变暗染色。</p>
     */
    private static void renderCard3D(GuiGraphics g, ItemStack stack, float centerX, float centerY,
                                     float drawScale, float angleDeg, boolean sold) {
        Minecraft mc = Minecraft.getInstance();
        BakedModel model = mc.getItemRenderer().getModel(stack, mc.level, mc.player, 0);
        boolean flatLight = !model.usesBlockLight();

        g.flush();
        if (sold) {
            g.setColor(0.60f, 0.60f, 0.60f, 0.42f);
        }
        PoseStack pose = g.pose();
        pose.pushPose();
        // Z = 150 对齐原版 GuiGraphics.renderItem 基准，避免翻面时穿底板或盖顶层提示
        pose.translate(centerX, centerY, 150.0F);
        pose.scale(drawScale, -drawScale, drawScale);
        if (Math.abs(angleDeg) > 0.001f) {
            pose.mulPose(Axis.YP.rotationDegrees(angleDeg));
        }

        RenderSystem.enableDepthTest();
        if (flatLight) {
            Lighting.setupForFlatItems();
        }
        try {
            mc.getItemRenderer().renderStatic(stack, ItemDisplayContext.GUI,
                    LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY,
                    pose, g.bufferSource(), mc.level, 0);
            g.flush();
        } finally {
            if (flatLight) {
                Lighting.setupFor3DItems();
            }
            pose.popPose();
            if (sold) {
                g.setColor(1f, 1f, 1f, 1f);
            }
        }
    }

    /** 计算放大后卡牌 1:1 物品模型绘制区域 [x, y, side]。 */
    private static int[] cardArtRect(int x, int drawY, int w, int h) {
        int nameH = 11;
        int botGap = 3;
        int side = Math.max(48, h - nameH - botGap);
        int ax = x + (w - side) / 2;
        int ay = drawY + Math.max(0, (h - nameH - botGap - side) / 2);
        return new int[]{ax, ay, side};
    }

    /** 计算卡牌在 1:1 物品模型内部实际可见卡面矩形 [x, y, w, h]（88:128 比例）。 */
    private static int[] cardFaceRect(int x, int drawY, int w, int h) {
        int[] art = cardArtRect(x, drawY, w, h);
        int side = art[2];
        int faceW = Math.max(24, Math.round(side * (88f / 128f)));
        int fx = art[0] + (side - faceW) / 2;
        return new int[]{fx, art[1], faceW, side};
    }
    private void drawInfoBox(GuiGraphics g, Layout L, int index) {
        ScreenChromeRenderer.drawInsetBox(g, L.infoX, L.infoY, L.infoW, L.infoH, ScreenChromeRenderer.DESC_BG);
        int tx = L.infoX + 7;
        int ty = L.infoY + 5;
        int maxW = L.infoW - 14;
        if (index < 0 || index >= cards.size()) {
            g.drawString(font, com.besson.dice_game.data.Lang.t("text.dice_game.shopscreen.2"),
                    tx, ty + 2, ScreenChromeRenderer.TEXT_MUTED, false);
            return;
        }
        Card c = cards.get(index);
        CardDef def = CardDefs.byId(c.id());
        String name = def != null ? def.cn()
                : ((CardDefs.NS + "blank_card").equals(c.id())
                        ? Component.translatable("item.dice_game.blank_card").getString() : c.id());

        String tag = c.sold() ? com.besson.dice_game.data.Lang.t("text.dice_game.shopscreen.3")
                : (def != null ? cardHint(def) : "");
        tag = trimToWidth(tag, maxW - L.cardW - 6);
        int nameW = tag.isEmpty() ? maxW : maxW - font.width(tag) - 6;
        g.drawString(font, trimToWidth(name, nameW), tx, ty, ScreenChromeRenderer.TEXT_GOLD, true);
        if (!tag.isEmpty()) {
            int tagCol = c.sold() ? ScreenChromeRenderer.TEXT_BAD : ScreenChromeRenderer.TEXT_CYAN;
            g.drawString(font, tag, L.infoX + L.infoW - 7 - font.width(tag), ty, tagCol, false);
        }

        if (def != null) {
            String desc = def.desc();
            if (desc != null && !desc.isEmpty()) {
                int maxLines = Math.max(1, (L.infoH - 18) / 10);
                ScreenChromeRenderer.drawWrapped(g, font, desc, tx, ty + 12, maxW,
                        ScreenChromeRenderer.TEXT_SOFT, 10, maxLines);
            }
        }
    }

    private int pickedTotalPrice() {
        int sum = 0;
        for (int i : picked) {
            if (i >= 0 && i < cards.size() && !cards.get(i).sold()) {
                sum += cards.get(i).price();
            }
        }
        return sum;
    }

    private String trimToWidth(String text, int maxW) {
        if (text == null) {
            return "";
        }
        if (font.width(text) <= maxW) {
            return text;
        }
        String ell = "…";
        return font.plainSubstrByWidth(text, Math.max(6, maxW - font.width(ell))) + ell;
    }

    private static String cardHint(CardDef def) {
        if (def.isEffect()) {
            return Component.translatable("gui.dice_game.card_shop.effect").getString();
        }
        String value = def.min() + (def.max() > def.min() ? "~" + def.max() : "");
        if (def.isAttack()) {
            return Component.translatable("gui.dice_game.card_shop.attack", value).getString();
        }
        if (def.isDefense()) {
            return Component.translatable("gui.dice_game.card_shop.defense", value).getString();
        }
        String label = def.type() == CardKind.UNKNOWN
                ? Component.translatable("gui.dice_game.card_shop.special").getString() : def.type().name();
        return Component.translatable("gui.dice_game.card_shop.value", label, value).getString();
    }

    private static ItemStack stackOf(String id, int count) {
        if ((CardDefs.NS + "blank_card").equals(id)) {
            var location = net.minecraft.resources.ResourceLocation.tryParse(id);
            if (location == null) {
                return ItemStack.EMPTY;
            }
            var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(location);
            return item == net.minecraft.world.item.Items.AIR
                    ? ItemStack.EMPTY : new ItemStack(item, Math.max(1, count));
        }
        var holder = DiceGameMod.cardItem(id);
        return holder == null ? ItemStack.EMPTY : new ItemStack(holder.get(), Math.max(1, count));
    }

    // ==================================================================
    // 输入处理（左键点击多选 + 按住水平拖动 + 滚轮横滑）
    // ==================================================================

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button != 0) {
            return super.mouseClicked(mx, my, button);
        }
        Layout L = computeLayout();
        if (ScreenChromeRenderer.hit(mx, my, L.buyX, L.btnY, L.btnW, L.btnH)) {
            if (picked.isEmpty()) {
                return true;
            }
            if (!Coins.canPay(coins, pickedTotalPrice(), ChipClientState.isQueen())) {
                UiSound.cancel();
                return true;
            }
            if (sessionId == null) {
                return true;
            }
            UiSound.confirm();
            for (int slot : picked) {
                PacketDistributor.sendToServer(new ShopBuyPayload(sessionId, slot));
            }
            picked.clear();
            selected = -1;
            return true;
        }
        if (ScreenChromeRenderer.hit(mx, my, L.xferX, L.btnY, L.btnW, L.btnH)) {
            UiSound.click();
            Minecraft mc = Minecraft.getInstance();
            if (mc.screen == this) {
                handoff = true;
                mc.setScreen(new TransferScreen(this));
            }
            return true;
        }
        if (ScreenChromeRenderer.hit(mx, my, L.leaveX, L.btnY, L.btnW, L.btnH)) {
            UiSound.cancel();
            onClose();
            return true;
        }
        if (ScreenChromeRenderer.hit(mx, my, L.viewX, L.viewY, L.viewW, L.viewH)) {
            draggingShelf = true;
            movedWhileDrag = false;
            dragStartMouseX = mx;
            dragStartScrollX = scrollX;
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (draggingShelf && button == 0) {
            double delta = mx - dragStartMouseX;
            if (Math.abs(delta) > DRAG_THRESHOLD) {
                movedWhileDrag = true;
            }
            Layout L = computeLayout();
            if (maxScrollX(L) > 0.5) {
                scrollX = dragStartScrollX - delta;
                clampScroll(L);
            }
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (draggingShelf && button == 0) {
            boolean wasDrag = movedWhileDrag;
            draggingShelf = false;
            movedWhileDrag = false;
            if (!wasDrag) {
                Layout L = computeLayout();
                int hit = cardAt(L, mx, my);
                if (hit >= 0) {
                    UiSound.click();
                    if (!cards.get(hit).sold()) {
                        if (picked.contains(hit)) {
                            picked.remove(hit);
                            if (selected == hit) {
                                selected = picked.isEmpty() ? -1 : picked.iterator().next();
                            }
                        } else {
                            picked.add(hit);
                            selected = hit;
                        }
                    }
                }
            }
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        Layout L = computeLayout();
        if (ScreenChromeRenderer.hit(mx, my, L.viewX, L.viewY, L.viewW, L.viewH) && maxScrollX(L) > 0.5) {
            double step = (L.cardW + L.cardGap) * 0.65;
            scrollX -= (sx != 0 ? sx : sy) * step;
            clampScroll(L);
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            UiSound.cancel();
            onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }
}
