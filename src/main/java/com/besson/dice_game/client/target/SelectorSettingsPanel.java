package com.besson.dice_game.client.target;

import java.util.ArrayList;
import java.util.List;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.EffectCards;
import com.besson.dice_game.client.UiSound;
import com.besson.dice_game.client.render.ScreenChromeRenderer;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.item.ItemStack;

/**
 * 「选择器」设置面板。
 *
 * <p>原独立界面 {@code TargetSettingsScreen}（小键盘 6）已经并入「能力配置」界面，
 * 成为其中一栏「选择器」；这里只负责画与点，几何由宿主界面每帧传进来。</p>
 *
 * <p>结构是两层：两个父级「效果牌」「角色技能」，父级下每张会弹选择器的效果牌、
 * 每个角色各有一份独立配置。每个子项右侧两个方格分别是<b>视线 / 平面</b>，点一下切换；
 * 父级行右侧两个按钮是「默认视线」「默认平面」的批量操作。</p>
 *
 * <p>分类只有两种：视线（{@link TargetConfig#VIEW_GAZE}）与平面
 * （{@link TargetConfig#VIEW_COMBINED}：平面图 + 列表同屏）。旧配置文件里的
 * {@code list} / {@code map} 会被 {@link TargetConfig} 平滑映射到平面。</p>
 *
 * <p>配置存 {@link TargetConfig}（{@code config/dice_game/target_views.txt}），
 * 服务端在 {@code TargetPromptPayload.source} 里告诉客户端这次是「哪张牌 / 哪个角色」，
 * 客户端据此挑该用哪一份配置。</p>
 */
public final class SelectorSettingsPanel {

    /** 一行一个可见条目 */
    private sealed interface Row permits ParentRow, ChildRow {
    }

    private record ParentRow(String title, String key, boolean cards, boolean open) implements Row {
    }

    private record ChildRow(String label, String key) implements Row {
    }

    private static final int ROW_H = 16;
    private static final int CELL_W = 34;
    private static final int BATCH_W = 56;
    /** 顶部说明行高度 */
    private static final int HEAD_H = 13;

    private final ScrollList list = new ScrollList();
    private final List<Row> rows = new ArrayList<>();

    private boolean cardsOpen = true;
    private boolean rolesOpen = false;

    /** 本帧面板矩形（{@link #render} 里更新，点击 / 滚轮命中按它算） */
    private int x0;
    private int panelW;
    private int viewTop;
    private int viewBottom;

    // ------------------------------------------------------------------ 布局

    private int viewH() {
        return Math.max(ROW_H, viewBottom - viewTop);
    }

    private double contentH() {
        return rows.size() * (double) ROW_H;
    }

    private void rebuild() {
        rows.clear();
        // 父级一：效果牌
        rows.add(new ParentRow("效果牌", TargetConfig.DEFAULT_KEY, true, cardsOpen));
        if (cardsOpen) {
            for (String id : EffectCards.SELECTOR_CARDS) {
                rows.add(new ChildRow(cardName(id), TargetConfig.cardKey(id)));
            }
        }
        // 父级二：角色技能
        rows.add(new ParentRow("角色技能", TargetConfig.DEFAULT_KEY, false, rolesOpen));
        if (rolesOpen) {
            for (int id : selectorRoles()) {
                rows.add(new ChildRow("角色 " + id + " · " + roleName(id), TargetConfig.roleKey(id)));
            }
        }
    }

    private static String cardName(String id) {
        try {
            net.minecraft.world.item.Item item = DiceGameMod.cardItem(id).get();
            return new ItemStack(item).getHoverName().getString();
        } catch (Exception e) {
            return id;
        }
    }

    private static String roleName(int charId) {
        return com.besson.dice_game.data.RoleCards.name(charId - 1);
    }

    private static int roleCount() {
        return com.besson.dice_game.data.RoleCards.count();
    }

    /**
     * 真正会弹选择器的角色（服务端 {@code TargetSessions} 请求里带 {@code role:<charId>} 来源的）。
     *
     * <p>2026-12-05 精简：其余角色的技能要么不需要选目标、要么走默认来源
     * （{@link TargetConfig#DEFAULT_KEY}），给它们单独列一行配置永远不会被读到，
     * 所以这里只列这几张：5 仓鼠 / 7 垃圾桶 / 9 暗影猎手 / 10 史莱姆 / 12 占卜少女 /
     * 18 网络骇客 / 21 风水师 / 22 小狐狸 / 23 枪匠 / 25 匿行侦探。</p>
     */
    private static final int[] SELECTOR_ROLES = { 5, 7, 9, 10, 12, 18, 21, 22, 23, 25 };

    /** 当前版本里仍然存在的可选角色（越界的忽略）。 */
    private static int[] selectorRoles() {
        int n = roleCount();
        int[] out = new int[SELECTOR_ROLES.length];
        int k = 0;
        for (int id : SELECTOR_ROLES) {
            if (id >= 1 && id <= n) {
                out[k++] = id;
            }
        }
        return java.util.Arrays.copyOf(out, k);
    }

