package com.besson.dice_game.client.shop;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.lwjgl.glfw.GLFW;

import com.besson.dice_game.client.UiSound;
import com.besson.dice_game.client.chip.ChipClientState;
import com.besson.dice_game.client.render.ScreenChromeRenderer;
import com.besson.dice_game.client.render.CoinAmountRenderer;
import com.besson.dice_game.chip.ChipTransfer;
import com.besson.dice_game.net.StoreCoinPayload;
import com.besson.dice_game.net.TransferInfoRequestPayload;
import com.besson.dice_game.net.TransferPayload;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 转账界面（双栏布局 × 统一像素棋盘格风格）。
 *
 * <ul>
 *   <li>左栏在线玩家列表：选中亮绿描边、含商人金币、红心生命与目标选择器同源的维度色标；</li>
 *   <li>右栏金额面板：大号金币金额框、像素胶囊滑块与 -/+、底部右对齐统一尺寸按钮。</li>
 * </ul>
 */
public final class TransferScreen extends Screen {

    /** 单次金额的绝对上限（滑块共用的老逻辑边界） */
    private static final int MAX_AMOUNT = 9999;

    /** 转账下限（与服务端 {@code ChipTransfer.TRANSFER_MIN} 一致：余额不足 5 星币一律禁止转账） */
    private static final int TRANSFER_MIN = ChipTransfer.TRANSFER_MIN;

    /** 转账金额档位（与服务端 {@code ChipTransfer.TRANSFER_STEP} 一致） */
    private static final int TRANSFER_STEP = ChipTransfer.TRANSFER_STEP;

    private final Screen parent;
    private int amount = TRANSFER_MIN;
    private String target;

    /** 「商人」专属对方金币列：名字 -> 金币 */
    private static final Map<String, Integer> COINS = new LinkedHashMap<>();

    private final ShopCountdown countdown;
    private boolean sliding;
    private double listScroll;
    public TransferScreen(Screen parent) {
        super(Component.translatable("gui.dice_game.transfer"));
        this.parent = parent;
        this.countdown = parent instanceof ShopScreen shop ? shop.sessionCountdown() : new ShopCountdown();
        this.amount = TRANSFER_MIN;
    }

    public static void clear() {
        COINS.clear();
    }

    public static void onInfo(String lines) {
        COINS.clear();
        if (lines == null || lines.isEmpty()) {
            return;
        }
        for (String part : lines.split("\\|")) {
            int i = part.lastIndexOf(':');
            if (i <= 0) {
                continue;
            }
            try {
                COINS.put(part.substring(0, i), Integer.parseInt(part.substring(i + 1)));
            } catch (NumberFormatException ignored) {
            }
        }
        if (Minecraft.getInstance().screen instanceof TransferScreen t) {
            t.refreshTargets();
        }
    }

    @Override
    protected void init() {
        resetAmount();
        refreshTargets();
        // 星币可能已到账/被扣：把金额夹回当前额度，避免显示与服务端不一致
        amount = clampAmount(amount);
        PacketDistributor.sendToServer(new TransferInfoRequestPayload());
    }
    private void refreshTargets() {
        List<String> names = onlineNames();
        if (target == null || !names.contains(target)) {
            target = names.isEmpty() ? null : names.get(0);
        }
    }

    private List<String> onlineNames() {
        List<String> out = new ArrayList<>();
        var conn = Minecraft.getInstance().getConnection();
        if (conn == null) {
            return out;
        }
        String self = Minecraft.getInstance().player == null
                ? "" : Minecraft.getInstance().player.getGameProfile().getName();
        for (PlayerInfo info : conn.getOnlinePlayers()) {
            String name = info.getProfile().getName();
            if (!name.equals(self)) {
                out.add(name);
            }
        }
        out.sort(String::compareToIgnoreCase);
        return out;
    }

