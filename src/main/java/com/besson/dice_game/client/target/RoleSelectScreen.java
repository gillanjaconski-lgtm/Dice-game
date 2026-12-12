package com.besson.dice_game.client.target;

import java.util.ArrayList;
import java.util.List;

import org.lwjgl.glfw.GLFW;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ChipText;
import com.besson.dice_game.client.UiSound;
import com.besson.dice_game.client.render.ScreenChromeRenderer;
import com.besson.dice_game.data.RoleCards;
import com.besson.dice_game.net.ClientNet;
import com.besson.dice_game.net.RoleSelectChoosePayload;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * 「自选卡」界面：列出全部可选技能卡（role_01 ~ role_30），点选 + 确认后把编号发回服务端。
 *
 * <p>视觉 / 布局完全复用定向骰点（遥控骰子选点数）用的 {@link TilePickScreen}：
 * 同一套 {@link TargetMetrics} 面板 / 列表 / 按钮矩形、同一套 {@link ScreenChromeRenderer} 棋盘格底板、
 * 粉红标题牌、滚动列表与「确认 / 取消」按钮。</p>
 *
 * <p>区别只有两处：</p>
 * <ul>
 *   <li>候选项是固定的全部技能卡（不靠服务端下发名单，客户端只把选中的<b>编号</b>发回去，
 *       能不能换由服务端 {@code data.RoleSelectCards#redeem} 说了算）；</li>
 *   <li>每行左侧按真实物品栈渲染对应的<b>技能卡模型</b>（含卡底与角色物品/图标层）。</li>
 * </ul>
 */
public class RoleSelectScreen extends Screen {

    /** 行高：18 = 物品图标 + 上下各 1px 余量 */
    private static final int ROW_H = 18;
    /** 物品图标在行内的绘制边长（原版 16×16 物品缩放到行内尺寸） */
    private static final int ICON = 16;

    private final String title;
    private final List<Entry> entries = new ArrayList<>();
    private final ScrollList list = new ScrollList();
    private int selected = -1;
    private boolean done;
    private boolean pressInRows;

    private record Entry(int index, String name, ItemStack stack) {
    }

    public RoleSelectScreen(int count) {
        super(Component.literal(ChipText.resolve("gui.dice_game.role_select")));
        this.title = ChipText.resolve("gui.dice_game.role_select");
        int n = Math.max(0, Math.min(count, RoleCards.count()));
        for (int i = 0; i < n; i++) {
            var holder = DiceGameMod.ROLE_CARDS.get(RoleCards.id(i));
            ItemStack stack = holder == null ? ItemStack.EMPTY : new ItemStack(holder.get());
            entries.add(new Entry(i + 1, RoleCards.name(i), stack));
        }
    }

    /** 服务端下发「打开自选界面」：解析 + 打开 */
    public static void open(int count) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof RoleSelectScreen old) {
            old.done = true;
        }
        mc.setScreen(new RoleSelectScreen(count));
        UiSound.play(DiceGameMod.SND_UI_EVENT_IN);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // 不压暗：和定向骰点界面一样，选的时候要看得到世界
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        float[] panel = TargetMetrics.rect("panel", width, height);
        int px = (int) panel[0];
        int py = (int) panel[1];
        int pw = (int) panel[2];
        int ph = (int) panel[3];
        ScreenChromeRenderer.drawCheckerPanel(g, px, py, pw, ph);

        // 居中贴顶粉红标题牌（与 TilePickScreen 同款）
        int tagW = Math.max(88, font.width(title) + 32);
        int tagH = 18;
        int tagX = px + (pw - tagW) / 2;
        int tagY = py + 3;
        g.fill(tagX, tagY, tagX + tagW, tagY + tagH, ScreenChromeRenderer.PINK);
        g.fill(tagX, tagY, tagX + 2, tagY + tagH, ScreenChromeRenderer.INK);
        g.fill(tagX + tagW - 2, tagY, tagX + tagW, tagY + tagH, ScreenChromeRenderer.INK);
        g.fill(tagX, tagY + tagH - 2, tagX + tagW, tagY + tagH, ScreenChromeRenderer.INK);
        g.drawCenteredString(font, title, tagX + tagW / 2, tagY + 3, ScreenChromeRenderer.TEXT_WHITE);

        float[] rr = effectiveRowsRect();
        ScreenChromeRenderer.drawInsetBox(g, (int) rr[0] - 2, (int) rr[1] - 2, (int) rr[2] + 4, (int) rr[3] + 4,
                ScreenChromeRenderer.DESC_BG);
        if (entries.isEmpty()) {
            centered(g, "没有可选项", rr, ScreenChromeRenderer.TEXT_BAD);
        } else {
            double contentH = entries.size() * (double) ROW_H;
            double viewH = rr[3];
            list.setScroll(list.scroll(), contentH, viewH);
            int x0 = (int) rr[0];
            int y0 = (int) rr[1];
            int x1 = (int) (rr[0] + rr[2]);
            int y1 = (int) (rr[1] + rr[3]);
            g.enableScissor(x0, y0, x1, y1);
            for (int i = 0; i < entries.size(); i++) {
                float ry = (float) (rr[1] + i * (double) ROW_H - list.scroll());
                if (ry + ROW_H < rr[1] - 1 || ry > rr[1] + rr[3] + 1) {
                    continue;
                }
                boolean hover = !list.isDragging() && in(rr[0], ry, rr[2], ROW_H, mouseX, mouseY);
                drawRow(g, entries.get(i), rr[0], ry, rr[2], ROW_H, hover, i == selected);
            }
            g.disableScissor();
            drawScrollbar(g, rr, contentH, viewH);
        }

        float[] hint = TargetMetrics.rect("hint", width, height);
        centered(g, "双击快捷确认", hint, ScreenChromeRenderer.TEXT_MUTED);
        drawButton(g, "btn_confirm", "确认", mouseX, mouseY);
        drawButton(g, "btn_cancel", "取消", mouseX, mouseY);

    }

    /** 滚动条：内容装不下时在右侧画一条细玫红像素滚动条 */
    private void drawScrollbar(GuiGraphics g, float[] rr, double contentH, double viewH) {
        if (contentH <= viewH + 0.5) {
            return;
        }
        ScreenChromeRenderer.drawScrollbarV(g, (int) (rr[0] + rr[2]) - 4, (int) rr[1], 3, (int) rr[3],
                (float) list.scroll(), (float) (contentH - viewH), (float) (viewH / contentH));
    }

    private void drawRow(GuiGraphics g, Entry e, float x, float y, float w, int h,
                         boolean hover, boolean sel) {
        int rx = (int) x + 1;
        int ry = (int) y + 1;
        int rw = Math.max(4, (int) w - 2);
        int rh = Math.max(4, h - 2);
        int bg = sel ? ScreenChromeRenderer.SLOT_PICKED : (hover ? ScreenChromeRenderer.SLOT_HOVER : ScreenChromeRenderer.SLOT_BG);
        ScreenChromeRenderer.drawBox(g, rx, ry, rw, rh, bg, sel ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.INK, sel ? 2 : 1);
        // 渲染技能卡真实物品栈（含卡底与中间角色物品/图标层）
        int icon = Math.min(ICON, Math.max(4, rh - 2));
        int ix = rx + 4;
        int iy = ry + (rh - icon) / 2;
        if (!e.stack.isEmpty()) {
            g.pose().pushPose();
            g.pose().translate(ix, iy, 0f);
            float s = icon / 16f;
            g.pose().scale(s, s, 1f);
            g.renderItem(e.stack, 0, 0);
            g.pose().popPose();
        }
        int tx = ix + icon + 6;
        int ty = ry + (rh - font.lineHeight) / 2;
        g.drawString(font, e.name, tx, ty, sel ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.TEXT_SOFT, false);
    }

    private void drawButton(GuiGraphics g, String id, String label, int mouseX, int mouseY) {
        float[] r = TargetMetrics.rect(id, width, height);
        ScreenChromeRenderer.BtnStyle style = "btn_confirm".equals(id)
                ? ScreenChromeRenderer.BtnStyle.PINK
                : ScreenChromeRenderer.BtnStyle.BLUE;
        double mx = mouseX;
        double my = mouseY;
        ScreenChromeRenderer.drawButton(g, font, label,
                (int) r[0], (int) r[1], (int) r[2], (int) r[3],
                mx, my, true, style);
    }

    private void centered(GuiGraphics g, String text, float[] r, int color) {
        g.drawString(font, text, (int) (r[0] + (r[2] - font.width(text)) / 2f),
                (int) (r[1] + (r[3] - font.lineHeight) / 2f), color, false);
    }

    private static boolean in(float x, float y, float w, float h, double mx, double my) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    // ------------------------------------------------------------------ 输入

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 1) {
            return true;
        }
        if (button != 0) {
            return super.mouseClicked(mx, my, button);
        }
        if (buttonIn("btn_confirm", mx, my)) {
            confirm();
            return true;
        }
        if (buttonIn("btn_cancel", mx, my)) {
            cancel();
            return true;
        }
        int idx = rowAt(mx, my);
        if (idx >= 0) {
            pressInRows = true;
            list.begin(my);
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (pressInRows) {
            float[] rr = effectiveRowsRect();
            list.dragTo(my, entries.size() * (double) ROW_H, rr[3]);
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (pressInRows) {
            boolean wasDrag = list.end();
            int idx = rowAt(mx, my);
            pressInRows = false;
            if (!wasDrag && button == 0 && idx >= 0) {
                if (idx == selected) {
                    confirm();
                } else {
                    selected = idx;
                    UiSound.click();
                }
            }
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        float[] rr = effectiveRowsRect();
        if (in(rr[0], rr[1], rr[2], rr[3], mx, my)) {
            list.wheel(dy, ROW_H * 0.6, entries.size() * (double) ROW_H, rr[3]);
            return true;
        }
        return super.mouseScrolled(mx, my, dx, dy);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            cancel();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_UP || keyCode == GLFW.GLFW_KEY_DOWN) {
            int step = keyCode == GLFW.GLFW_KEY_UP ? -1 : 1;
            selected = Math.max(0, Math.min(entries.size() - 1, selected + step));
            float[] rr = effectiveRowsRect();
            list.reveal(Math.max(0, selected), ROW_H, entries.size() * (double) ROW_H, rr[3]);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            confirm();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    // ------------------------------------------------------------------ 收尾

    private void confirm() {
        if (done || entries.isEmpty()) {
            return;
        }
        if (selected < 0) {
            UiSound.cancel();
            return;
        }
        done = true;
        UiSound.confirm();
        // 只发回编号；持有校验 / 消耗 / 发放全部在服务端
        ClientNet.send(new RoleSelectChoosePayload(entries.get(selected).index()));
        onClose();
    }

    private void cancel() {
        if (done) {
            return;
        }
        done = true;
        UiSound.cancel();
        onClose();
    }

    @Override
    public void onClose() {
        done = true;
        super.onClose();
    }

    /** 计算有效列表矩形：确保始终位于顶栏粉红标题牌下方，不与标题框重叠。 */
    private float[] effectiveRowsRect() {
        float[] panel = TargetMetrics.rect("panel", width, height);
        float[] raw = TargetMetrics.rect("rows", width, height);
        float minTop = panel[1] + 27f;
        if (raw[1] >= minTop) {
            return raw;
        }
        float bottom = raw[1] + raw[3];
        return new float[]{raw[0], minTop, raw[2], Math.max(24f, bottom - minTop)};
    }

    private int rowAt(double mx, double my) {
        float[] rr = effectiveRowsRect();
        if (!in(rr[0], rr[1], rr[2], rr[3], mx, my)) {
            return -1;
        }
        int idx = (int) ((my - rr[1] + list.scroll()) / ROW_H);
        return idx >= 0 && idx < entries.size() ? idx : -1;
    }

    private boolean buttonIn(String id, double mx, double my) {
        float[] r = TargetMetrics.rect(id, width, height);
        return in(r[0], r[1], r[2], r[3], mx, my);
    }
}