    private int rowY(int index) {
        return viewTop + index * ROW_H - (int) list.scroll();
    }

    private int rowAt(double my) {
        if (my < viewTop || my >= viewBottom) {
            return -1;
        }
        int idx = (int) ((my - viewTop + list.scroll()) / ROW_H);
        return idx >= 0 && idx < rows.size() ? idx : -1;
    }

    /** 批量按钮数量 = 视图数量（视线 / 平面） */
    private static int viewCount() {
        return TargetConfig.views().length;
    }

    private int batchX(int k) {
        return x0 + panelW - 8 - (viewCount() - k) * (BATCH_W + 2);
    }

    private static String batchLabel(int k) {
        int[] views = TargetConfig.views();
        int v = views[Math.max(0, Math.min(views.length - 1, k))];
        return v == TargetConfig.VIEW_GAZE ? "默认视线" : "默认平面";
    }

    private int cellX(int k) {
        return x0 + panelW - 8 - (viewCount() - k) * (CELL_W + 4);
    }

    private static boolean in(int x, int y, int w, int h, double mx, double my) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private boolean inside(double mx, double my) {
        return in(x0, viewTop, panelW, viewH(), mx, my);
    }

    // ------------------------------------------------------------------ 绘制

    /**
     * 画整个面板。
     *
     * @param x,y,w,h 宿主给的内容矩形（不含标题，标题是宿主界面的页签）
     */
    public void render(GuiGraphics g, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
        rebuild();
        this.x0 = x;
        this.panelW = w;
        this.viewTop = y + HEAD_H;
        this.viewBottom = Math.max(viewTop + ROW_H, y + h);

        g.drawString(font, com.besson.dice_game.data.Lang.t("text.dice_game.targetsettingsscreen.3"),
                x + 2, y + 1, ScreenChromeRenderer.TEXT_MUTED, false);

        ScreenChromeRenderer.drawBox(g, x0, viewTop - 4, panelW, viewBottom - viewTop + 8,
                ScreenChromeRenderer.LOBBY_BOX, ScreenChromeRenderer.INK, 2);
        ScreenChromeRenderer.drawBorder(g, x0 + 2, viewTop - 2, panelW - 4, viewBottom - viewTop + 4,
                ScreenChromeRenderer.LOBBY_LINE, 1);

        double contentH = contentH();
        g.enableScissor(x0 + 1, viewTop, x0 + panelW - 1, viewBottom);
        for (int i = 0; i < rows.size(); i++) {
            int ry = rowY(i);
            if (ry + ROW_H < viewTop || ry > viewBottom) {
                continue;
            }
            Row r = rows.get(i);
            boolean hover = in(x0, ry, panelW, ROW_H, mouseX, mouseY) && !list.isDragging();
            if (r instanceof ParentRow p) {
                int keyMask = p.cards() ? allCardsMask() : allRolesMask();
                String state = describeMask(keyMask);
                g.fill(x0, ry, x0 + panelW, ry + ROW_H, hover ? ScreenChromeRenderer.SLOT_HOVER : 0xCC181C26);
                g.fill(x0, ry + ROW_H - 1, x0 + panelW, ry + ROW_H, ScreenChromeRenderer.INK);
                g.drawString(font, (p.open() ? "▼ " : "▶ ") + p.title(), x0 + 8, ry + 4,
                        ScreenChromeRenderer.TEXT_GOLD, false);
                g.drawString(font, state, x0 + 96, ry + 4, ScreenChromeRenderer.TEXT_MUTED, false);
                for (int k = 0; k < viewCount(); k++) {
                    int bx = batchX(k);
                    drawBatch(g, font, bx, ry, batchLabel(k),
                            hover && in(bx, ry + 2, BATCH_W, ROW_H - 4, mouseX, mouseY));
                }
            } else if (r instanceof ChildRow c) {
                int mask = TargetConfig.mask(c.key());
                boolean on = (mask & 0x3) != 0;
                g.fill(x0, ry, x0 + panelW, ry + ROW_H,
                        hover ? ScreenChromeRenderer.SLOT_HOVER : (on ? 0x6616261E : 0x440D0F16));
                g.drawString(font, c.label(), x0 + 18, ry + 4, ScreenChromeRenderer.TEXT_SOFT, false);
                int[] views = TargetConfig.views();
                for (int k = 0; k < views.length; k++) {
                    int cx = cellX(k);
                    boolean allowed = (mask & TargetConfig.bit(views[k])) != 0;
                    boolean ch = in(cx, ry + 2, CELL_W, ROW_H - 4, mouseX, mouseY);
                    int cellBg = allowed
                            ? (ch ? ScreenChromeRenderer.YELLOW_HI : ScreenChromeRenderer.LIME)
                            : (ch ? 0xFF3A4254 : 0xFF222634);
                    ScreenChromeRenderer.drawBox(g, cx, ry + 2, CELL_W, ROW_H - 4, cellBg, ScreenChromeRenderer.INK, 1);
                    String label = views[k] == TargetConfig.VIEW_GAZE ? "视线" : "平面";
                    int tx = cx + (CELL_W - font.width(label)) / 2;
                    int fg = allowed ? ScreenChromeRenderer.LIME_TEXT : ScreenChromeRenderer.TEXT_MUTED;
                    g.drawString(font, label, tx, ry + 4, fg, false);
                }
            }
        }
        g.disableScissor();

        // 细玫红像素滚动条
        if (contentH > viewH()) {
            ScreenChromeRenderer.drawScrollbarV(g, x0 + panelW - 4, viewTop, 3, viewH(),
                    (float) list.scroll(), (float) Math.max(1.0, contentH - viewH()),
                    (float) (viewH() / contentH));
        }

    }