    private Player onlinePlayer(String name) {
        var level = Minecraft.getInstance().level;
        if (level == null) {
            return null;
        }
        for (Player p : level.players()) {
            if (p.getGameProfile().getName().equals(name)) {
                return p;
            }
        }
        return null;
    }

    /** 当前是否允许调整金额：额度上限必须 ≥ 下限（余额 &lt; 5 时锁死滑块） */
    private boolean adjustable() {
        return sliderMax() >= TRANSFER_MIN;
    }

    /** 当前金额下限：恒为 5 星币 */
    private int minAmount() {
        return TRANSFER_MIN;
    }

    /** 当前金额步进：按 5 星币档位 */
    private int stepSize() {
        return TRANSFER_STEP;
    }

    /** 加减按钮的增量（Shift 大跨步，随后仍会被档位吸附） */
    private int stepIncrement() {
        int step = stepSize();
        return hasShiftDown() ? Math.max(10, step) : step;
    }

    /** 客户端判定：当前是否已装备通用筹码「银行卡」（{@code gen_bank_card}） */
    private boolean hasBankCard() {
        return ChipClientState.equipped != null
                && ChipClientState.equipped.contains(ChipTransfer.CHIP_BANK_CARD);
    }

    /**
     * 当前金额上限。
     *
     * <p>直接调用服务端同款公式 {@link ChipTransfer#transferLimit(int, boolean)}：
     * 未装银行卡为 10%、装备银行卡为 60%（{@code ceil(余额 × 比例 ÷ 5) × 5}，不超过余额），
     * 并向下对齐到 5 星币步进倍数，确保滑块可选金额 100% 通过服务端校验；
     * 余额 &lt; 5 时返回 0，界面据此把滑块与加减按钮安全锁死（不再有除零风险）。</p>
     */
    private int sliderMax() {
        int coins = Math.max(0, ChipClientState.coins);
        int limit = Math.min(MAX_AMOUNT, ChipTransfer.transferLimit(coins, hasBankCard()));
        if (limit < TRANSFER_MIN) {
            return 0;
        }
        return (limit / TRANSFER_STEP) * TRANSFER_STEP;
    }

    /** 转账模式当前是否真的能转（余额 ≥ 5 且额度上限 ≥ 5） */
    private boolean transferAllowed() {
        return ChipClientState.coins >= TRANSFER_MIN && sliderMax() >= TRANSFER_MIN;
    }

    private float sliderT() {
        int max = sliderMax();
        int min = minAmount();
        if (max <= min) {
            return 0f;
        }
        return Mth.clamp((amount - min) / (float) (max - min), 0f, 1f);
    }

    /** 把金额夹到 [下限, 上限] 并按步进吸附（未装资金终端吸到 5 的整数倍） */
    private int clampAmount(int value) {
        int max = sliderMax();
        int min = minAmount();
        if (max < min) {
            return 0;
        }
        int v = Math.max(min, Math.min(max, value));
        int step = stepSize();
        if (step > 1) {
            v = min + Math.round((v - min) / (float) step) * step;
        }
        return Math.max(min, Math.min(max, v));
    }

