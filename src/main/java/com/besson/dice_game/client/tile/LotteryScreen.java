package com.besson.dice_game.client.tile;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.CardDef;
import com.besson.dice_game.card.CardDefs;
import com.besson.dice_game.client.UiSound;
import com.besson.dice_game.client.chip.ChipClientState;
import com.besson.dice_game.client.shop.ShopCountdown;
import com.besson.dice_game.client.shop.ShopIntro;
import com.besson.dice_game.client.render.ScreenChromeRenderer;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.data.RoleCards;
import com.besson.dice_game.net.LotteryBuyPayload;
import com.besson.dice_game.net.LotteryOpenPayload;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;

/**
 * 抽奖格界面（§128 · 统一像素风格定稿版）。
 *
 * <ul>
 *   <li>居中像素棋盘格底板 + 贴顶「抽奖格」标题牌 + 右上角放大金币 + 底部像素倒计时条；</li>
 *   <li>参考右下角白边金黄像素胶囊抽卡按钮：三个按钮严格<b>下对齐</b>、<b>中间对称分布</b>，
 *       左侧「买 1 张」、右侧「买 10 张」、中间居中放置「离去」。</li>
 * </ul>
 */
public final class LotteryScreen extends Screen {

    private static LotteryScreen instance;

    private int coins;
    private int priceOne;
    private int priceTen;

    private final ShopCountdown countdown = new ShopCountdown();

    /** 抽奖格按钮尺寸缩放系数（0.76 ≈ 原来的 76%，文字仍居中不截断）。 */
    private static final float BTN_K = 0.76f;

    private boolean finished;

    private static final long SHOW_START = System.nanoTime();
    private static final int FULL_BRIGHT = 15728880;
    private static final int BEAM_RGB = 0xFFF3DC;
    /** 展示列表持有真实物品栈，渲染时交给原版 ItemEntityRenderer。 */
    private static final List<ItemStack> EFFECT_CARDS = buildEffectCards();
    private static final List<ItemStack> SKILL_CARDS = buildSkillCards();

    private static List<ItemStack> buildEffectCards() {
        List<ItemStack> out = new ArrayList<>();
        for (CardDef def : CardDefs.randomPool()) {
            var holder = DiceGameMod.cardItem(def.id());
            if (holder != null) {
                out.add(new ItemStack(holder.get()));
            }
        }
        return List.copyOf(out);
    }

    private static List<ItemStack> buildSkillCards() {
        List<ItemStack> out = new ArrayList<>();
        for (int i = 0; i < RoleCards.count(); i++) {
            var holder = DiceGameMod.ROLE_CARDS.get(RoleCards.id(i));
            if (holder != null) {
                out.add(new ItemStack(holder.get()));
            }
        }
        return List.copyOf(out);
    }

    // ==================================================================
    // 十连「竖扇形零散布局」
    // ==================================================================

    /**
     * 十连 10 张卡的槽位：{@code {横向 -1..1, 纵向 0..1}}。
     *
     * <ul>
     *   <li>横向：相对<b>该槽位所在高度的光束半宽</b>的比例（-1 = 光束左缘，+1 = 右缘），
     *       射灯<b>自下而上</b>扩散，所以<b>越靠上的卡越往两侧张开</b> —— 整体呈倒置竖扇形；</li>
     *   <li>纵向：在「卡心可用纵向带宽」里的位置（0 = 光束顶，1 = 贴近底部灯口），
     *       四层（3 / 3 / 2 / 2）高低错开，同层左右再错开几个百分点 —— <b>零散分布</b>，
     *       不是横排一条弧线。</li>
     * </ul>
     */
    private static final float[][] TEN_FAN = {
            // 顶层（离灯口最远，光束最宽）：3 张 —— 张得最开
            {-0.88f, 0.08f},
            {-0.06f, 0.18f},
            {0.86f, 0.12f},
            // 第二层：3 张（正中那张 = 技能卡槽位 SKILL_SLOT）
            {-0.62f, 0.34f},
            {0.04f, 0.44f},
            {0.64f, 0.38f},
            // 第三层：2 张
            {-0.34f, 0.62f},
            {0.36f, 0.68f},
            // 底层（贴近灯口，光束最窄）：2 张 —— 收拢在中间
            {-0.38f, 0.86f},
            {0.40f, 0.92f},
    };

