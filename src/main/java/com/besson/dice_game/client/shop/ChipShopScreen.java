package com.besson.dice_game.client.shop;

import java.util.ArrayList;
import java.util.List;

import org.lwjgl.glfw.GLFW;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ChipDef;
import com.besson.dice_game.chip.ChipDefs;
import com.besson.dice_game.chip.ChipSystem;
import com.besson.dice_game.chip.ChipText;
import com.besson.dice_game.client.UiSound;
import com.besson.dice_game.client.chip.ChipClientState;
import com.besson.dice_game.client.render.ScreenChromeRenderer;
import com.besson.dice_game.config.Economy;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.net.ChipShopBuyPayload;
import com.besson.dice_game.net.ChipShopClosePayload;
import com.besson.dice_game.net.ChipShopPayload;
import com.besson.dice_game.net.ChipShopPurchasePayload;
import com.besson.dice_game.net.ChipShopRerollPayload;
import com.besson.dice_game.net.ChipShopShieldPayload;
import com.besson.dice_game.net.ClientNet;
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
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/**
 * 筹码商店（统一像素风格定稿版）。
 *
 * <ul>
 *   <li>居中像素棋盘格底板 + 居中贴顶粉红标题「筹码商店」 + 右上角放大金币（已移除左上角筹码点数文本）；</li>
 *   <li>左主区：3 个严格 1:1 正方形筹码槽（大图标，选中亮绿描边，无「已选」角标）+ 第 4 个正方形刷新槽；</li>
 *   <li>槽位与说明栏之间居中放置名称栏（左金名 + 右体系名与分段像素胶囊点数条）；</li>
 *   <li>下方功能说明栏底边与右侧常驻 2×3 屏蔽体系面板严丝合缝底对齐；</li>
 *   <li>右侧屏蔽体系：放大 2×3 图标框，体系名置于框下方，删除底部冗余提示语；</li>
 *   <li>底部右对齐统一尺寸按钮（付款前：离去 + 购买 -总价；付款后：选择！）。</li>
 * </ul>
 */
public final class ChipShopScreen extends Screen {

    /** 屏蔽面板里展示的 6 个体系 */
    private static final ChipSystem[] SYSTEMS = {
            ChipSystem.MARK, ChipSystem.HEAL, ChipSystem.BOUNTY,
            ChipSystem.BLOCK, ChipSystem.TECH, ChipSystem.GENERAL};

    private static ChipShopPayload state;
    private static int selected = -1;
    private static boolean pending;
    private static List<String> offerIds = List.of();
    private static List<ChipSystem> shieldSystems = List.of();
    private static final ShopCountdown COUNTDOWN = new ShopCountdown();

    /** 筹码刷出 3D 270° 旋转缩放动画参数（单位：秒） */
    private static final float REVEAL_STAGGER_SEC = 0.08f;
    private static final float REVEAL_SPIN_SEC = 0.60f;
    private static final float COST2_PEAK_SCALE = 1.18f;
    private static final float COST3_PEAK_SCALE = 1.32f;
    private static final float COST3_HOLD_SEC = 0.20f;
    private static final float COST3_SHRINK_SEC = 0.14f;
    private static long revealStartNs;
    /** 筹码刷出翻面音效已播放槽位掩码（bit 0..2 对应 3 个槽位，随 revealStartNs 重置清 0） */
    private static int revealSoundPlayedMask;

    private ChipShopScreen() {
        super(Component.translatable("gui.dice_game.chip_shop"));
    }