    /** 首次打开 / 切页签时的初始金额：转账恒从 5 星币开始，余额不足 5 时安全归 0 */
    private void resetAmount() {
        int max = sliderMax();
        int min = minAmount();
        amount = max < min ? 0 : min;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void renderBlurredBackground(float partialTick) {
        // 禁用模糊，保持清晰像素
    }

    // ==================================================================
    // 布局（居中双栏，保持与卡牌商店 / 筹码商店完全统一的比例）
    // ==================================================================

    private record Layout(int px, int py, int pw, int ph,
                          int listX, int listY, int listW, int listH,
                          int boxX, int boxY, int boxW, int boxH,
                          int amtX, int amtY, int amtW, int amtH,
                          int ctrlY, int ctrlH, int minusX, int minusW, int sliderX, int sliderW, int plusX, int plusW,
                          int btnY, int btnW, int btnH, int storeX, int leaveX, int sendX) {
    }

    private Layout computeLayout() {
        int pw = Mth.clamp((int) (width * 0.78f), 336, 466);
        int ph = Mth.clamp((int) (height * 0.76f), 204, 266);
        int px = (width - pw) / 2;
        int py = (height - ph) / 2;
        int hdrBottom = py + 3 + 32;

        int pad = 12;
        int innerX = px + pad;
        int innerW = pw - pad * 2;
        int btnH = Mth.clamp(ph / 10, 20, 26);
        int btnW = Mth.clamp(Math.round(ScreenChromeRenderer.STD_BTN_W * (btnH / 32f)), 76, 102);
        int btnY = py + ph - pad - btnH;

        int bodyTop = hdrBottom + 10;
        int bodyH = Math.max(108, btnY - bodyTop - 10);
        int colGap = 10;
        int listW = Math.round((innerW - colGap) * 0.50f);
        int boxW = innerW - colGap - listW;
        int listX = innerX;
        int boxX = listX + listW + colGap;

        // 右栏内部元素（垂直居中排布金额框与滑块控制条）
        int boxPad = 8;
        int innerBoxX = boxX + boxPad;
        int innerBoxW = boxW - boxPad * 2;
        int amtH = Mth.clamp(bodyH / 4, 28, 38);
        int ctrlH = 18;
        int gapY = 14;
        int amtY = bodyTop + Math.max(boxPad, (bodyH - (amtH + gapY + ctrlH)) / 2);
        int ctrlY = amtY + amtH + gapY;
        int stepW = 20;
        int minusX = innerBoxX;
        int plusX = innerBoxX + innerBoxW - stepW;
        int sliderX = minusX + stepW + 6;
        int sliderW = Math.max(24, plusX - sliderX - 6);

        int btnGap = 10;
        if (hasBankCard() && btnW * 3 + btnGap * 2 > innerW) {
            btnGap = Math.max(6, (innerW - btnW * 3) / 2);
            btnW = Math.min(btnW, Math.max(60, (innerW - btnGap * 2) / 3));
        }
        int sendX = innerX + innerW - btnW;
        int leaveX = sendX - btnGap - btnW;
        int storeX = leaveX - btnGap - btnW;

        return new Layout(px, py, pw, ph,
                listX, bodyTop, listW, bodyH,
                boxX, bodyTop, boxW, bodyH,
                innerBoxX, amtY, innerBoxW, amtH,
                ctrlY, ctrlH, minusX, stepW, sliderX, sliderW, plusX, stepW,
                btnY, btnW, btnH, storeX, leaveX, sendX);
    }

    // ==================================================================
    // 渲染
    // ==================================================================

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        renderBackground(g, mx, my, partial);
        Layout L = computeLayout();

        // 1) 像素棋盘格底板 + 贴顶粉红标题 + 右上角放大自身金币
        String titleStr = Component.translatable("text.dice_game.transfer.tab_transfer").getString();
        ScreenChromeRenderer.drawCheckerPanel(g, L.px, L.py, L.pw, L.ph);
        ScreenChromeRenderer.drawShopHeader(g, font, L.px, L.py, L.pw, titleStr, Math.max(0, ChipClientState.coins));

        // 2) 左栏：在线玩家列表
        drawPlayerList(g, L, mx, my);

        // 3) 右栏：大号金额显示 + 像素胶囊滑块与 -/+
        ScreenChromeRenderer.drawInsetBox(g, L.boxX, L.boxY, L.boxW, L.boxH, ScreenChromeRenderer.DESC_BG);

        // 中间金额显示框（把金额夹回当前额度，余额变动后不会显示越界数值）
        amount = clampAmount(amount);
        ScreenChromeRenderer.drawBox(g, L.amtX, L.amtY, L.amtW, L.amtH, ScreenChromeRenderer.SLOT_BG, ScreenChromeRenderer.INK, 2);
        String valStr = String.valueOf(amount);
        float numScale = 1.45f;
        int iconSz = 16;
        int numW = Math.round(font.width(valStr) * numScale);
        int totalW = iconSz + 6 + numW;
        int ax = L.amtX + (L.amtW - totalW) / 2;
        int ay = L.amtY + (L.amtH - iconSz) / 2;
        g.blit(CoinAmountRenderer.COIN_TEXTURE, ax, ay, iconSz, iconSz, 0, 0, 118, 120, 118, 120);
        ScreenChromeRenderer.drawScaledString(g, font, valStr,
                ax + iconSz + 6, L.amtY + (L.amtH - 8 * numScale) / 2f,
                numScale, ScreenChromeRenderer.TEXT_GOLD, true);

        if (adjustable()) {
            ScreenChromeRenderer.drawButton(g, font, "-",
                    L.minusX, L.ctrlY, L.minusW, L.ctrlH,
                    mx, my, amount > minAmount(), ScreenChromeRenderer.BtnStyle.BLUE);
            drawPixelSlider(g, L.sliderX, L.ctrlY, L.sliderW, L.ctrlH, sliderT());
            ScreenChromeRenderer.drawButton(g, font, "+",
                    L.plusX, L.ctrlY, L.plusW, L.ctrlH,
                    mx, my, amount < sliderMax(), ScreenChromeRenderer.BtnStyle.BLUE);
        }

        // ★ 用户要求：删除「零手续费 · 最低 5 星币……」这一行文案的绘制（lang 键保留，不影响其他引用）。
        //   整行绘制（note 计算 + ScreenChromeRenderer.drawWrapped）已删，lang 键保留。

        // 4) 底部右对齐统一按钮：[存储（黄，仅装备银行卡筹码时显示）] + 离去（蓝） + 转账（粉）
        if (hasBankCard()) {
            String storeStr = Component.translatable("gui.dice_game.transfer.store").getString();
            boolean canStore = amount >= TRANSFER_MIN && transferAllowed();
            ScreenChromeRenderer.drawButton(g, font, storeStr,
                    L.storeX, L.btnY, L.btnW, L.btnH,
                    mx, my, canStore, ScreenChromeRenderer.BtnStyle.YELLOW);
        }

        ScreenChromeRenderer.drawButton(g, font, Component.translatable("gui.dice_game.shop_leave").getString(),
                L.leaveX, L.btnY, L.btnW, L.btnH,
                mx, my, true, ScreenChromeRenderer.BtnStyle.BLUE);

        boolean canSubmit = target != null && amount >= TRANSFER_MIN && transferAllowed();
        ScreenChromeRenderer.drawButton(g, font, titleStr,
                L.sendX, L.btnY, L.btnW, L.btnH,
                mx, my, canSubmit, ScreenChromeRenderer.BtnStyle.PINK);

        // 若从商店会话进入，则在屏幕最底部同步绘制 75s 倒计时条
        if (parent != null && !countdown.render(g, width, height)) {
            onClose();
        }
    }