    private void drawBatch(GuiGraphics g, Font font, int x, int y, String label, boolean hover) {
        int bg = hover ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.BLUE;
        int fg = hover ? ScreenChromeRenderer.LIME_TEXT : ScreenChromeRenderer.TEXT_WHITE;
        ScreenChromeRenderer.drawBox(g, x, y + 2, BATCH_W, ROW_H - 4, bg, ScreenChromeRenderer.INK, 1);
        g.drawString(font, label, x + (BATCH_W - font.width(label)) / 2, y + 4, fg, false);
    }

    private static String describeMask(int m) {
        StringBuilder sb = new StringBuilder();
        if ((m & TargetConfig.bit(TargetConfig.VIEW_GAZE)) != 0) {
            sb.append("视线");
        }
        if ((m & TargetConfig.bit(TargetConfig.VIEW_COMBINED)) != 0) {
            if (sb.length() > 0) {
                sb.append('+');
            }
            sb.append("平面");
        }
        return sb.length() == 0 ? "平面" : sb.toString();
    }

    private static int allCardsMask() {
        int m = 0;
        for (String id : EffectCards.SELECTOR_CARDS) {
            m |= TargetConfig.mask(TargetConfig.cardKey(id));
        }
        return m == 0 ? TargetConfig.bit(TargetConfig.VIEW_COMBINED) : m;
    }

    private static int allRolesMask() {
        int m = 0;
        for (int id : selectorRoles()) {
            m |= TargetConfig.mask(TargetConfig.roleKey(id));
        }
        return m == 0 ? TargetConfig.bit(TargetConfig.VIEW_COMBINED) : m;
    }

    // ------------------------------------------------------------------ 输入

    /** @return true = 这次点击被面板吃掉了 */
    public boolean mouseClicked(double mx, double my, int button) {
        if (button != 0 || !inside(mx, my)) {
            return false;
        }
        int idx = rowAt(my);
        if (idx >= 0 && idx < rows.size()) {
            Row r = rows.get(idx);
            int y = rowY(idx);
            if (r instanceof ParentRow p) {
                // 批量按钮先判，再判展开
                boolean isCards = p.cards();
                for (int k = 0; k < viewCount(); k++) {
                    int bx = batchX(k);
                    if (in(bx, y + 2, BATCH_W, ROW_H - 4, mx, my)) {
                        applyBatch(isCards, TargetConfig.views()[k]);
                        return true;
                    }
                }
                if (isCards) {
                    cardsOpen = !cardsOpen;
                } else {
                    rolesOpen = !rolesOpen;
                }
                list.reset();
                UiSound.click();
                return true;
            }
            if (r instanceof ChildRow c) {
                int[] views = TargetConfig.views();
                for (int k = 0; k < views.length; k++) {
                    int cx = cellX(k);
                    if (in(cx, y + 2, CELL_W, ROW_H - 4, mx, my)) {
                        TargetConfig.select(c.key(), views[k]);
                        UiSound.click();
                        return true;
                    }
                }
                return true;
            }
        }
        // 列表拖动 / 滚轮
        list.begin(my);
        return true;
    }

    private void applyBatch(boolean cards, int view) {
        if (cards) {
            for (String id : EffectCards.SELECTOR_CARDS) {
                TargetConfig.select(TargetConfig.cardKey(id), view);
            }
        } else {
            for (int id : selectorRoles()) {
                TargetConfig.select(TargetConfig.roleKey(id), view);
            }
        }
        UiSound.click();
    }

    /** @return true = 正在拖动列表（宿主不要再处理） */
    public boolean mouseDragged(double mx, double my) {
        rebuild();
        return list.dragTo(my, contentH(), viewH());
    }

    public void mouseReleased() {
        list.end();
    }

    /** @return true = 这次滚轮被面板吃掉了 */
    public boolean mouseScrolled(double mx, double my, double scrollY) {
        rebuild();
        if (inside(mx, my)) {
            list.wheel(scrollY, ROW_H, contentH(), viewH());
            return true;
        }
        return false;
    }
}