    public static void openFromServer(ChipShopPayload p) {
        Minecraft mc = Minecraft.getInstance();
        if (!p.opening() && (state == null || state.sessionId() != p.sessionId()
                || p.revision() < state.revision() || !(mc.screen instanceof ChipShopScreen))) return;
        boolean shelfChanged = p.opening() || p.revision() > state.revision();
        boolean wasBought = state != null && state.bought();
        String prevOffers = state == null || state.offers() == null ? "" : state.offers();
        int prevRerolls = state == null ? -1 : state.rerolls();
        int prevFree = state == null ? -1 : state.freeLeft();
        state = p;
        pending = false;
        offerIds = parseOffers();
        shieldSystems = parseShields();
        if (shelfChanged) selected = -1;
        COUNTDOWN.syncDeadline(p.expiresAt());

        String nextOffers = p.offers() == null ? "" : p.offers();
        if (p.bought() && !nextOffers.isEmpty()) {
            boolean offersChanged = !wasBought || !nextOffers.equals(prevOffers)
                    || p.rerolls() != prevRerolls || p.freeLeft() != prevFree;
            if (offersChanged) {
                revealStartNs = System.nanoTime();
                revealSoundPlayedMask = 0;
            }
        } else {
            revealStartNs = 0L;
            revealSoundPlayedMask = 0;
        }

        if (mc.screen instanceof ChipShopScreen) return;
        com.besson.dice_game.client.UiTakeover.open(new ChipShopScreen());
    }