    /** 十连里固定展示技能卡（角色卡）的槽位：第二层正中 —— 保证这 10 张里必定有 1 张技能卡给玩家看。 */
    private static final int SKILL_SLOT = 4;
    private final DisplayItem[] displayItems = new DisplayItem[TEN_FAN.length + 1];

    /** 槽位横向偏移占所在高度光束半宽的比例（留一圈边，卡不出光束）。 */
    private static final float FAN_SPREAD = 0.90f;

    /** 扇形张开角：横向偏移 ±1 对应 ±FAN_TILT_DEG 度（以底部灯口为轴向外张开）。 */
    private static final float FAN_TILT_DEG = 16f;

    private LotteryScreen() {
        super(Component.translatable("gui.dice_game.lottery"));
    }

    /** 服务端下发（打开或刷新余额） */
    public static void show(LotteryOpenPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof LotteryScreen cur) {
            cur.coins = payload.coins();
            cur.priceOne = payload.priceOne();
            cur.priceTen = payload.priceTen();
            cur.countdown.reset();
            instance = cur;
            return;
        }
        LotteryScreen fresh = new LotteryScreen();
        fresh.coins = payload.coins();
        fresh.priceOne = payload.priceOne();
        fresh.priceTen = payload.priceTen();
        instance = fresh;
        if (mc.screen == null) {
            mc.setScreen(fresh);
            return;
        }
        com.besson.dice_game.client.UiTakeover.open(fresh);
    }

    /** 服务端要求关闭（例如会话到期） */
    public static void closeFromServer() {
        Minecraft mc = Minecraft.getInstance();
        if (instance != null && mc.screen == instance) {
            instance.finished = true;
            mc.setScreen(null);
        }
        instance = null;
    }

    @Override
    protected void init() {
        countdown.reset();
        ShopIntro.begin(this);
    }

    /** 关掉 1.21.1 的整屏模糊后处理。 */
    @Override
    protected void renderBlurredBackground(float partialTick) {
        // 故意留空
    }

    private record Layout(int px, int py, int pw, int ph,
                          int oneX, int oneY, int pillW, int pillH,
                          int leaveX, int leaveY, int leaveW, int leaveH,
                          int tenX, int tenY) {
    }

    private Layout computeLayout() {
        int pw = Mth.clamp((int) (width * 0.72f), 312, 468);
        int ph = Mth.clamp((int) (height * 0.68f), 178, 250);
        int px = (width - pw) / 2;
        int py = (height - ph) / 2;

        // 三个按钮严格与面板底部对齐，以面板水平中心为轴严格对称：「买 1 张」|「离去」|「买 10 张」
        // ★ 用户要求：抽奖格按钮整体缩小到原来的 ~76%（宽/高同步收窄，间距一起收紧）。
        //   绘制与命中判定都走同一份 Layout，点击区域与绘制区域严格一致。
        int btnBottom = py + ph - 12;
        int pillH = Mth.clamp(Math.round(ph / 8f * BTN_K), 18, 23);
        int leaveH = Mth.clamp(pillH - 2, 17, 22);
        int leaveW = Mth.clamp(Math.round(pw / 6f * BTN_K), 44, 56);
        int gap = Mth.clamp(Math.round(pw / 32f * BTN_K), 8, 12);
        int pillW = Mth.clamp(Math.round((pw - 32 - leaveW - gap * 2) / 2f * BTN_K), 76, 112);
        int cx = px + pw / 2;
        int leaveX = cx - leaveW / 2;
        int oneX = leaveX - gap - pillW;
        int tenX = leaveX + leaveW + gap;

        int oneY = btnBottom - pillH;
        int tenY = btnBottom - pillH;
        int leaveY = btnBottom - leaveH;
        return new Layout(px, py, pw, ph, oneX, oneY, pillW, pillH, leaveX, leaveY, leaveW, leaveH, tenX, tenY);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);
        Layout L = computeLayout();
        float[] panel = new float[]{L.px, L.py, L.pw, L.ph};
        boolean pushed = ShopIntro.push(g, this, panel);

        ScreenChromeRenderer.drawCheckerPanel(g, L.px, L.py, L.pw, L.ph);
        int headerBottom = ScreenChromeRenderer.drawShopHeader(g, font, L.px, L.py, L.pw,
                Component.translatable("gui.dice_game.lottery").getString(), coins);
        // ★ 筒灯散射光 + 悬浮类 3D 旋转奖品卡（单抽 1 张 / 十连 10 张竖扇形零散、必定含 1 张技能卡）
        drawShowcase(g, L, headerBottom + 4);

        boolean isQueen = ChipClientState.isQueen();
        boolean litOne = Coins.isButtonLit(coins, priceOne, isQueen);
        boolean litTen = Coins.isButtonLit(coins, priceTen, isQueen);
        // 左：买 1 张（白边金黄像素胶囊 + 金币图标与价格圆标）
        ScreenChromeRenderer.drawGachaPillButton(g, font, Component.translatable("gui.dice_game.lottery.draw", 1).getString(), priceOne,
                L.oneX, L.oneY, L.pillW, L.pillH, mouseX, mouseY, litOne);
        // 中：离去（居中对称轴，下对齐）
        ScreenChromeRenderer.drawWhiteRimCapsuleButton(g, font,
                Component.translatable("gui.dice_game.shop_leave").getString(),
                L.leaveX, L.leaveY, L.leaveW, L.leaveH, mouseX, mouseY, true,
                ScreenChromeRenderer.BLUE, ScreenChromeRenderer.BLUE_HI,
                ScreenChromeRenderer.TEXT_WHITE, ScreenChromeRenderer.TEXT_WHITE);
        // 右：买 10 张（与左侧严格对称，下对齐）
        ScreenChromeRenderer.drawGachaPillButton(g, font, Component.translatable("gui.dice_game.lottery.draw", 10).getString(), priceTen,
                L.tenX, L.tenY, L.pillW, L.pillH, mouseX, mouseY, litTen);

        if (pushed) {
            ShopIntro.pop(g);
        }
        // 屏幕最底部统一 75s 倒计时像素进度条
        if (!countdown.render(g, width, height)) {
            onClose();
        }
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button != 0) {
            return super.mouseClicked(mx, my, button);
        }
        Layout L = computeLayout();
        if (ScreenChromeRenderer.hit(mx, my, L.oneX, L.oneY, L.pillW, L.pillH)) {
            if (!Coins.canPay(coins, priceOne, ChipClientState.isQueen())) {
                UiSound.cancel();
                return true;
            }
            UiSound.confirm();
            PacketDistributor.sendToServer(new LotteryBuyPayload(1));
            return true;
        }
        if (ScreenChromeRenderer.hit(mx, my, L.tenX, L.tenY, L.pillW, L.pillH)) {
            if (!Coins.canPay(coins, priceTen, ChipClientState.isQueen())) {
                UiSound.cancel();
                return true;
            }
            UiSound.confirm();
            PacketDistributor.sendToServer(new LotteryBuyPayload(10));
            return true;
        }
        if (ScreenChromeRenderer.hit(mx, my, L.leaveX, L.leaveY, L.leaveW, L.leaveH)) {
            UiSound.cancel();
            onClose();
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public void onClose() {
        if (!finished) {
            finished = true;
            PacketDistributor.sendToServer(new com.besson.dice_game.net.LotteryClosePayload());
        }
        instance = null;
        super.onClose();
    }

    @Override
    public void removed() {
        if (!finished) {
            finished = true;
            PacketDistributor.sendToServer(new com.besson.dice_game.net.LotteryClosePayload());
        }
        instance = null;
        super.removed();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ==================================================================
    // 抽奖动效实现
    // ==================================================================

    /**
     * 在「买 1 张」与「买 10 张」两个按钮上方各画一束筒灯散射光，并在光束里悬浮展示奖品卡：
     * 单抽 1 张（定期换一张）、十连 10 张「竖扇形零散」分布（上下四层高低错开，固定含 1 张技能卡）。
     */
    private void drawShowcase(GuiGraphics g, Layout L, int headerBottom) {
        int beamTop = headerBottom + 2;
        int beamBottom = L.oneY - 2;
        int space = beamBottom - beamTop;
        if (space < 24 || (EFFECT_CARDS.isEmpty() && SKILL_CARDS.isEmpty())) {
            return;
        }
        double t = (System.nanoTime() - SHOW_START) / 1_000_000_000d;
        int innerL = L.px + 4;
        int innerR = L.px + L.pw - 4;
        int midX = L.px + L.pw / 2;

        float oneCx = L.oneX + L.pillW / 2f;
        float oneBotHalf = Math.max(3f, L.pillW * 0.10f);
        float oneTopHalf = Math.min(L.pillW * 0.62f,
                Math.max(10f, Math.min(oneCx - innerL, midX - oneCx)));
        drawSpotBeam(g, oneCx, beamTop, beamBottom, oneTopHalf, oneBotHalf, innerL, innerR);

        int oneH = Mth.clamp(Math.round(space * 0.52f), 34, 62);
        float oneCy = beamTop + space * 0.42f;
        int cycle = (int) (t / 2.8d);
        ItemStack oneCard = (cycle % 5 == 4)
                ? pick(SKILL_CARDS, cycle, EFFECT_CARDS)
                : pick(EFFECT_CARDS, cycle * 7, SKILL_CARDS);
        drawDisplayItem(g, TEN_FAN.length, oneCard, oneCx, oneCy, oneH, t);

        float tenCx = L.tenX + L.pillW / 2f;
        float tenBotHalf = Math.max(6f, L.pillW * 0.30f);
        float tenTopHalf = Math.min(Math.max(L.pillW * 0.95f, 60f),
                Math.max(14f, Math.min(tenCx - midX, innerR - tenCx)));
        drawSpotBeam(g, tenCx, beamTop, beamBottom, tenTopHalf, tenBotHalf, innerL, innerR);

        int tenH = Mth.clamp(Math.round(space * 0.26f), 18, 40);
        float bandTop = beamTop + tenH / 2f + 1f;
        float bandH = Math.max(1f, space - tenH - 5f);
        int tick = (int) (t / 3.4d);
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < TEN_FAN.length; i++) {
                boolean skill = i == SKILL_SLOT;
                if (skill != (pass == 1)) {
                    continue;
                }
                float nx = TEN_FAN[i][0];
                float ny = TEN_FAN[i][1];
                float cy = bandTop + ny * bandH;
                float k = Mth.clamp((cy - beamTop) / (float) space, 0f, 1f);
                float half = Mth.lerp(k, tenTopHalf, tenBotHalf) * FAN_SPREAD;
                float cx = Mth.clamp(tenCx + nx * half,
                        innerL + tenH * 0.6875f / 2f + 3f, innerR - tenH * 0.6875f / 2f - 3f);
                ItemStack card = skill
                        ? pick(SKILL_CARDS, tick, EFFECT_CARDS)
                        : pick(EFFECT_CARDS, tick * 3 + i * 5, SKILL_CARDS);
                drawDisplayItem(g, i, card, cx, cy, tenH, t + i * 0.31d);
            }
        }
    }

    private static ItemStack pick(List<ItemStack> pool, int index, List<ItemStack> fallback) {
        List<ItemStack> use = pool.isEmpty() ? fallback : pool;
        return use.isEmpty() ? ItemStack.EMPTY : use.get(Math.floorMod(index, use.size()));
    }

    /**
     * 画一束<b>从底部向上</b>扩散的筒灯散射光：三层半透明梯形（外宽内窄）自灯口（底部）向上逐行渐隐，
     * 底部再叠一圈灯口光晕。
     */
    private static void drawSpotBeam(GuiGraphics g, float cx, int topY, int bottomY,
                                     float topHalf, float bottomHalf, int clipL, int clipR) {
        int h = bottomY - topY;
        if (h <= 0) {
            return;
        }
        float[] widthK = {1.00f, 0.66f, 0.34f};
        int[] alphaLamp = {0x16, 0x24, 0x36};   // 灯口（底部）最亮
        int[] alphaFar = {0x05, 0x0A, 0x12};    // 光束顶（离灯口最远）最暗
        for (int layer = 0; layer < widthK.length; layer++) {
            for (int dy = 0; dy < h; dy += 2) {
                float k = dy / (float) h;
                float half = Mth.lerp(k, topHalf, bottomHalf) * widthK[layer];
                int a = alphaFar[layer] + Math.round((alphaLamp[layer] - alphaFar[layer]) * k);
                int x0 = Math.max(clipL, Math.round(cx - half));
                int x1 = Math.min(clipR, Math.round(cx + half));
                if (x1 <= x0 || a <= 0) {
                    continue;
                }
                g.fill(x0, topY + dy, x1, Math.min(bottomY, topY + dy + 2), (a << 24) | BEAM_RGB);
            }
        }
        ScreenChromeRenderer.fillPixelCircle(g, Math.round(cx), bottomY - 2, 4, 1, 0x38FFFFFF);
    }

    /** 同一槽位复用本地实体，保持原版随机的浮动相位在逐帧渲染时稳定。 */
    private void drawDisplayItem(GuiGraphics g, int slot, ItemStack stack,
                                 float cx, float cy, int itemHeight, double ageSeconds) {
        Minecraft mc = Minecraft.getInstance();
        if (stack.isEmpty() || mc.level == null) {
            return;
        }
        DisplayItem current = displayItems[slot];
        if (current == null || current.level() != mc.level) {
            current = new DisplayItem(mc.level, stack);
            displayItems[slot] = current;
        } else if (current.source != stack) {
            current.setItem(stack.copy());
            current.source = stack;
        }
        DisplayItem display = current;
        double ageTicks = ageSeconds * 20.0D;
        display.displayAge = (int) ageTicks;
        float partialTick = (float) (ageTicks - display.displayAge);

        PoseStack pose = g.pose();
        pose.pushPose();
        // 卡牌 ground 展示高度为 0.5 世界单位，按 itemHeight / 0.5F 均匀缩放使屏幕像素高度与 itemHeight 一致；
        // z=200 为 360° 旋转预留充足深度避免穿板或被裁剪；-0.30F 补偿 ItemEntityRenderer 自身的地面抬升偏移。
        pose.translate(cx, cy, 200.0F);
        float scale = itemHeight / 0.5F;
        pose.scale(scale, -scale, scale);
        pose.translate(0.0F, -0.30F, 0.0F);

        var dispatcher = mc.getEntityRenderDispatcher();
        dispatcher.setRenderShadow(false);
        Lighting.setupForEntityInInventory();
        try {
            g.drawManaged(() -> dispatcher.getRenderer(display)
                    .render(display, 0.0F, partialTick, pose, g.bufferSource(), FULL_BRIGHT));
        } finally {
            dispatcher.setRenderShadow(true);
            Lighting.setupFor3DItems();
            pose.popPose();
        }
    }

    private static final class DisplayItem extends ItemEntity {
        private ItemStack source;
        private int displayAge;

        private DisplayItem(Level level, ItemStack stack) {
            super(level, 0.0D, 0.0D, 0.0D, stack.copy());
            source = stack;
        }

        @Override
        public int getAge() {
            return displayAge;
        }
    }
}