    private void drawPixelSlider(GuiGraphics g, int x, int y, int w, int h, float t) {
        int barH = 10;
        int barY = y + (h - barH) / 2;
        ScreenChromeRenderer.drawPixelXpBar(g, x, barY, w, barH, t, ScreenChromeRenderer.BLUE);
        int knobR = Math.max(5, h / 2 - 1);
        int kx = x + knobR + Math.round((w - knobR * 2) * Mth.clamp(t, 0f, 1f));
        int ky = y + h / 2;
        ScreenChromeRenderer.drawPixelCircle(g, kx, ky, knobR, 1, 2, ScreenChromeRenderer.YELLOW_HI, ScreenChromeRenderer.INK);
    }

    private void drawPlayerList(GuiGraphics g, Layout L, int mx, int my) {
        ScreenChromeRenderer.drawInsetBox(g, L.listX, L.listY, L.listW, L.listH, ScreenChromeRenderer.DESC_BG);
        List<String> names = onlineNames();
        int pad = 5;
        int innerX = L.listX + pad;
        int innerY = L.listY + pad;
        int innerW = L.listW - pad * 2;
        int innerH = L.listH - pad * 2;
        if (names.isEmpty()) {
            ScreenChromeRenderer.drawWrapped(g, font, Component.translatable("text.dice_game.transferscreen.3"),
                    innerX + 4, innerY + 4, innerW - 8, ScreenChromeRenderer.TEXT_MUTED, 10, 2);
            return;
        }
        int rowH = 22;
        int rowGap = 3;
        double contentH = names.size() * (double) (rowH + rowGap) - rowGap;
        double maxSc = Math.max(0.0, contentH - innerH);
        listScroll = Mth.clamp(listScroll, 0.0, maxSc);

        boolean showCoins = !COINS.isEmpty();
        g.enableScissor(innerX, innerY, innerX + innerW, innerY + innerH);
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            int ry = (int) Math.round(innerY + i * (double) (rowH + rowGap) - listScroll);
            if (ry + rowH < innerY || ry > innerY + innerH) {
                continue;
            }
            boolean sel = name.equals(target);
            boolean hover = ScreenChromeRenderer.hit(mx, my, innerX, ry, innerW, rowH);
            int bg = sel ? ScreenChromeRenderer.SLOT_PICKED : (hover ? ScreenChromeRenderer.SLOT_HOVER : ScreenChromeRenderer.SLOT_BG);
            int border = sel ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.INK;
            ScreenChromeRenderer.drawBox(g, innerX, ry, innerW - (maxSc > 0.5 ? 5 : 0), rowH, bg, border, sel ? 2 : 1);

            int rowRight = innerX + innerW - (maxSc > 0.5 ? 9 : 4);
            int textY = ry + (rowH - 8) / 2;

            Player p = onlinePlayer(name);
            String dimKey = p == null ? "" : p.level().dimension().location().toString();
            String dimLabel = p == null ? "?" : ScreenChromeRenderer.dimensionLabel(dimKey);
            int dimCol = p == null ? ScreenChromeRenderer.TEXT_MUTED : ScreenChromeRenderer.dimensionColor(dimKey);
            int dimW = font.width(dimLabel) + 8;
            int dimX = rowRight - dimW;
            ScreenChromeRenderer.drawBox(g, dimX, ry + 4, dimW, rowH - 8, dimCol, ScreenChromeRenderer.INK, 1);
            g.drawString(font, dimLabel, dimX + 4, ry + (rowH - 8) / 2, 0xFF10131C, false);

            int cursorRight = dimX - 5;
            String hpStr = "♥" + (p == null ? "?" : (int) Math.ceil(p.getHealth()));
            int hpW = font.width(hpStr);
            g.drawString(font, hpStr, cursorRight - hpW, textY, ScreenChromeRenderer.TEXT_BAD, false);
            cursorRight -= hpW + 6;

            if (showCoins) {
                Integer c = COINS.get(name);
                if (c != null) {
                    String cs = String.valueOf(c);
                    int cw = font.width(cs);
                    g.drawString(font, cs, cursorRight - cw, textY, ScreenChromeRenderer.TEXT_GOLD, false);
                    g.blit(CoinAmountRenderer.COIN_TEXTURE, cursorRight - cw - 11, textY - 1, 9, 9,
                            0, 0, 118, 120, 118, 120);
                    cursorRight -= cw + 15;
                }
            }

            int maxNameW = Math.max(24, cursorRight - (innerX + 6));
            String shown = font.width(name) <= maxNameW ? name
                    : font.plainSubstrByWidth(name, Math.max(8, maxNameW - 6)) + "…";
            g.drawString(font, shown, innerX + 6, textY,
                    sel ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.TEXT_WHITE, false);
        }
        g.disableScissor();