    public static void closeFromServer(long sessionId) {
        if (state == null || state.sessionId() != sessionId) return;
        state = null;
        pending = false;
        selected = -1;
        revealStartNs = 0L;
        revealSoundPlayedMask = 0;
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof ChipShopScreen) {
            mc.setScreen(null);
        }
    }

    private static List<String> parseOffers() {
        List<String> out = new ArrayList<>();
        if (state == null || state.offers() == null || state.offers().isEmpty()) {
            return out;
        }
        for (String id : state.offers().split("\\|")) {
            if (!id.isEmpty()) {
                out.add(id);
            }
        }
        return out;
    }

    private static List<ChipSystem> parseShields() {
        List<ChipSystem> out = new ArrayList<>();
        if (state == null || state.shields() == null || state.shields().isEmpty()) {
            return out;
        }
        for (String n : state.shields().split(",")) {
            try {
                out.add(ChipSystem.valueOf(n));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return out;
    }

    @Override
    protected void init() {
        ShopIntro.begin(this);
    }

    @Override
    protected void renderBlurredBackground(float partialTick) {
        // 禁用模糊，保持清晰像素
    }

    // ==================================================================
    // 布局（严格正方形 4 槽 + 描述栏与右侧屏蔽面板 0px 底对齐）
    // ==================================================================

    private record Layout(int px, int py, int pw, int ph,
                          int bodyTop, int bodyBottom,
                          int leftX, int leftW,
                          int slotSize, int slotGap, int slotY,
                          int midY, int midH,
                          int descY, int descH,
                          int shieldX, int shieldY, int shieldW, int shieldH,
                          int btnY, int btnW, int btnH,
                          int buyX, int leaveX, int chooseX) {
    }

    private Layout computeLayout() {
        int pw = Mth.clamp((int) (width * 0.80f), 344, 480);
        int ph = Mth.clamp((int) (height * 0.84f), 226, 290);
        int px = (width - pw) / 2;
        int py = (height - ph) / 2;
        int hdrBottom = py + 3 + 32;

        int pad = 12;
        int innerX = px + pad;
        int innerW = pw - pad * 2;
        int btnH = Mth.clamp(ph / 10, 20, 26);
        int btnW = Mth.clamp(Math.round(ScreenChromeRenderer.STD_BTN_W * (btnH / 32f)), 76, 102);
        int btnY = py + ph - pad - btnH;

        int bodyTop = hdrBottom + 8;
        int bodyBottom = btnY - 10;
        int bodyH = Math.max(120, bodyBottom - bodyTop);

        int colGap = 10;
        int shieldW = Mth.clamp(Math.round(innerW * 0.28f), 96, 124);
        int leftW = innerW - shieldW - colGap;
        int leftX = innerX;
        int shieldX = leftX + leftW + colGap;

        // 4 个严格 1:1 正方形筹码/刷新槽（同时不挤扁说明栏）
        int slotGap = 6;
        int maxByWidth = (leftW - slotGap * 3) / 4;
        int midH = 18;
        int minDescH = 44;
        int maxByHeight = Math.max(36, bodyH - midH - minDescH - 14);
        int slotSize = Math.min(maxByWidth, maxByHeight);
        int slotY = bodyTop;

        // 名称 + 分段像素胶囊点数条栏
        int midY = slotY + slotSize + 7;
        // 描述栏底边与右侧屏蔽体系面板底边严格 0px 对齐！
        int descY = midY + midH + 6;
        int descH = Math.max(32, bodyBottom - descY);

        // 右对齐底部按钮
        int rightEdge = innerX + innerW;
        int chooseX = rightEdge - btnW;
        int buyX = rightEdge - btnW;
        int leaveX = buyX - 10 - btnW;

        return new Layout(px, py, pw, ph,
                bodyTop, bodyBottom,
                leftX, leftW,
                slotSize, slotGap, slotY,
                midY, midH,
                descY, descH,
                shieldX, bodyTop, shieldW, bodyH,
                btnY, btnW, btnH,
                buyX, leaveX, chooseX);
    }

    /** 计算右侧 2×3 屏蔽图标方框矩形 {x, y, boxSize} */
    private int[] shieldBoxRect(Layout L, int idx) {
        int hdrH = 17;
        int gridTop = L.shieldY + hdrH + 5;
        int gridH = Math.max(60, L.shieldH - hdrH - 9);
        int gridW = L.shieldW - 12;
        int cellW = gridW / 2;
        int cellH = gridH / 3;
        int labelH = 10;
        int boxSz = Mth.clamp(Math.min(cellW - 6, cellH - labelH - 3), 20, 42);
        int col = idx % 2;
        int row = idx / 2;
        int cx = L.shieldX + 6 + col * cellW + (cellW - boxSz) / 2;
        int cy = gridTop + row * cellH + Math.max(0, (cellH - boxSz - labelH) / 2);
        return new int[]{cx, cy, boxSz};
    }

    // ==================================================================
    // 渲染
    // ==================================================================

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);
        if (state == null) {
            return;
        }
        Layout L = computeLayout();
        float[] introRect = new float[]{L.px, L.py, L.pw, L.ph};
        boolean pushed = ShopIntro.push(g, this, introRect);

        // 1) 像素棋盘格底板 + 居中贴顶粉红标题 + 右上角放大金币（不显示左上角「筹码点数」）
        ScreenChromeRenderer.drawCheckerPanel(g, L.px, L.py, L.pw, L.ph);
        ScreenChromeRenderer.drawShopHeader(g, font, L.px, L.py, L.pw,
                Component.translatable("gui.dice_game.chip_shop").getString(), state.coins());

        List<String> ids = offerIds;
        boolean bought = state.bought();

        // 2) 左上：3 个严格 1:1 正方形筹码槽底框 + 第 4 个严格 1:1 正方形刷新槽
        for (int i = 0; i < 3; i++) {
            int sx = L.leftX + i * (L.slotSize + L.slotGap);
            int sy = L.slotY;
            int sz = L.slotSize;
            boolean hasChip = bought && i < ids.size();
            boolean sel = hasChip && i == selected;
            boolean hover = hasChip && ScreenChromeRenderer.hit(mouseX, mouseY, sx, sy, sz, sz);

            int bg = !hasChip ? ScreenChromeRenderer.SLOT_LOCKED
                    : (sel ? ScreenChromeRenderer.SLOT_PICKED : ScreenChromeRenderer.SLOT_BG);
            ScreenChromeRenderer.drawBox(g, sx, sy, sz, sz, bg, ScreenChromeRenderer.INK, 2);
            if (sel) {
                ScreenChromeRenderer.drawBorder(g, sx + 2, sy + 2, sz - 4, sz - 4, ScreenChromeRenderer.LIME, 2);
            } else if (hover) {
                ScreenChromeRenderer.drawBorder(g, sx + 2, sy + 2, sz - 4, sz - 4, ScreenChromeRenderer.LIME, 1);
            } else {
                ScreenChromeRenderer.drawBorder(g, sx + 2, sy + 2, sz - 4, sz - 4, ScreenChromeRenderer.INNER_LINE, 1);
            }

            if (!hasChip) {
                ScreenChromeRenderer.drawScaledCentered(g, font, "?",
                        sx + sz * 0.5f, sy + sz * 0.5f, 1.6f, 0xFF565C6E, false);
            }
        }

        // 先画完全部 3 个槽框后再叠加 3D 筹码，避免 2/3 点放大动画被右侧邻槽底框遮挡或裁切
        if (bought && !ids.isEmpty()) {
            long nowNs = System.nanoTime();
            int iconSide = Math.max(16, Math.round(L.slotSize * 0.72f));
            for (int i = 0; i < 3 && i < ids.size(); i++) {
                String chipId = ids.get(i);
                ItemStack stack = stackOf(chipId);
                if (stack.isEmpty()) {
                    continue;
                }
                int sx = L.leftX + i * (L.slotSize + L.slotGap);
                int sy = L.slotY;
                float cx = sx + L.slotSize * 0.5f;
                float cy = sy + L.slotSize * 0.5f;
                ChipDef def = ChipDefs.byId(chipId);
                int cost = def == null ? 1 : def.cost();
                renderRevealChip3D(g, stack, cx, cy, iconSide, i, cost, nowNs);
            }
        }

        // 第 4 格：严格 1:1 正方形刷新槽
        int rx = L.leftX + 3 * (L.slotSize + L.slotGap);
        int ry = L.slotY;
        int rsz = L.slotSize;
        if (bought) {
            boolean hasRerollChance = state.rerolls() < Economy.maxRerolls || state.freeLeft() > 0;
            boolean canReroll = !pending && hasRerollChance
                    && (state.freeLeft() > 0
                            || Coins.isButtonLit(state.coins(), state.rerollCost(), ChipClientState.isQueen()));
            boolean hoverR = canReroll && ScreenChromeRenderer.hit(mouseX, mouseY, rx, ry, rsz, rsz);
            int bg = !canReroll ? ScreenChromeRenderer.BtnStyle.DISABLED.bg
                    : (hoverR ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.BLUE);
            int fg = !canReroll ? ScreenChromeRenderer.BtnStyle.DISABLED.fg
                    : (hoverR ? ScreenChromeRenderer.LIME_TEXT : ScreenChromeRenderer.TEXT_WHITE);
            ScreenChromeRenderer.drawBox(g, rx, ry, rsz, rsz, bg, ScreenChromeRenderer.INK, 2);
            String topTxt = Component.translatable("gui.dice_game.shop_reroll").getString();
            String subTxt = state.freeLeft() > 0
                    ? Component.translatable("gui.dice_game.shelf.free", state.freeLeft()).getString()
                    : ("-" + state.rerollCost());
            boolean shadow = (fg != ScreenChromeRenderer.LIME_TEXT);
            g.drawString(font, topTxt, rx + (rsz - font.width(topTxt)) / 2, ry + rsz / 2 - 9, fg, shadow);
            int subCol = hoverR ? ScreenChromeRenderer.LIME_TEXT
                    : (state.freeLeft() > 0 ? ScreenChromeRenderer.YELLOW_HI : ScreenChromeRenderer.TEXT_GOLD);
            g.drawString(font, subTxt, rx + (rsz - font.width(subTxt)) / 2, ry + rsz / 2 + 2, subCol, shadow);
        } else {
            ScreenChromeRenderer.drawBox(g, rx, ry, rsz, rsz, 0x780C0E12, 0xFF424654, 2);
            String t1 = Component.translatable("gui.dice_game.shelf.pay_first").getString();
            String t2 = Component.translatable("gui.dice_game.shelf.unlock").getString();
            g.drawString(font, t1, rx + (rsz - font.width(t1)) / 2, ry + rsz / 2 - 9, 0xFF646B80, false);
            g.drawString(font, t2, rx + (rsz - font.width(t2)) / 2, ry + rsz / 2 + 2, 0xFF646B80, false);
        }

        // 3) 中置名称栏 + 分段像素胶囊点数条（夹在筹码槽与说明框之间）
        ChipDef sel = bought && !pending ? selectedDef(ids) : null;
        ScreenChromeRenderer.drawBox(g, L.leftX, L.midY, L.leftW, L.midH, 0xD80C0E14, ScreenChromeRenderer.INK, 2);
        if (sel != null) {
            String chipName = ChipText.resolve(sel.label());
            String systemName = ChipText.systemName(sel.system());
            int meterW = font.width(systemName) + 6 + Math.max(1, sel.cost()) * 16 - 2;
            float scale = Math.min(1f, Math.max(1, L.leftW - meterW - 20) / (float) Math.max(1, font.width(chipName)));
            ScreenChromeRenderer.drawScaledString(g, font, chipName, L.leftX + 7,
                    L.midY + L.midH / 2f - 4 * scale, scale, ScreenChromeRenderer.TEXT_GOLD, true);
            ScreenChromeRenderer.drawCostMeter(g, font,
                    L.leftX + L.leftW - 7, L.midY + L.midH / 2,
                    systemName, sel.system().color(), sel.cost(), true);
        } else {
            String waiting = Component.translatable(pending ? "gui.dice_game.shelf.pending"
                    : bought ? "gui.dice_game.shelf.pick" : "gui.dice_game.shelf.reveal").getString();
            g.drawString(font, waiting, L.leftX + 7, L.midY + (L.midH - 8) / 2, ScreenChromeRenderer.TEXT_MUTED, false);
        }

        // 4) 筹码功能描述栏（下调并与右侧 2×3 屏蔽体系面板严丝合缝底对齐）
        ScreenChromeRenderer.drawInsetBox(g, L.leftX, L.descY, L.leftW, L.descH, ScreenChromeRenderer.DESC_BG);
        if (sel != null) {
            Component desc = ChipText.parse(ChipText.colorSystems(ChipText.resolve(sel.desc())));
            int maxLines = Math.max(1, (L.descH - 10) / 10);
            ScreenChromeRenderer.drawWrapped(g, font, desc, L.leftX + 8, L.descY + 6,
                    L.leftW - 16, ScreenChromeRenderer.TEXT_SOFT, 10, maxLines);
        } else {
            String hint = Component.translatable("gui.dice_game.chip_shop_hint").getString();
            ScreenChromeRenderer.drawWrapped(g, font, hint, L.leftX + 8, L.descY + 6,
                    L.leftW - 16, ScreenChromeRenderer.TEXT_MUTED, 10, Math.max(1, (L.descH - 10) / 10));
        }

        // 5) 右侧常驻 2×3 屏蔽体系面板（放大图标，名字在框下方，移除底部提示语）
        renderShieldPanel(g, L, mouseX, mouseY);

        // 6) 底部右对齐统一尺寸按钮（付款前：离去 + 购买 -总价；付款后：选择！）
        if (!bought) {
            ScreenChromeRenderer.drawButton(g, font,
                    Component.translatable("gui.dice_game.shop_leave").getString(),
                    L.leaveX, L.btnY, L.btnW, L.btnH,
                    mouseX, mouseY, !pending, ScreenChromeRenderer.BtnStyle.BLUE);
            ScreenChromeRenderer.drawPriceButton(g, font,
                    Component.translatable("gui.dice_game.shop_buy").getString(), state.price(),
                    L.buyX, L.btnY, L.btnW, L.btnH,
                    mouseX, mouseY,
                    !pending && Coins.isButtonLit(state.coins(), state.price(), ChipClientState.isQueen()),
                    ScreenChromeRenderer.BtnStyle.PINK);
        } else {
            ScreenChromeRenderer.drawButton(g, font,
                    Component.translatable("gui.dice_game.shop_choose").getString(),
                    L.chooseX, L.btnY, L.btnW, L.btnH,
                    mouseX, mouseY, !pending && selected >= 0, ScreenChromeRenderer.BtnStyle.PINK);
        }

        if (pushed) {
            ShopIntro.pop(g);
        }
        // 7) 屏幕最底部统一 75s 倒计时进度条（位于面板之外，给按钮腾出下对齐空间）
        if (!COUNTDOWN.render(g, width, height)) {
            onClose();
        }
    }

    private void renderShieldPanel(GuiGraphics g, Layout L, int mouseX, int mouseY) {
        ScreenChromeRenderer.drawInsetBox(g, L.shieldX, L.shieldY, L.shieldW, L.shieldH, 0xE60C0E14);

        List<ChipSystem> blocked = shieldSystems;
        int hdrY = L.shieldY + 5;
        g.drawString(font, Component.translatable("gui.dice_game.shelf.block"), L.shieldX + 7, hdrY, ScreenChromeRenderer.TEXT_GOLD, false);
        String badge = blocked.isEmpty() ? "+0" : ("×" + blocked.size());
        g.drawString(font, badge, L.shieldX + L.shieldW - 7 - font.width(badge), hdrY,
                blocked.isEmpty() ? ScreenChromeRenderer.TEXT_MUTED : ScreenChromeRenderer.PINK_HI, false);
        g.fill(L.shieldX + 5, L.shieldY + 16, L.shieldX + L.shieldW - 5, L.shieldY + 17, 0xFF2B2F3C);

        boolean canToggle = !pending && state != null && !state.bought();
        for (int i = 0; i < SYSTEMS.length; i++) {
            ChipSystem sys = SYSTEMS[i];
            int[] box = shieldBoxRect(L, i);
            int bx = box[0];
            int by = box[1];
            int bsz = box[2];
            boolean on = blocked.contains(sys);
            boolean hover = canToggle && ScreenChromeRenderer.hit(mouseX, mouseY, bx, by, bsz, bsz);

            int boxBg = on ? 0xFF14161C : (hover ? 0xFF343A4D : 0xFF242834);
            ScreenChromeRenderer.drawBox(g, bx, by, bsz, bsz, boxBg, ScreenChromeRenderer.INK, 2);
            if (hover) {
                ScreenChromeRenderer.drawBorder(g, bx + 2, by + 2, bsz - 4, bsz - 4, ScreenChromeRenderer.LIME, 1);
            }

            int iconPad = Math.max(3, bsz / 8);
            int iconSz = bsz - iconPad * 2;
            if (on) {
                g.setColor(0.45f, 0.45f, 0.45f, 0.72f);
            }
            g.blit(systemIcon(sys), bx + iconPad, by + iconPad, iconSz, iconSz,
                    0f, 0f, 128, 128, 128, 128);
            if (on) {
                g.setColor(1f, 1f, 1f, 1f);
                ScreenChromeRenderer.drawOutlinedString(g, font, "×",
                        bx + bsz - 8, by + 1, ScreenChromeRenderer.PINK, ScreenChromeRenderer.INK);
            }

            // 体系名字置于图标方框正下方
            String label = ChipText.systemName(sys);
            float scale = Math.min(1f, ((L.shieldW - 12) / 2f - 3) / Math.max(1, font.width(label)));
            int lcol = on ? 0xFF6C7282 : (hover ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.TEXT_SOFT);
            ScreenChromeRenderer.drawScaledCentered(g, font, label, bx + bsz / 2f, by + bsz + 6, scale, lcol, false);
        }
    }

    /**
     * 以 3D 物品形式绘制筹码槽中的筹码并执行刷出旋转缩放动画（兼容 BEWLR 筹码与方块筹码）。
     *
     * <ul>
     *   <li>3 个槽位从左到右错峰 {@value #REVEAL_STAGGER_SEC}s，未到起点前隐藏；</li>
     *   <li>开场绕 Y 轴在 -270°（仅见厚度 1 的薄侧面），按先快后慢曲线旋转 1/4+1/2 圈至正面 0°；</li>
     *   <li>1 点筹码缩放恒 1.0；2 点筹码前 1/4 圈平滑放大至 1.18×，后 1/2 圈平滑缩回 1.0；</li>
     *   <li>3 点筹码全 270° 旋转期先快后慢放大至 1.32×，达最大点停顿 0.20s，随后快速平滑缩回 1.0。</li>
     * </ul>
     */
    private static void renderRevealChip3D(GuiGraphics g, ItemStack stack, float cx, float cy,
                                           int iconSide, int slotIndex, int cost, long nowNs) {
        float angleDeg = 0f;
        float animScale = 1f;

        if (revealStartNs != 0L) {
            float elapsed = (nowNs - revealStartNs) / 1_000_000_000.0f - slotIndex * REVEAL_STAGGER_SEC;
            if (elapsed < 0f) {
                return;
            }
            int bit = 1 << slotIndex;
            if ((revealSoundPlayedMask & bit) == 0) {
                revealSoundPlayedMask |= bit;
                UiSound.play(DiceGameMod.SND_UI_CHIP_FLIP.get(), 0.98f + slotIndex * 0.04f, 1.8f);
            }
            float rawSpin = Mth.clamp(elapsed / REVEAL_SPIN_SEC, 0f, 1f);
            // 先快后慢旋转进度（easeOutQuart）
            float invSpin = 1f - rawSpin;
            float spinProgress = 1f - invSpin * invSpin * invSpin * invSpin;
            angleDeg = -270f * (1f - spinProgress);

            if (cost == 2) {
                if (spinProgress < (1f / 3f)) {
                    float p = spinProgress * 3f;
                    animScale = Mth.lerp(smoothstep(p), 1f, COST2_PEAK_SCALE);
                } else {
                    float p = (spinProgress - (1f / 3f)) * 1.5f;
                    animScale = Mth.lerp(smoothstep(p), COST2_PEAK_SCALE, 1f);
                }
            } else if (cost >= 3) {
                if (elapsed < REVEAL_SPIN_SEC) {
                    float growEase = 1f - invSpin * invSpin * invSpin;
                    animScale = Mth.lerp(growEase, 1f, COST3_PEAK_SCALE);
                } else if (elapsed < REVEAL_SPIN_SEC + COST3_HOLD_SEC) {
                    animScale = COST3_PEAK_SCALE;
                } else if (elapsed < REVEAL_SPIN_SEC + COST3_HOLD_SEC + COST3_SHRINK_SEC) {
                    float p = (elapsed - REVEAL_SPIN_SEC - COST3_HOLD_SEC) / COST3_SHRINK_SEC;
                    animScale = Mth.lerp(smoothstep(p), COST3_PEAK_SCALE, 1f);
                } else {
                    animScale = 1f;
                }
            }
        }

        Minecraft mc = Minecraft.getInstance();
        BakedModel model = mc.getItemRenderer().getModel(stack, mc.level, mc.player, 0);
        boolean flatLight = !model.usesBlockLight();

        g.flush();
        PoseStack pose = g.pose();
        pose.pushPose();
        // Z = 150 对齐原版 GuiGraphics.renderItem 基准，确保旋转 3D 厚度不穿面板后背也不盖顶层提示
        pose.translate(cx, cy, 150.0F);
        float drawScale = iconSide * animScale;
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
        }
    }

    private static float smoothstep(float t) {
        float c = Mth.clamp(t, 0f, 1f);
        return c * c * (3f - 2f * c);
    }

    private static ResourceLocation systemIcon(ChipSystem sys) {
        String name = sys.iconName();
        if (name == null) {
            name = "system_general";
        }
        return ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "textures/gui/chip/" + name + ".png");
    }

    private static ItemStack stackOf(String chipId) {
        var holder = DiceGameMod.CHIPS.get(chipId);
        return holder == null ? ItemStack.EMPTY : new ItemStack(holder.get());
    }

    private static ChipDef selectedDef(List<String> ids) {
        if (ids.isEmpty() || selected < 0 || selected >= ids.size()) {
            return null;
        }
        return ChipDefs.byId(ids.get(selected));
    }

    // ==================================================================
    // 输入处理
    // ==================================================================

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (state == null || button != 0) {
            return super.mouseClicked(mx, my, button);
        }
        if (pending || ShopIntro.active(this)) return true;
        Layout L = computeLayout();
        List<String> ids = offerIds;

        if (state.bought()) {
            // 3 个正方形筹码槽
            for (int i = 0; i < ids.size() && i < 3; i++) {
                int sx = L.leftX + i * (L.slotSize + L.slotGap);
                if (ScreenChromeRenderer.hit(mx, my, sx, L.slotY, L.slotSize, L.slotSize)) {
                    UiSound.click();
                    selected = i;
                    return true;
                }
            }
            // 第 4 个正方形刷新槽
            int rx = L.leftX + 3 * (L.slotSize + L.slotGap);
            if (ScreenChromeRenderer.hit(mx, my, rx, L.slotY, L.slotSize, L.slotSize)) {
                boolean hasRerollChance = state.rerolls() < Economy.maxRerolls || state.freeLeft() > 0;
                boolean canPayReroll = hasRerollChance
                        && (state.freeLeft() > 0
                                || Coins.canPay(state.coins(), state.rerollCost(), ChipClientState.isQueen()));
                if (!canPayReroll) {
                    UiSound.cancel();
                    return true;
                }
                UiSound.click();
                pending = true;
                selected = -1;
                ClientNet.send(new ChipShopRerollPayload(state.sessionId(), state.revision(), state.rerollCost()));
                return true;
            }
            // 选择！
            if (selected >= 0 && selected < ids.size() && ScreenChromeRenderer.hit(mx, my, L.chooseX, L.btnY, L.btnW, L.btnH)) {
                UiSound.confirm();
                pending = true;
                ClientNet.send(new ChipShopBuyPayload(state.sessionId(), state.revision(), selected, ids.get(selected)));
                return true;
            }
        } else {
            // 付款前：屏蔽体系点击
            for (int i = 0; i < SYSTEMS.length; i++) {
                int[] box = shieldBoxRect(L, i);
                if (ScreenChromeRenderer.hit(mx, my, box[0], box[1], box[2], box[2] + 10)) {
                    UiSound.click();
                    pending = true;
                    ClientNet.send(new ChipShopShieldPayload(state.sessionId(), state.revision(), SYSTEMS[i].ordinal()));
                    return true;
                }
            }
            if (ScreenChromeRenderer.hit(mx, my, L.buyX, L.btnY, L.btnW, L.btnH)) {
                if (!Coins.canPay(state.coins(), state.price(), ChipClientState.isQueen())) {
                    UiSound.cancel();
                    return true;
                }
                UiSound.click();
                pending = true;
                ClientNet.send(new ChipShopPurchasePayload(state.sessionId(), state.revision(), state.price()));
                return true;
            }
            if (ScreenChromeRenderer.hit(mx, my, L.leaveX, L.btnY, L.btnW, L.btnH)) {
                UiSound.cancel();
                onClose();
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            if (state == null || (!pending && !state.bought())) {
                UiSound.cancel();
                onClose();
            }
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void onClose() {
        super.onClose();
    }

    @Override
    public void removed() {
        if (state != null) {
            ClientNet.send(new ChipShopClosePayload(state.sessionId()));
            state = null;
            selected = -1;
        }
        pending = false;
        offerIds = List.of();
        shieldSystems = List.of();
        revealStartNs = 0L;
        revealSoundPlayedMask = 0;
        super.removed();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
