package com.besson.dice_game.client.tile;

import java.util.ArrayList;
import java.util.List;

import com.besson.dice_game.Config;
import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.client.UiSound;
import com.besson.dice_game.client.render.ScreenChromeRenderer;
import com.besson.dice_game.event.TileEvents;
import com.besson.dice_game.tile.CrossroadPickPayload;
import com.besson.dice_game.tile.CrossroadScreenProtocol;
import com.besson.dice_game.tile.CrossroadSession;
import com.besson.dice_game.tile.TileEffect;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 岔路选择界面。
 *
 * <p>布局走配置（config/dice_game-client.toml 的 [crossroad] 段）。</p>
 */
public class CrossroadScreen extends Screen {

    private static final ResourceLocation FRAME =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "textures/gui/tile/frame.png");
    /** 素材原始尺寸 */
    private static final int RAW_W = 90;
    private static final int RAW_H = 128;
    /** 图标/按钮的贴图原始尺寸（128 / 308x102），绘制时缩放到下面的显示尺寸 */
    private static final int TEX_ICON = 128;
    private static final int TEX_BTN_W = 308;
    private static final int TEX_BTN_H = 102;
    /** 显示尺寸（逻辑像素） */
    private static final int ICON_BASE = 40;
    private static final int BTN_BASE_W = 80;
    private static final int BTN_BASE_H = 27;

    private static final String[] ORDINALS = {"一", "二", "三", "四"};

    /** 事件名在下部深色区里的最大占位高度（逻辑像素，按 1.0 倍算） */
    private static final float EVENT_NAME_MAX_H = 13f;

    private final List<List<TileEffect>> options;
    /**
     * 事件二选一模式（role_28 麻烦侦探主动）：非空时每个元素就是一张事件卡 ——
     * <b>事件名写在下部深色区（原地块格位置），事件图标画在中上方空白处</b>。
     * 为空 = 普通岔路口，行为与改造前完全一致。
     */
    private final List<TileEvents.Type> eventOptions;
    private int selected = 0;
    /** 倒计时总时长（秒，与非星斗场临时 GUI 统一为 75 秒） */
    private static final float TIME_LIMIT = 75f;
    private static final ResourceLocation STAR = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "textures/gui/arena2/star.png");
    private long openAt;
    private boolean warned;
    /** 鼠标按住中的选项（-1 表示没有） */
    private int holdingIndex = -1;
    /** 每个选项的地块横向滚动量 */
    private final float[] scroll = new float[8];
    private int dragIndex = -1;
    private double dragStartX;
    private float dragStartScroll;

    /** 路障地块所在的选项下标（-1 = 本组没有路障） */
    private final int barrierOption;

    public CrossroadScreen(List<List<TileEffect>> options) {
        this(options, -1);
    }

    public CrossroadScreen(List<List<TileEffect>> options, int barrierOption) {
        super(Component.translatable("gui.dice_game.crossroad"));
        this.options = options;
        this.eventOptions = List.of();
        this.barrierOption = barrierOption;
        this.openAt = System.nanoTime();
    }

    /** 事件二选一（role_28 麻烦侦探主动）：复用岔路口界面画事件卡。 */
    private CrossroadScreen(List<TileEvents.Type> eventOptions, boolean isEventMode) {
        super(Component.translatable("gui.dice_game.crossroad"));
        this.options = List.of();
        this.eventOptions = eventOptions;
        this.barrierOption = -1;
        this.openAt = System.nanoTime();
    }

    /** 收到服务端选项：延迟到骰子动画出点数时再弹 */
    public static void open(String data) {
        CrossroadLauncher.request(data);
    }

    /** 真正打开界面 */
    public static void openNow(String data) {
        if (CrossroadScreenProtocol.isEventPick(data)) {
            // 事件二选一（麻烦侦探主动）：与技能同时使用，不等骰子动画，直接弹。
            List<TileEvents.Type> events = decodeEvents(
                    data.substring(CrossroadScreenProtocol.EVENT_PREFIX.length()));
            if (!events.isEmpty()) {
                Minecraft.getInstance().setScreen(new CrossroadScreen(events, true));
                UiSound.play(DiceGameMod.SND_UI_EVENT_IN);
            }
            return;
        }
        // data 可能是 "…;3"：分号后面是「路障地块所在的选项下标」（-1 / 缺省 = 没有路障）
        int barrier = -1;
        String body = data;
        int semi = data.lastIndexOf(';');
        if (semi >= 0) {
            body = data.substring(0, semi);
            try {
                barrier = Integer.parseInt(data.substring(semi + 1).trim());
            } catch (NumberFormatException ignored) {
                barrier = -1;
            }
        }
        List<List<TileEffect>> opts = CrossroadSession.decode(body);
        if (!opts.isEmpty()) {
            Minecraft.getInstance().setScreen(new CrossroadScreen(opts, barrier));
            UiSound.play(DiceGameMod.SND_UI_EVENT_IN);
        }
    }

    /** {@code "rush|poison"} → 事件列表；未知 id 静默跳过（版本不一致时不炸包）。 */
    private static List<TileEvents.Type> decodeEvents(String body) {
        List<TileEvents.Type> out = new ArrayList<>();
        if (body == null || body.isEmpty()) {
            return out;
        }
        for (String raw : body.split("\\|")) {
            String token = raw.trim();
            if (token.isEmpty()) {
                continue;
            }
            for (TileEvents.Type t : TileEvents.Type.values()) {
                if (t.name().equalsIgnoreCase(token)) {
                    out.add(t);
                    break;
                }
            }
        }
        return out;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }



    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    /**
     * 覆盖背景渲染：既不压暗也不做原版“菜单背景模糊”
     * （默认实现会模糊整个帧缓冲，连手持和快捷栏一起糊）。
     */
    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // 故意留空
    }

    // ------------------------------------------------------------------
    // 参数
    // ------------------------------------------------------------------

    private float scale() {
        return Config.f(Config.CROSSROAD_SCALE, 1.0);
    }

    /** 选项整体缩小 30% */
    private float optionScale() {
        return 0.70f;
    }

    private float hoverScale() {
        return Config.f(Config.CROSSROAD_HOVER, 1.06f);
    }

    private int gap() {
        return Math.round(Config.i(Config.CROSSROAD_GAP, 12) * scale());
    }

    private float frameW() {
        return RAW_W * scale() * optionScale();
    }

    private float frameH() {
        return RAW_H * scale() * optionScale();
    }

    private float top() {
        return this.height * Config.f(Config.CROSSROAD_TOP_RATIO, 0.28f)
                + Config.i(Config.CROSSROAD_OFFSET_Y, 0);
    }

    /** 选项个数：事件二选一与普通岔路共用同一套布局计算 */
    private int n() {
        return eventOptions.isEmpty() ? options.size() : eventOptions.size();
    }

    private float left() {
        int n = n();
        float total = n * frameW() + (n - 1) * gap();
        return (this.width - total) / 2f + Config.i(Config.CROSSROAD_OFFSET_X, 0);
    }

    private float frameX(int i) {
        return left() + i * (frameW() + gap());
    }

    /** 按住时 0.92，松开恢复 1.0 */
    private float pressScale(int i) {
        return holdingIndex == i ? 0.92f : 1f;
    }

    // ------------------------------------------------------------------

    private void drawTex(GuiGraphics g, ResourceLocation rl, float x, float y,
                         float w, float h, int tw, int th) {
        int ix = Math.round(x);
        int iy = Math.round(y);
        int iw = Math.round(w);
        int ih = Math.round(h);
        if (iw == tw && ih == th) {
            g.blit(rl, ix, iy, 0f, 0f, tw, th, tw, th);
            return;
        }
        var pose = g.pose();
        pose.pushPose();
        pose.translate(ix, iy, 0f);
        pose.scale(w / tw, h / th, 1f);
        g.blit(rl, 0, 0, 0f, 0f, tw, th, tw, th);
        pose.popPose();
    }

    private void drawScaledText(GuiGraphics g, String text, int cx, int y, float s, int color) {
        var pose = g.pose();
        pose.pushPose();
        pose.translate(cx, y, 0f);
        pose.scale(s, s, 1f);
        g.drawCenteredString(this.font, text, 0, 0, color);
        pose.popPose();
    }

    /** 深色区起始比例 */
    private static final float DARK_TOP = 0.76f;

    /** 悬停：只算上半部分（深色区不触发选中/放大） */
    private int hovered(int mouseX, int mouseY) {
        int n = n();
        float top = top();
        float fw = frameW();
        float fh = frameH();
        for (int i = 0; i < n; i++) {
            float x = frameX(i);
            if (mouseX >= x && mouseX <= x + fw
                    && mouseY >= top && mouseY <= top + fh * DARK_TOP) {
                return i;
            }
        }
        return -1;
    }

    /** 是否落在某个选项的深色区（用于拖动浏览地块） */
    private int darkHit(int mouseX, int mouseY) {
        int n = n();
        float top = top();
        float fw = frameW();
        float fh = frameH();
        for (int i = 0; i < n; i++) {
            float x = frameX(i);
            if (mouseX >= x && mouseX <= x + fw
                    && mouseY >= top + fh * DARK_TOP && mouseY <= top + fh) {
                return i;
            }
        }
        return -1;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int n = n();
        boolean events = !eventOptions.isEmpty();
        float topF = top();
        float fwF = frameW();
        float fhF = frameH();
        int hovered = hovered(mouseX, mouseY);
        float hs = hoverScale();

        // 选项区域压暗：高度 = 选项框 + 上下各一小段，横向铺满
        int bandPad = Math.round(10 * scale());
        int bandTop = Math.round(topF - bandPad);
        int bandBottom = Math.round(topF + fhF + bandPad);
        g.fill(0, bandTop, this.width, bandBottom, 0x99000000);

        // 6) 顶部字幕（裸白字 4 向黑描边）
        drawScaledOutlined(g, events ? "麻烦侦探" : "岔路口", this.width / 2,
                Math.round(this.height * 0.055f), 2.1f, ScreenChromeRenderer.TEXT_WHITE);
        drawScaledOutlined(g, events ? "要触发哪个事件呢……" : "要走哪里呢……", this.width / 2,
                Math.round(this.height * 0.055f + 24), 1.05f, ScreenChromeRenderer.TEXT_SOFT);
        for (int i = 0; i < n; i++) {
            float x = frameX(i);
            float mul = (i == hovered) ? hs : 1f;
            mul *= pressScale(i);
            float w = fwF * mul;
            float h = fhF * mul;
            float dx = x + (fwF - w) / 2f;
            float dy = topF + (fhF - h) / 2f;

            drawTex(g, FRAME, dx, dy, w, h, RAW_W, RAW_H);
            if (i == selected) {
                ScreenChromeRenderer.drawBorder(g, Math.round(dx) - 3, Math.round(dy) - 3,
                        Math.round(w) + 6, Math.round(h) + 6, ScreenChromeRenderer.LIME, 3);
            }
            // 7) 选项内上部字幕
            drawScaledText(g, events ? "事件" + ORDINALS[Math.min(i, ORDINALS.length - 1)]
                            : "岔路" + ORDINALS[Math.min(i, ORDINALS.length - 1)],
                    Math.round(dx + w / 2f), Math.round(dy + h * 0.14f),
                    mul, 0xFFE8E8E8);

            if (events) {
                // 事件二选一：图标画在中上方空白处，事件名写在下部深色区（原地块格位置）
                drawEventCard(g, eventOptions.get(i), dx, dy, w, h, mul);
                continue;
            }

            // 5) 地块图标：横向排列，完全落在下部深色区域内，可左右拖动查看
            List<TileEffect> tiles = options.get(i);
            int count = tiles.size();
            float areaX0 = dx + 6 * mul;
            float areaX1 = dx + w - 6 * mul;
            float areaTop = dy + h * 0.76f;
            float areaBottom = dy + h - 6 * mul;
            float areaW = areaX1 - areaX0;
            float icon = ICON_BASE * scale() * optionScale() * 0.62f * mul;
            float igap = icon * 0.04f;
            float total = count * icon + Math.max(0, count - 1) * igap;
            float maxScroll = Math.max(0f, total - areaW);
            if (scroll[i] > maxScroll) {
                scroll[i] = maxScroll;
            }
            if (scroll[i] < 0) {
                scroll[i] = 0;
            }
            float startX = total <= areaW ? (areaX0 + (areaW - total) / 2f) : (areaX0 - scroll[i]);
            float iconY = (areaTop + areaBottom) / 2f - icon / 2f;
            // 蒙版：只显示深色区内的部分
            g.enableScissor(Math.round(areaX0), Math.round(areaTop),
                    Math.round(areaX1), Math.round(areaBottom));
            for (int k = 0; k < count; k++) {
                TileEffect e = tiles.get(k);
                // P0-1：贴图路径统一走 TileEffect.iconPath()（内部是稳定 id），
                // 与协议用的 id 同源，不再各自拼 name().toLowerCase()。
                ResourceLocation tex = ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID,
                        "textures/" + e.iconPath());
                float ik = icon;
                drawTex(g, tex, startX + k * (icon + igap),
                        iconY, ik, ik, TEX_ICON, TEX_ICON);
            }
            g.disableScissor();

            // 第 4 条：这个选项里有路障地块 → 在选项中间纯色区域画一张路障卡
            if (i == barrierOption) {
                var cardItem = DiceGameMod.CARDS.get(DiceGameMod.CARDS_KEY_ROADBLOCK);
                if (cardItem != null) {
                    int side = Math.round(Math.min(w, h) * 0.26f);
                    int cxp = Math.round(dx + w / 2f - side / 2f);
                    int cyp = Math.round(dy + h * 0.46f - side / 2f);
                    int pad = Math.max(2, Math.round(2 * mul));
                    g.fill(cxp - pad, cyp - pad, cxp + side + pad, cyp + side + pad, 0xCC160F1C);
                    g.fill(cxp - pad - 1, cyp - pad - 1, cxp + side + pad + 1,
                            cyp + side + pad + 1, 0xFFE05A5A);
                    g.renderItem(new net.minecraft.world.item.ItemStack(cardItem.get()),
                            cxp + Math.round(side * 0.12f), cyp + Math.round(side * 0.12f));
                }
            }
        }

        // 倒计时（75 秒，超时自动选择当前选中岔路，统一置于屏幕最底部）
        float elapsed = (System.nanoTime() - openAt) / 1_000_000_000f;
        float remain = TIME_LIMIT - elapsed;
        if (remain <= 0f) {
            sendPick();
            this.onClose();
            return;
        }
        int barX0 = Math.round(this.width * 0.14f);
        int barX1 = Math.round(this.width * 0.86f);
        int barY = this.height - 8;
        int sec = (int) Math.ceil(remain);
        if (sec <= 5 && !warned) {
            warned = true;
            UiSound.play(DiceGameMod.SND_UI_TIME_WARNING);
        }
        float k = Math.max(0f, Math.min(1f, remain / TIME_LIMIT));
        ScreenChromeRenderer.drawPixelXpBar(g, barX0, barY - 2, barX1 - barX0, 8, k, ScreenChromeRenderer.TEXT_CYAN);
        float sz = Math.max(8f, Math.min(14f, (barX1 - barX0) * 0.024f));
        float sx = barX0 + (barX1 - barX0) * k;
        g.blit(STAR, Math.round(sx - sz / 2), Math.round(barY - sz / 2 + 2),
                0f, 0f, Math.round(sz), Math.round(sz), Math.round(sz), Math.round(sz));

        // 3) 右下角确定按钮（下移与屏幕底部协调对齐，紧贴倒计时条上方）
        float bw = BTN_BASE_W * scale();
        float bh = BTN_BASE_H * scale();
        int margin = Math.round(Config.i(Config.CROSSROAD_BUTTON_MARGIN, 16) * scale());
        int bx = this.width - margin - Math.round(bw);
        int by = this.height - margin - Math.round(bh) - 10;
        ScreenChromeRenderer.drawButton(g, this.font, "确定", bx, by, Math.round(bw), Math.round(bh),
                mouseX, mouseY, true, ScreenChromeRenderer.BtnStyle.PINK);

        super.render(g, mouseX, mouseY, partialTick);
    }

    private void drawScaledOutlined(GuiGraphics g, String text, int cx, int y, float s, int color) {
        var pose = g.pose();
        pose.pushPose();
        pose.translate(cx, y, 0f);
        pose.scale(s, s, 1f);
        ScreenChromeRenderer.drawOutlinedCentered(g, this.font, text, 0, 0, color, ScreenChromeRenderer.INK);
        pose.popPose();
    }

    /**
     * 事件卡（事件二选一专用）：图标画在<b>中上方的空白处</b>，事件名写在下部深色区
     * （<b>原地块格位置</b>）。事件名太宽时按比例缩小，保证不出深色区。
     */
    private void drawEventCard(GuiGraphics g, TileEvents.Type type, float dx, float dy,
                               float w, float h, float mul) {
        // ① 事件图标：上半空白区（「事件一」小标题之下、深色区之上）居中，底图 + 前景双层绘制
        float blankTop = dy + h * 0.26f;
        float blankBottom = dy + h * DARK_TOP - 3f * mul;
        float side = Math.max(4f, Math.min(w * 0.52f, blankBottom - blankTop));
        float iconX = dx + (w - side) / 2f;
        float iconY = blankTop + (blankBottom - blankTop - side) / 2f;
        ResourceLocation bgTex = TileEventBanner.eventBgTexture(type);
        ResourceLocation fgTex = TileEventBanner.eventFgTexture(type);
        int fgSize = TileEventBanner.eventFgTexSize(type);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        drawTex(g, bgTex, iconX, iconY, side, side,
                TileEventBanner.EVENT_BG_TEX_SIZE, TileEventBanner.EVENT_BG_TEX_SIZE);
        drawTex(g, fgTex, iconX, iconY, side, side, fgSize, fgSize);
        RenderSystem.disableBlend();

        // ② 事件名：下部深色区（与地块图标同一块区域）居中
        float areaTop = dy + h * DARK_TOP;
        float areaBottom = dy + h - 6f * mul;
        String label = type.label();
        float boxW = (w - 8f * mul) * mul;
        float boxH = (areaBottom - areaTop) * mul;
        float s = Math.max(0.5f, Math.min(mul,
                Math.min(boxW / Math.max(1f, this.font.width(label)),
                        boxH / Math.max(1f, this.font.lineHeight))));
        float cy = (areaTop + areaBottom) / 2f;
        float ty = cy - this.font.lineHeight * s / 2f;
        drawScaledOutlined(g, label, Math.round(dx + w / 2f), Math.round(ty), s,
                ScreenChromeRenderer.TEXT_WHITE);
    }

    /** 把选中的下标回传服务端（事件二选一与普通岔路共用同一个包，服务端按会话分流）。 */
    private void sendPick() {
        com.besson.dice_game.net.ClientNet.send(new CrossroadPickPayload(selected));
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 256) {          // ESC
            Minecraft mc = Minecraft.getInstance();
            mc.setScreen(new CrossroadPauseScreen(this));
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0) {
            holdingIndex = -1;
            dragIndex = -1;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (button == 0 && dragIndex >= 0) {
            scroll[dragIndex] = dragStartScroll - (float) (mouseX - dragStartX) * 1.4f;
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) {
            return super.mouseClicked(mouseX, mouseY, button);
        }
        boolean events = !eventOptions.isEmpty();

        int hit = hovered((int) mouseX, (int) mouseY);
        if (hit >= 0) {
            UiSound.click();
            selected = hit;
            holdingIndex = hit;
            if (!events) {
                // 只有普通岔路的地块图标区可拖动浏览；事件卡是固定的一张图
                dragIndex = hit;
                dragStartX = mouseX;
                dragStartScroll = scroll[hit];
            }
            return true;
        }
        int dark = darkHit((int) mouseX, (int) mouseY);
        if (dark >= 0 && !events) {
            // 深色区：只拖动浏览，不选中、不放大
            dragIndex = dark;
            dragStartX = mouseX;
            dragStartScroll = scroll[dark];
            return true;
        }

        float bw = BTN_BASE_W * scale();
        float bh = BTN_BASE_H * scale();
        int margin = Math.round(Config.i(Config.CROSSROAD_BUTTON_MARGIN, 16) * scale());
        int bx = this.width - margin - Math.round(bw);
        int by = this.height - margin - Math.round(bh) - 10;
        if (mouseX >= bx && mouseX <= bx + bw && mouseY >= by && mouseY <= by + bh) {
            UiSound.click();
            sendPick();
            this.onClose();
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }
}