        if (maxSc > 0.5) {
            ScreenChromeRenderer.drawScrollbarV(g, innerX + innerW - 3, innerY, 3, innerH,
                    (float) listScroll, (float) maxSc, (float) (innerH / contentH));
        }
    }

    // ==================================================================
    // 输入处理
    // ==================================================================

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button != 0) {
            return super.mouseClicked(mx, my, button);
        }
        Layout L = computeLayout();

        // 玩家列表点选
        if (ScreenChromeRenderer.hit(mx, my, L.listX, L.listY, L.listW, L.listH)) {
            List<String> names = onlineNames();
            int innerY = L.listY + 5;
            int rowStride = 25;
            int idx = (int) Math.floor((my - innerY + listScroll) / rowStride);
            if (idx >= 0 && idx < names.size()) {
                UiSound.click();
                target = names.get(idx);
                return true;
            }
        }

        // - / 滑块 / +（按 5 星币档位跳动，Shift 大跨步）
        if (adjustable()) {
            if (ScreenChromeRenderer.hit(mx, my, L.minusX, L.ctrlY, L.minusW, L.ctrlH)) {
                UiSound.click();
                amount = clampAmount(amount - stepIncrement());
                return true;
            }
            if (ScreenChromeRenderer.hit(mx, my, L.plusX, L.ctrlY, L.plusW, L.ctrlH)) {
                UiSound.click();
                amount = clampAmount(amount + stepIncrement());
                return true;
            }
            if (ScreenChromeRenderer.hit(mx, my, L.sliderX - 4, L.ctrlY - 4, L.sliderW + 8, L.ctrlH + 8)) {
                UiSound.click();
                sliding = true;
                applySlider(L, mx);
                return true;
            }
        }

        // 提交按钮（转账模式下余额不足 5 星币 / 目标缺失时禁用）
        if (ScreenChromeRenderer.hit(mx, my, L.sendX, L.btnY, L.btnW, L.btnH)) {
            if (target != null && transferAllowed()) {
                // 发送前再夹一次：额度可能因余额变化而收紧，绝不发一个服务端必拒的金额
                int send = clampAmount(amount);
                if (send >= TRANSFER_MIN) {
                    UiSound.confirm();
                    PacketDistributor.sendToServer(new TransferPayload(target, send));
                }
            }
            return true;
        }

        // 存储按钮（仅装备银行卡筹码时显示；单人可用，无需选中目标玩家）
        if (hasBankCard() && ScreenChromeRenderer.hit(mx, my, L.storeX, L.btnY, L.btnW, L.btnH)) {
            if (transferAllowed()) {
                int store = clampAmount(amount);
                if (store >= TRANSFER_MIN) {
                    UiSound.confirm();
                    PacketDistributor.sendToServer(new StoreCoinPayload(store));
                    amount = clampAmount(amount);
                }
            }
            return true;
        }

        // 离去：返回上一屏（卡牌商店）
        if (ScreenChromeRenderer.hit(mx, my, L.leaveX, L.btnY, L.btnW, L.btnH)) {
            UiSound.cancel();
            Minecraft.getInstance().setScreen(parent);
            return true;
        }

        return super.mouseClicked(mx, my, button);
    }

    /** 滑块位置 → 金额；未装资金终端时吸附到 5 星币档位，余额不足 5 时安全锁死（不除零） */
    private void applySlider(Layout L, double mx) {
        int max = sliderMax();
        int min = minAmount();
        if (max < min) {
            amount = 0;
            return;
        }
        if (max == min) {
            amount = max;
            return;
        }
        float t = Mth.clamp((float) ((mx - L.sliderX) / Math.max(1, L.sliderW)), 0f, 1f);
        amount = clampAmount(Math.round(min + t * (max - min)));
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (sliding && button == 0) {
            applySlider(computeLayout(), mx);
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        sliding = false;
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        Layout L = computeLayout();
        if (ScreenChromeRenderer.hit(mx, my, L.listX, L.listY, L.listW, L.listH)) {
            listScroll -= sy * 18.0;
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            UiSound.cancel();
            Minecraft.getInstance().setScreen(parent);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }
}
