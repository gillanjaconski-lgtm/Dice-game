package com.besson.dice_game.client.affix;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import org.lwjgl.glfw.GLFW;

import com.besson.dice_game.affix.AffixComponent;
import com.besson.dice_game.affix.AffixDef;
import com.besson.dice_game.affix.AffixEntry;
import com.besson.dice_game.affix.AffixMaterial;
import com.besson.dice_game.affix.AffixRegistry;
import com.besson.dice_game.affix.AffixRoller;
import com.besson.dice_game.affix.AffixTier;
import com.besson.dice_game.affix.ChipRefineService;
import com.besson.dice_game.affix.InherentAffixes;
import com.besson.dice_game.card.CardItem;
import com.besson.dice_game.chip.ChipDef;
import com.besson.dice_game.chip.ChipItem;
import com.besson.dice_game.chip.ChipSystem;
import com.besson.dice_game.client.UiSound;
import com.besson.dice_game.client.UiTakeover;
import com.besson.dice_game.client.chip.ChipClientState;
import com.besson.dice_game.client.render.CoinAmountRenderer;
import com.besson.dice_game.client.render.ScreenChromeRenderer;
import com.besson.dice_game.client.shop.ShopIntro;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.net.AffixWorkshopActionPayload;
import com.besson.dice_game.net.AffixWorkshopOpenPayload;
import com.besson.dice_game.net.AffixWorkshopResultPayload;
import com.besson.dice_game.net.ClientNet;
import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * 词条工坊三胶囊像素风界面（协议 v53）。
 *
 * <p>视觉布局严格对齐「⑦ 方块商店」三栏像素规范：</p>
 * <ul>
 *   <li>紫→玫红渐变星光主底板 + 左上贴顶粉红标题牌「词条工坊」 + 右上角无黑底放大金币；</li>
 *   <li>左栏：贴左 80% 宽通底白轨（{@code #F2F3F7}）+ 贯通无黑边加宽玫红条带（{@code #FF2676}）
 *       + 3 个左对齐像素阶梯胶囊页签（词条锻造 / 词条精炼 / 筹码精炼）；</li>
 *   <li>中栏：核心交互工作台（胶囊①锻造与开槽、胶囊②纯材料精炼对比、胶囊③美食大战老鼠强化屋 1+3 槽位布局）；</li>
 *   <li>右栏：收窄右对齐的深灰粗框浅白背包物品展板，支持滚轮与拖拽滚动、原版 Tooltip 与选中亮框。</li>
 * </ul>
 */
public final class AffixWorkshopScreen extends Screen {

    public static final int TAB_FORGE = AffixWorkshopOpenPayload.TAB_FORGE;
    public static final int TAB_REFINE_AFFIX = AffixWorkshopOpenPayload.TAB_REFINE_AFFIX;
    public static final int TAB_REFINE_CHIP = AffixWorkshopOpenPayload.TAB_REFINE_CHIP;

    private static final Component[] TAB_LABELS = {
            message("tab.forge"), message("tab.refine_affix"), message("tab.refine_chip")};
    private static final Component[] FILTER_LABELS = {
            message("filter.all"), message("filter.chips"), message("filter.cards")};

    private static final int FILTER_ALL = 0;
    private static final int FILTER_CHIP = 1;
    private static final int FILTER_CARD = 2;

    /** 玩家主背包 + 快捷栏槽位总数（0..35） */
    private static final int INV_MAIN_SLOTS = 36;
    private static final double DRAG_THRESHOLD = 4.0;

    /** 「⑦ 方块商店」主题色板 */
    private static final int STAGE_TOP = 0xFA7434DF;
    private static final int STAGE_MID = 0xFAA53AE0;
    private static final int STAGE_BOT = 0xFAE83BC8;
    private static final int STAGE_STAR = 0x38FFFFFF;
    private static final int RAIL_BG = 0xFFF2F3F7;
    private static final int RAIL_SPINE = 0xFFFF2676;
    private static final int TAB_IDLE_BG = 0xFFB6BCC8;
    private static final int TAB_HOVER_BG = 0xFFCDD3DF;
    private static final int TAB_ACTIVE_BG = 0xFFFFE033;
    private static final int TAB_ACTIVE_FG = 0xFF191A22;
    private static final int BOARD_OUTER = 0xFF3A3B42;
    private static final int BOARD_INNER = 0xFFE9ECF1;
    private static final int BOARD_LINE = 0xFF181A22;
    private static final int CARD_BG = 0xFFFFFFFF;
    private static final int CARD_BORDER = 0xFFB8BECB;
    private static final int CARD_NAME_FG = 0xFF181B24;
    private static final int PANEL_SHADOW = 0x7A000000;
    private static final int SUB_CARD_BG = 0xF0151824;

    private static final long BANNER_DURATION_NS = 3_500_000_000L;
    private static final long FLASH_DURATION_NS = 700_000_000L;
    private static final long RATE_PULSE_NS = 280_000_000L;
    private static final long ACTION_LOCK_TIMEOUT_NS = 250_000_000L;

    /** 界面模式（0=全功能工坊，1=书店仅附加，2=重铸台仅刷新）、当前页签与权威金币余额 */
    private final int mode;
    private int activeTab;
    private int coins;

    /** 胶囊①：词条锻造状态 */
    private int forgeFilter = FILTER_ALL;
    private int forgeTargetSlot = -1;
    private String selectedMaterialId = "";
    private boolean materialPopupOpen;
    private double materialPopupScroll;
    private double forgeListScrollY;
    private double forgeListMaxScrollY;

    /** 胶囊②：词条精炼状态 */
    private int refineAffixSlot = -1;
    private int refineEntryIndex = -1;
    private double refineListScrollY;
    private double refineListMaxScrollY;

    /** 胶囊③：筹码精炼（美食大战老鼠强化屋）状态 */
    private int chipCoreSlot = -1;
    private final int[] chipFeederSlots = {-1, -1, -1};
    private boolean chipInsured;
    private int lastTotalSuccessPct = -1;
    private long ratePulseStartNs;

    /** 右栏滚动与拖拽状态 */
    private double bagScrollY;
    private double bagMaxScrollY;
    private boolean draggingBag;
    private boolean movedBagDrag;
    private double bagDragStartY;
    private double bagDragStartScroll;

    /** 顶部提示横幅与中栏成败闪光动画 */
    private String bannerMessage = "";
    private boolean bannerSuccess;
    private boolean bannerOk;
    private long bannerStartNs;
    private long flashStartNs;
    private boolean flashSuccess;

    /** 防连点锁与最近一次操作类型（用于回包音效区分） */
    private long pendingActionNs;
    private int lastSentOp = -1;

    /** 延迟到顶层渲染的悬停提示 */
    @Nullable
    private ItemStack hoveredTooltipStack;
    @Nullable
    private List<Component> hoveredCustomTooltip;

    private AffixWorkshopScreen(int coins, int defaultTab, int mode) {
        super(modeTitleFor(mode));
        this.mode = mode;
        this.coins = coins;
        this.activeTab = isSingleMode(mode)
                ? TAB_FORGE
                : Mth.clamp(defaultTab, TAB_FORGE, TAB_REFINE_CHIP);
    }

    private static boolean isSingleMode(int mode) {
        return mode == AffixWorkshopOpenPayload.MODE_BOOKSTORE
                || mode == AffixWorkshopOpenPayload.MODE_REFORGE;
    }

    private static Component message(String key, Object... args) {
        return Component.translatable("gui.dice_game.workshop." + key, args);
    }

    private static String tr(String key, Object... args) {
        return message(key, args).getString();
    }

    private static String tierLabel(AffixTier tier) {
        return switch (tier) {
            case BLUE -> tr("tier.blue");
            case PURPLE -> tr("tier.purple");
            case GOLD -> tr("tier.gold");
        };
    }

    private static Component modeTitleFor(int mode) {
        if (mode == AffixWorkshopOpenPayload.MODE_BOOKSTORE) {
            return Component.translatable("gui.dice_game.bookstore");
        }
        if (mode == AffixWorkshopOpenPayload.MODE_REFORGE) {
            return Component.translatable("gui.dice_game.reforge_table");
        }
        return message("title");
    }

    private boolean isSingleMode() {
        return isSingleMode(mode);
    }

    private boolean isBookstore() {
        return mode == AffixWorkshopOpenPayload.MODE_BOOKSTORE;
    }

    private boolean isReforge() {
        return mode == AffixWorkshopOpenPayload.MODE_REFORGE;
    }

    private String modeTitle() {
        return getTitle().getString();
    }

    private static boolean isWuxingEntry(@Nullable AffixEntry entry) {
        return entry != null && AffixRegistry.wuxingElementKey(entry.affixId()) != null;
    }

    // ==================================================================
    // 服务端回调入口
    // ==================================================================

    public static void openFromServer(AffixWorkshopOpenPayload payload) {
        if (payload == null) {
            return;
        }
        int nextMode = payload.mode();
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof AffixWorkshopScreen screen && screen.mode == nextMode) {
            screen.coins = payload.coins();
            if (!screen.isSingleMode()) {
                int nextTab = Mth.clamp(payload.defaultTab(), TAB_FORGE, TAB_REFINE_CHIP);
                if (nextTab != screen.activeTab) {
                    screen.switchTab(nextTab, false);
                }
            } else {
                screen.activeTab = TAB_FORGE;
            }
            screen.validateSelections();
            return;
        }
        UiTakeover.open(new AffixWorkshopScreen(payload.coins(), payload.defaultTab(), nextMode));
    }

    public static void onServerResult(AffixWorkshopResultPayload payload) {
        if (payload == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof AffixWorkshopScreen screen) {
            screen.applyResult(payload);
        }
    }

    private void applyResult(AffixWorkshopResultPayload payload) {
        this.coins = payload.newCoins();
        this.pendingActionNs = 0L;

        long now = System.nanoTime();
        String text = payload.message().getString();
        if (!text.isEmpty()) {
            this.bannerMessage = text;
            this.bannerOk = payload.ok();
            this.bannerSuccess = payload.highlightSuccess();
            this.bannerStartNs = now;
        }

        if (payload.highlightSuccess()) {
            this.flashStartNs = now;
            this.flashSuccess = true;
            if (!isSingleMode()) {
                UiSound.play(Holder.direct(SoundEvents.PLAYER_LEVELUP), 1.25f);
            }
        } else if (!payload.ok()) {
            this.flashStartNs = now;
            this.flashSuccess = false;
            UiSound.cancel();
        } else if (lastSentOp == AffixWorkshopActionPayload.OP_REFINE_CHIP) {
            // 筹码精炼已受理但未升星：失败提示音与红色闪光
            this.flashStartNs = now;
            this.flashSuccess = false;
            UiSound.play(Holder.direct(SoundEvents.ANVIL_LAND), 0.78f);
        } else if (!isSingleMode()) {
            UiSound.confirm();
        }

        // 若是筹码精炼结果，副筹已被消耗，先清空副筹槽并重新校验核心槽
        if (lastSentOp == AffixWorkshopActionPayload.OP_REFINE_CHIP && payload.ok()) {
            chipFeederSlots[0] = -1;
            chipFeederSlots[1] = -1;
            chipFeederSlots[2] = -1;
        }
        validateSelections();
    }

    // ==================================================================
    // 生命周期
    // ==================================================================

    @Override
    protected void init() {
        ShopIntro.begin(this);
        validateSelections();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void renderBlurredBackground(float partialTick) {
        // 保持像素锐利，不模糊底层世界
    }

    @Override
    public void onClose() {
        ShopIntro.reset();
        super.onClose();
    }

    private void switchTab(int tab, boolean playSound) {
        if (isSingleMode()) {
            activeTab = TAB_FORGE;
            return;
        }
        int clamped = Mth.clamp(tab, TAB_FORGE, TAB_REFINE_CHIP);
        if (clamped == activeTab) {
            return;
        }
        activeTab = clamped;
        bagScrollY = 0.0;
        forgeListScrollY = 0.0;
        refineListScrollY = 0.0;
        draggingBag = false;
        materialPopupOpen = false;
        lastTotalSuccessPct = -1;
        if (playSound) {
            UiSound.click();
        }
        validateSelections();
    }

    // ==================================================================
    // 背包扫描与槽位自检（严格防 NPE / 空槽保护）
    // ==================================================================

    @Nullable
    private Player player() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player;
    }

    private ItemStack stackAt(int slot) {
        Player p = player();
        if (p == null || slot < 0 || slot >= INV_MAIN_SLOTS) {
            return ItemStack.EMPTY;
        }
        Inventory inv = p.getInventory();
        if (slot >= inv.items.size()) {
            return ItemStack.EMPTY;
        }
        ItemStack st = inv.items.get(slot);
        return st == null ? ItemStack.EMPTY : st;
    }

    private List<Integer> scanBagSlotsForCurrentTab() {
        List<Integer> out = new ArrayList<>();
        Player p = player();
        if (p == null) {
            return out;
        }
        Inventory inv = p.getInventory();
        int limit = Math.min(INV_MAIN_SLOTS, inv.items.size());
        for (int i = 0; i < limit; i++) {
            ItemStack st = inv.items.get(i);
            if (st == null || st.isEmpty()) {
                continue;
            }
            if (activeTab == TAB_FORGE) {
                if (!InherentAffixes.isEligibleForAffix(st)) {
                    continue;
                }
                if (forgeFilter == FILTER_CHIP && !(st.getItem() instanceof ChipItem)) {
                    continue;
                }
                if (forgeFilter == FILTER_CARD && !(st.getItem() instanceof CardItem)) {
                    continue;
                }
                out.add(i);
            } else if (activeTab == TAB_REFINE_AFFIX) {
                if (hasRefinableAffix(st)) {
                    out.add(i);
                }
            } else {
                if (st.getItem() instanceof ChipItem) {
                    out.add(i);
                }
            }
        }
        return out;
    }

    private static boolean hasRefinableAffix(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !InherentAffixes.isEligibleForAffix(stack)) {
            return false;
        }
        AffixComponent comp = AffixComponent.of(stack);
        if (comp == null || comp.entries() == null) {
            return false;
        }
        for (AffixEntry e : comp.entries()) {
            if (e != null && e.tier() != null && e.tier().next() != null) {
                return true;
            }
        }
        return false;
    }

    private int countMaterial(@Nullable AffixMaterial mat) {
        if (mat == null) {
            return 0;
        }
        Item item = mat.item();
        Player p = player();
        if (item == null || p == null) {
            return 0;
        }
        int total = 0;
        Inventory inv = p.getInventory();
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack st = inv.items.get(i);
            if (st != null && !st.isEmpty() && st.is(item)) {
                total += st.getCount();
            }
        }
        return total;
    }

    private void validateSelections() {
        // 1) 词条锻造目标校验
        ItemStack forgeSt = stackAt(forgeTargetSlot);
        if (forgeSt.isEmpty() || !InherentAffixes.isEligibleForAffix(forgeSt)) {
            forgeTargetSlot = -1;
        }
        // 已选倾向材料若背包耗尽（或单模式下不启用倾向材料），自动回落为「无材料」
        if (isSingleMode()) {
            selectedMaterialId = "";
            materialPopupOpen = false;
        } else if (selectedMaterialId != null && !selectedMaterialId.isEmpty()) {
            AffixMaterial mat = AffixMaterial.byId(selectedMaterialId);
            if (mat == null || countMaterial(mat) <= 0) {
                selectedMaterialId = "";
            }
        }

        // 2) 词条精炼目标校验
        ItemStack refSt = stackAt(refineAffixSlot);
        if (!hasRefinableAffix(refSt)) {
            refineAffixSlot = -1;
            refineEntryIndex = -1;
        } else {
            AffixComponent comp = AffixComponent.of(refSt);
            List<AffixEntry> entries = comp == null || comp.entries() == null ? List.of() : comp.entries();
            if (refineEntryIndex < 0 || refineEntryIndex >= entries.size()
                    || entries.get(refineEntryIndex) == null
                    || entries.get(refineEntryIndex).tier() == null
                    || entries.get(refineEntryIndex).tier().next() == null) {
                refineEntryIndex = firstRefinableIndex(entries);
            }
        }

        // 3) 筹码精炼 1+3 槽位校验（主槽消失或不再是筹码则清空，副槽去重且防与主槽冲突）
        ItemStack coreSt = stackAt(chipCoreSlot);
        if (!(coreSt.getItem() instanceof ChipItem)) {
            chipCoreSlot = -1;
        }
        for (int i = 0; i < 3; i++) {
            int s = chipFeederSlots[i];
            if (s < 0) {
                continue;
            }
            ItemStack fst = stackAt(s);
            boolean duplicate = (s == chipCoreSlot);
            for (int j = 0; j < i; j++) {
                if (chipFeederSlots[j] == s) {
                    duplicate = true;
                    break;
                }
            }
            if (duplicate || !(fst.getItem() instanceof ChipItem)) {
                chipFeederSlots[i] = -1;
            }
        }
    }

    private static int firstRefinableIndex(List<AffixEntry> entries) {
        for (int i = 0; i < entries.size(); i++) {
            AffixEntry e = entries.get(i);
            if (e != null && e.tier() != null && e.tier().next() != null) {
                return i;
            }
        }
        return -1;
    }

    @Nullable
    private ChipDef chipDefAt(int slot) {
        ItemStack st = stackAt(slot);
        if (st.getItem() instanceof ChipItem ci) {
            return ci.def();
        }
        return null;
    }

    private List<Integer> activeFeederSlotList() {
        List<Integer> list = new ArrayList<>(3);
        for (int s : chipFeederSlots) {
            if (s >= 0 && chipDefAt(s) != null) {
                list.add(s);
            }
        }
        return list;
    }

    private List<ChipDef> activeFeederDefs() {
        List<ChipDef> list = new ArrayList<>(3);
        for (int s : chipFeederSlots) {
            ChipDef def = chipDefAt(s);
            if (def != null) {
                list.add(def);
            }
        }
        return list;
    }

    @Nullable
    private ChipRefineService.Preview currentChipPreview() {
        ChipDef core = chipDefAt(chipCoreSlot);
        if (core == null) {
            return null;
        }
        return ChipRefineService.preview(core, activeFeederDefs(), chipInsured);
    }

    private boolean isActionLocked() {
        return pendingActionNs != 0L && (System.nanoTime() - pendingActionNs) < ACTION_LOCK_TIMEOUT_NS;
    }

    private void sendAction(AffixWorkshopActionPayload payload) {
        if (isActionLocked()) {
            return;
        }
        pendingActionNs = System.nanoTime();
        lastSentOp = payload.op();
        ClientNet.sendAffixAction(payload);
    }

    // ==================================================================
    // 响应式三栏像素布局（1280×720 ~ 1920×1080 全缩放自适应零重叠）
    // ==================================================================

    private record Layout(
            int px, int py, int pw, int ph,
            int ix, int iy, int iw, int ih,
            int hdrH, int titleW, int titleH,
            int railTop, int railW, int spineX, int spineW,
            int tabX, int tabY0, int tabW, int tabH, int tabGap, int tabActiveShift,
            int midX, int midY, int midW, int midCardH,
            int btnX, int btnY, int btnW, int btnH,
            int rightX, int rightY, int rightW, int rightH,
            int boardInnerX, int boardInnerY, int boardInnerW, int boardInnerH,
            int bagHdrH, int gridX, int gridY, int gridW, int gridH,
            int gridCols, int cellW, int cellH, int cellGap) {
    }

    private Layout computeLayout() {
        int maxW = Math.max(320, width - 10);
        int maxH = Math.max(200, height - 10);
        int pw = Mth.clamp((int) (width * 0.90f), Math.min(maxW, 356), Math.min(maxW, 576));
        int ph = Mth.clamp((int) (height * 0.88f), Math.min(maxH, 212), Math.min(maxH, 336));
        int px = (width - pw) / 2;
        int py = (height - ph) / 2;

        int ix = px + 3;
        int iy = py + 3;
        int iw = pw - 6;
        int ih = ph - 6;

        boolean compactH = ph <= 240;
        int hdrH = compactH ? 24 : 28;
        int titleH = compactH ? 19 : 22;
        int balanceW = CoinAmountRenderer.width(font, Integer.toString(coins));
        int titleW = Mth.clamp(Math.round(font.width(modeTitle()) * 1.15f) + 24,
                76, Math.max(76, iw - 2 * (balanceW + 12)));

        // 左栏：全功能模式下保留 3 胶囊页签；单模式（书店/重铸台）隐藏页签并拓宽工作台
        int tabW = Mth.clamp(iw / 6, 62, 86);
        int tabActiveShift = tabW >= 76 ? 10 : 6;
        int railW = Math.round(tabW * 0.80f);
        int railTop = iy + hdrH + 2;
        int spineX = ix + Math.round(railW * 0.56f);
        int spineW = Math.max(12, Math.round(railW * 0.24f));

        int tabX = ix + 3;
        int tabH = compactH ? 21 : 25;
        int tabGap = compactH ? 8 : 11;
        int tabY0 = railTop + (compactH ? 10 : 16);
        int leftColEnd = isSingleMode() ? (ix + 7) : (tabX + tabW + tabActiveShift + 5);

        int padR = 7;
        int padB = compactH ? 6 : 8;
        int colGap = iw >= 460 ? 10 : 6;

        // 右栏：收窄右对齐的背包物品展板
        int rightW = Mth.clamp((int) (iw * 0.33f), 110, 198);
        int rightX = ix + iw - padR - rightW;
        int rightY = railTop + 4;
        int rightH = (iy + ih - padB) - rightY;

        int boardPad = 5;
        int boardInnerX = rightX + boardPad;
        int boardInnerY = rightY + boardPad;
        int boardInnerW = rightW - boardPad * 2;
        int boardInnerH = rightH - boardPad * 2;

        int bagHdrH = compactH ? 18 : 20;
        int scrollW = 5;
        int gridPad = 4;
        int gridX = boardInnerX + gridPad;
        int gridY = boardInnerY + bagHdrH + 3;
        int gridW = Math.max(40, boardInnerW - gridPad * 2 - scrollW - 2);
        int gridH = Math.max(40, boardInnerH - bagHdrH - 7);

        int gridCols = 3;
        int cellGap = gridW >= 150 ? 5 : 3;
        int cellW = Math.max(26, (gridW - cellGap * (gridCols - 1)) / gridCols);
        int cellH = Mth.clamp(cellW + 8, 34, 56);

        // 中栏：工作台主卡片 + 底部右对齐主按钮
        int midX = leftColEnd;
        int midW = Math.max(132, rightX - colGap - midX);
        int midY = rightY;
        int btnH = compactH ? 20 : 24;
        int btnW = Mth.clamp(midW >= 220 ? 118 : 104, 92, Math.max(92, midW - 4));
        int btnY = iy + ih - padB - btnH;
        int btnX = midX + midW - btnW;
        int midCardH = Math.max(100, btnY - 6 - midY);

        return new Layout(
                px, py, pw, ph,
                ix, iy, iw, ih,
                hdrH, titleW, titleH,
                railTop, railW, spineX, spineW,
                tabX, tabY0, tabW, tabH, tabGap, tabActiveShift,
                midX, midY, midW, midCardH,
                btnX, btnY, btnW, btnH,
                rightX, rightY, rightW, rightH,
                boardInnerX, boardInnerY, boardInnerW, boardInnerH,
                bagHdrH, gridX, gridY, gridW, gridH,
                gridCols, cellW, cellH, cellGap);
    }

    // ==================================================================
    // 主渲染流程
    // ==================================================================

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);
        validateSelections();
        hoveredTooltipStack = null;
        hoveredCustomTooltip = null;

        Layout L = computeLayout();
        float[] introRect = new float[]{L.px, L.py, L.pw, L.ph};
        boolean pushed = ShopIntro.push(g, this, introRect);

        // 1) 主底板（紫→玫红渐变 + 像素十字星点 + 3px 黑框 + 硬投影）
        drawBlockShopStagePanel(g, L);

        // 2) 左栏通底 80% 白轨 + 贯通无黑边宽玫红条带（单模式隐藏）
        if (!isSingleMode()) {
            drawLeftRail(g, L);
        }

        // 3) 顶栏：左对齐粉红标题 + 右上角无黑底放大金币 + 成败提示横幅
        drawTopBar(g, L);

        // 4) 左侧 3 个左对齐像素阶梯胶囊页签（单模式隐藏）
        if (!isSingleMode()) {
            drawCapsuleTabs(g, L, mouseX, mouseY);
        }

        // 5) 右栏背包物品展板
        List<Integer> bagSlots = scanBagSlotsForCurrentTab();
        drawBagBoard(g, L, bagSlots, mouseX, mouseY);

        // 6) 中栏交互工作台
        drawMiddleWorkbench(g, L, mouseX, mouseY);

        // 7) 倾向材料浮层选择器（仅全功能模式胶囊①打开时显示在最上层）
        if (!isSingleMode() && activeTab == TAB_FORGE && materialPopupOpen) {
            drawMaterialPopup(g, L, mouseX, mouseY);
        }

        if (pushed) {
            ShopIntro.pop(g);
        }

        // 8) 原版 Tooltip / 完整词条提示（在动画结束且位于最顶层绘制）
        if (!ShopIntro.active(this)) {
            if (hoveredTooltipStack != null && !hoveredTooltipStack.isEmpty()) {
                g.renderTooltip(font, hoveredTooltipStack, mouseX, mouseY);
            } else if (hoveredCustomTooltip != null && !hoveredCustomTooltip.isEmpty()) {
                g.renderComponentTooltip(font, hoveredCustomTooltip, mouseX, mouseY);
            }
        }
    }

    private void drawBlockShopStagePanel(GuiGraphics g, Layout L) {
        // 像素硬投影 + 3px 附着纯黑框
        g.fill(L.px + 5, L.py + 5, L.px + L.pw + 5, L.py + L.ph + 5, PANEL_SHADOW);
        ScreenChromeRenderer.drawBox(g, L.px, L.py, L.pw, L.ph, STAGE_MID, ScreenChromeRenderer.INK, 3);

        int midY = L.iy + L.ih / 2;
        g.fillGradient(L.ix, L.iy, L.ix + L.iw, midY, STAGE_TOP, STAGE_MID);
        g.fillGradient(L.ix, midY, L.ix + L.iw, L.iy + L.ih, STAGE_MID, STAGE_BOT);

        // 像素十字星点平铺（复刻 preview_extra.css .bs-stage SVG 星点图案）
        int tileW = 128;
        int tileH = 112;
        int maxX = L.ix + L.iw;
        int maxY = L.iy + L.ih;
        for (int ty = 0; ty < L.ih; ty += tileH) {
            for (int tx = 0; tx < L.iw; tx += tileW) {
                drawStageCross(g, L.ix + tx + 19, L.iy + ty + 16, 4, L.ix, L.iy, maxX, maxY);
                drawStageCross(g, L.ix + tx + 101, L.iy + ty + 70, 3, L.ix, L.iy, maxX, maxY);
                drawStageCross(g, L.ix + tx + 51, L.iy + ty + 86, 3, L.ix, L.iy, maxX, maxY);
                drawStageDot(g, L.ix + tx + 73, L.iy + ty + 27, 2, L.ix, L.iy, maxX, maxY);
                drawStageDot(g, L.ix + tx + 112, L.iy + ty + 17, 2, L.ix, L.iy, maxX, maxY);
            }
        }
    }

    private static void drawStageCross(GuiGraphics g, int cx, int cy, int arm,
                                       int minX, int minY, int maxX, int maxY) {
        fillClamped(g, cx, cy - arm, cx + 1, cy + arm + 1, minX, minY, maxX, maxY, STAGE_STAR);
        fillClamped(g, cx - arm, cy, cx + arm + 1, cy + 1, minX, minY, maxX, maxY, STAGE_STAR);
    }

    private static void drawStageDot(GuiGraphics g, int x, int y, int sz,
                                     int minX, int minY, int maxX, int maxY) {
        fillClamped(g, x, y, x + sz, y + sz, minX, minY, maxX, maxY, STAGE_STAR);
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

    private void drawLeftRail(GuiGraphics g, Layout L) {
        int railBottom = L.iy + L.ih;
        // 右侧柔和硬投影
        g.fill(L.ix + L.railW, L.railTop + 3, L.ix + L.railW + 3, railBottom, 0x38000000);
        // 贴左 80% 宽通底白轨
        g.fill(L.ix, L.railTop, L.ix + L.railW, railBottom, RAIL_BG);
        // 顶部与右侧 2px 纯黑描边（左、底贴死面板内边缘）
        g.fill(L.ix, L.railTop, L.ix + L.railW, L.railTop + 2, ScreenChromeRenderer.INK);
        g.fill(L.ix + L.railW - 2, L.railTop, L.ix + L.railW, railBottom, ScreenChromeRenderer.INK);
        // 贯通无黑边加宽玫红条带（自白轨内顶无间断延伸至面板最底部）
        int spineRight = Math.min(L.ix + L.railW - 2, L.spineX + L.spineW);
        if (L.spineX < spineRight) {
            g.fill(L.spineX, L.railTop + 2, spineRight, railBottom, RAIL_SPINE);
        }
    }

    private void drawTopBar(GuiGraphics g, Layout L) {
        // 顶部居中贴顶粉红标题牌（左、右、下 2px 黑边，顶边贴死面板内顶，与 drawShopHeader 一致）
        int titleX = L.px + (L.pw - L.titleW) / 2;
        g.fill(titleX, L.iy, titleX + L.titleW, L.iy + L.titleH, ScreenChromeRenderer.PINK);
        g.fill(titleX, L.iy, titleX + 2, L.iy + L.titleH, ScreenChromeRenderer.INK);
        g.fill(titleX + L.titleW - 2, L.iy, titleX + L.titleW, L.iy + L.titleH, ScreenChromeRenderer.INK);
        g.fill(titleX, L.iy + L.titleH - 2, titleX + L.titleW, L.iy + L.titleH, ScreenChromeRenderer.INK);
        ScreenChromeRenderer.drawScaledCentered(g, font, modeTitle(),
                titleX + L.titleW * 0.5f, L.iy + (L.titleH - 2) * 0.5f,
                fitScale(modeTitle(), L.titleW - 12, 1.15f), ScreenChromeRenderer.TEXT_WHITE, true);

        // 右上角无黑底放大金币
        CoinAmountRenderer.drawBalanceRight(g, font, L.ix + L.iw - 8, L.iy + L.hdrH / 2, coins);

        // 顶部提示横幅（置于标题牌左侧安全区，自动渐隐，避免与居中标题或右侧金币重叠）
        if (bannerStartNs != 0L && bannerMessage != null && !bannerMessage.isEmpty()) {
            long elapsed = System.nanoTime() - bannerStartNs;
            if (elapsed >= 0L && elapsed < BANNER_DURATION_NS) {
                float remain = 1f - (float) elapsed / BANNER_DURATION_NS;
                float alpha = remain < 0.2f ? remain / 0.2f : 1f;
                int aBg = Mth.clamp(Math.round(alpha * 225f), 0, 255) << 24;
                int aFg = Mth.clamp(Math.round(alpha * 255f), 20, 255) << 24;

                int safeLeft = L.ix + 6;
                int safeRight = titleX - 6;
                int availW = safeRight - safeLeft;
                int bg = bannerSuccess ? (aBg | 0x1E3D1C)
                        : (bannerOk ? (aBg | 0x26283B) : (aBg | 0x451722));
                int border = bannerSuccess ? (aFg | 0x8FF034)
                        : (bannerOk ? (aFg | 0xFFD359) : (aFg | 0xFF5668));
                int fg = bannerSuccess ? (aFg | 0xD8FFAA)
                        : (bannerOk ? (aFg | 0xFFF2B2) : (aFg | 0xFFB8C0));
                int bh = 16;
                if (availW >= 52) {
                    String clipped = ellipsize(bannerMessage, availW - 12);
                    int bw = Math.min(availW, font.width(clipped) + 12);
                    int bx = safeLeft;
                    int by = L.iy + (L.hdrH - bh) / 2;
                    ScreenChromeRenderer.drawBox(g, bx, by, bw, bh, bg, border, 1);
                    g.drawString(font, clipped, bx + (bw - font.width(clipped)) / 2, by + 4, fg, true);
                } else {
                    int fallbackW = Math.max(48, L.iw - 20);
                    String clipped = ellipsize(bannerMessage, fallbackW - 12);
                    int bw = Math.min(fallbackW, font.width(clipped) + 12);
                    int bx = L.ix + (L.iw - bw) / 2;
                    int by = L.iy + L.titleH + 1;
                    ScreenChromeRenderer.drawBox(g, bx, by, bw, bh, bg, border, 1);
                    g.drawString(font, clipped, bx + (bw - font.width(clipped)) / 2, by + 4, fg, true);
                }
            }
        }
    }

    private void drawCapsuleTabs(GuiGraphics g, Layout L, int mouseX, int mouseY) {
        int step = L.tabH >= 22 ? 2 : 1;
        for (int i = 0; i < TAB_LABELS.length; i++) {
            boolean active = (i == activeTab);
            int tx = L.tabX + (active ? L.tabActiveShift : 0);
            int ty = L.tabY0 + i * (L.tabH + L.tabGap);
            boolean hover = !active && ScreenChromeRenderer.hit(mouseX, mouseY, tx, ty, L.tabW, L.tabH);

            int bg = active ? TAB_ACTIVE_BG : (hover ? TAB_HOVER_BG : TAB_IDLE_BG);
            // 像素阶梯胶囊（与 preview_extra.css .bs-cat-wrap 一致：黑外框 + 灰未选 / 黄激活右探）
            ScreenChromeRenderer.drawPixelCapsule(g, tx, ty, L.tabW, L.tabH,
                    2, step, true, true, bg, ScreenChromeRenderer.INK);

            String label = TAB_LABELS[i].getString();
            int lw = font.width(label);
            int lx = tx + (L.tabW - lw) / 2;
            int ly = ty + (L.tabH - 8) / 2;
            if (lw > L.tabW - 8) {
                ScreenChromeRenderer.drawScaledCentered(g, font, label, tx + L.tabW / 2f, ty + L.tabH / 2f,
                        fitScale(label, L.tabW - 8, 1f), active ? TAB_ACTIVE_FG : ScreenChromeRenderer.TEXT_WHITE, !active);
            } else if (active) {
                g.drawString(font, label, lx, ly, TAB_ACTIVE_FG, false);
            } else {
                ScreenChromeRenderer.drawOutlinedString(g, font, label, lx, ly,
                        ScreenChromeRenderer.TEXT_WHITE, 0xFF1E222E);
            }
        }
    }

    // ==================================================================
    // 右栏：背包物品展板（可滚动/拖拽 + 自动筛选 + Tooltip）
    // ==================================================================

    private void drawBagBoard(GuiGraphics g, Layout L, List<Integer> bagSlots, int mouseX, int mouseY) {
        // 深灰粗框外盒 + 右下硬投影
        g.fill(L.rightX + 4, L.rightY + 4, L.rightX + L.rightW + 4, L.rightY + L.rightH + 4, 0x55000000);
        ScreenChromeRenderer.drawBox(g, L.rightX, L.rightY, L.rightW, L.rightH,
                BOARD_OUTER, ScreenChromeRenderer.INK, 2);
        // 浅白内展板
        ScreenChromeRenderer.drawBox(g, L.boardInnerX, L.boardInnerY, L.boardInnerW, L.boardInnerH,
                BOARD_INNER, BOARD_LINE, 2);

        // 顶部工具栏
        int hdrX = L.boardInnerX + 4;
        int hdrY = L.boardInnerY + 3;
        int hdrW = L.boardInnerW - 8;
        if (activeTab == TAB_FORGE) {
            int gap = 3;
            int fw = (hdrW - gap * 2) / 3;
            int fh = L.bagHdrH - 4;
            for (int f = 0; f < FILTER_LABELS.length; f++) {
                int fx = hdrX + f * (fw + gap);
                boolean active = (forgeFilter == f);
                boolean hover = ScreenChromeRenderer.hit(mouseX, mouseY, fx, hdrY, fw, fh);
                int bg = active ? ScreenChromeRenderer.PINK : (hover ? 0xFFC5CBD8 : 0xFFD6DBE6);
                int fg = active ? ScreenChromeRenderer.TEXT_WHITE : CARD_NAME_FG;
                ScreenChromeRenderer.drawBox(g, fx, hdrY, fw, fh, bg, ScreenChromeRenderer.INK, 1);
                String lbl = FILTER_LABELS[f].getString();
                ScreenChromeRenderer.drawScaledCentered(g, font, lbl, fx + fw / 2f, hdrY + fh / 2f,
                        fitScale(lbl, fw - 4, 1f), fg, active);
            }
        } else {
            String title = activeTab == TAB_REFINE_AFFIX
                    ? tr("bag.refinable", bagSlots.size()) : tr("bag.chips", bagSlots.size());
            g.fill(hdrX, hdrY, hdrX + hdrW, hdrY + L.bagHdrH - 4, 0xFF272A36);
            String clipped = ellipsize(title, hdrW - 8);
            g.drawString(font, clipped, hdrX + (hdrW - font.width(clipped)) / 2,
                    hdrY + (L.bagHdrH - 12) / 2, ScreenChromeRenderer.TEXT_WHITE, false);
        }

        // 计算滚动上界
        int rows = (bagSlots.size() + L.gridCols - 1) / L.gridCols;
        int contentH = rows == 0 ? 0 : rows * L.cellH + (rows - 1) * L.cellGap;
        bagMaxScrollY = Math.max(0.0, contentH - L.gridH);
        bagScrollY = Mth.clamp(bagScrollY, 0.0, bagMaxScrollY);

        // 裁剪绘制物品卡片网格
        g.enableScissor(L.gridX, L.gridY, L.gridX + L.gridW, L.gridY + L.gridH);
        if (bagSlots.isEmpty()) {
            String emptyHint = switch (activeTab) {
                case TAB_FORGE -> tr("bag.empty_forge");
                case TAB_REFINE_AFFIX -> tr("bag.empty_refine");
                default -> tr("bag.empty_chips");
            };
            ScreenChromeRenderer.drawScaledCentered(g, font, emptyHint, L.gridX + L.gridW / 2f,
                    L.gridY + L.gridH / 2f, fitScale(emptyHint, L.gridW - 4, 1f), 0xFF6B7184, false);
        } else {
            int scrollPx = (int) Math.round(bagScrollY);
            boolean inGrid = ScreenChromeRenderer.hit(mouseX, mouseY, L.gridX, L.gridY, L.gridW, L.gridH)
                    && !(activeTab == TAB_FORGE && materialPopupOpen);

            for (int idx = 0; idx < bagSlots.size(); idx++) {
                int invSlot = bagSlots.get(idx);
                ItemStack stack = stackAt(invSlot);
                if (stack.isEmpty()) {
                    continue;
                }
                int col = idx % L.gridCols;
                int row = idx / L.gridCols;
                int cx = L.gridX + col * (L.cellW + L.cellGap);
                int cy = L.gridY + row * (L.cellH + L.cellGap) - scrollPx;
                if (cy + L.cellH < L.gridY || cy > L.gridY + L.gridH) {
                    continue;
                }

                boolean hovered = inGrid && ScreenChromeRenderer.hit(mouseX, mouseY, cx, cy, L.cellW, L.cellH);
                int slotRole = bagSlotRole(invSlot); // 0=未选, 1=已选/主槽, 2=副槽
                drawBagItemCard(g, stack, cx, cy, L.cellW, L.cellH, hovered, slotRole);
                if (hovered) {
                    hoveredTooltipStack = stack;
                }
            }
        }
        g.disableScissor();

        // 垂直滚动条
        if (bagMaxScrollY > 0.5) {
            int sbX = L.gridX + L.gridW + 2;
            float viewRatio = contentH <= 0 ? 1f : (float) L.gridH / contentH;
            ScreenChromeRenderer.drawScrollbarV(g, sbX, L.gridY, 4, L.gridH,
                    (float) bagScrollY, (float) bagMaxScrollY, viewRatio);
        }
    }

    /** 0=普通, 1=当前选中或核心主槽, 2=筹码精炼副筹垫槽 */
    private int bagSlotRole(int invSlot) {
        if (activeTab == TAB_FORGE) {
            return invSlot == forgeTargetSlot ? 1 : 0;
        }
        if (activeTab == TAB_REFINE_AFFIX) {
            return invSlot == refineAffixSlot ? 1 : 0;
        }
        if (invSlot == chipCoreSlot) {
            return 1;
        }
        for (int s : chipFeederSlots) {
            if (s == invSlot) {
                return 2;
            }
        }
        return 0;
    }

    private void drawBagItemCard(GuiGraphics g, ItemStack stack, int x, int y, int w, int h,
                                 boolean hovered, int role) {
        int bg = role == 2 ? 0xFFE3DCFA : (role == 1 ? 0xFFF3FFE6 : CARD_BG);
        int border = hovered ? ScreenChromeRenderer.INK : CARD_BORDER;
        ScreenChromeRenderer.drawBox(g, x, y, w, h, bg, border, 1);

        // 选中/已入槽高亮内框
        if (role == 1) {
            int hl = activeTab == TAB_REFINE_CHIP ? ScreenChromeRenderer.YELLOW_HI : ScreenChromeRenderer.LIME;
            ScreenChromeRenderer.drawBorder(g, x, y, w, h, ScreenChromeRenderer.INK, 1);
            ScreenChromeRenderer.drawBorder(g, x + 1, y + 1, w - 2, h - 2, hl, 2);
        } else if (role == 2) {
            ScreenChromeRenderer.drawBorder(g, x, y, w, h, ScreenChromeRenderer.INK, 1);
            ScreenChromeRenderer.drawBorder(g, x + 1, y + 1, w - 2, h - 2, 0xFFC066FF, 2);
        }

        // 筹码顶部体系细彩条
        if (stack.getItem() instanceof ChipItem ci && ci.def() != null) {
            int sysCol = ScreenChromeRenderer.opaque(ci.def().system().color());
            g.fill(x + 2, y + 2, x + w - 2, y + 4, sysCol);
        }

        // 物品图标（居中偏上）
        int iconX = x + (w - 16) / 2;
        int iconY = y + Math.max(4, (h - 24) / 2);
        g.renderItem(stack, iconX, iconY);

        // 右上角标：筹码精炼已入槽标「主/副」；词条页标词条色点
        if (activeTab == TAB_REFINE_CHIP && role > 0) {
            String badge = role == 1 ? tr("chip.core_badge") : tr("chip.feed_badge");
            int bBg = role == 1 ? 0xFFF5C02E : 0xFFA44CE8;
            int bFg = role == 1 ? ScreenChromeRenderer.LIME_TEXT : ScreenChromeRenderer.TEXT_WHITE;
            g.fill(x + w - 12, y + 2, x + w - 2, y + 12, bBg);
            ScreenChromeRenderer.drawScaledCentered(g, font, badge, x + w - 7, y + 7,
                    fitScale(badge, 9, 1f), bFg, false);
        } else if (activeTab != TAB_REFINE_CHIP) {
            AffixComponent comp = AffixComponent.of(stack);
            if (comp != null && comp.maxSlots() > 0) {
                int dotX = x + w - 5;
                int dotY = y + 3;
                List<AffixEntry> list = comp.entries() == null ? List.of() : comp.entries();
                int count = Math.min(5, comp.maxSlots());
                int dotStep = count > 3 ? 3 : 4;
                for (int i = 0; i < count; i++) {
                    int col = i < list.size() && list.get(i) != null && list.get(i).tier() != null
                            ? list.get(i).tier().argb() : 0xFF7B8090;
                    int dy = dotY + i * dotStep;
                    g.fill(dotX - 1, dy - 1, dotX + 3, dy + 3, ScreenChromeRenderer.INK);
                    g.fill(dotX, dy, dotX + 2, dy + 2, col);
                }
            }
        }

        // 底部紧凑信息条（筹码显示星级，卡牌/其它显示短名）
        int footH = 10;
        int footY = y + h - footH - 1;
        g.fill(x + 2, footY, x + w - 2, y + h - 1, 0xFF1A1D28);
        String footText;
        int footCol;
        if (stack.getItem() instanceof ChipItem ci && ci.def() != null) {
            int star = Mth.clamp(ci.def().cost(), 1, 3);
            footText = star + "★";
            footCol = star >= 3 ? ScreenChromeRenderer.TEXT_GOLD
                    : (star == 2 ? 0xFFD99CFF : 0xFF84D6FF);
        } else {
            footText = ellipsize(stack.getHoverName().getString(), w - 6);
            footCol = ScreenChromeRenderer.TEXT_SOFT;
        }
        ScreenChromeRenderer.drawScaledCentered(g, font, footText,
                x + w * 0.5f, footY + footH * 0.5f, 0.85f, footCol, false);
    }

    // ==================================================================
    // 中栏工作台总控
    // ==================================================================

    private void drawMiddleWorkbench(GuiGraphics g, Layout L, int mouseX, int mouseY) {
        // 深暗像素工作台底板
        ScreenChromeRenderer.drawInsetBox(g, L.midX, L.midY, L.midW, L.midCardH, ScreenChromeRenderer.SLOT_BG);

        // 操作成功/失败高亮闪光边框
        if (flashStartNs != 0L) {
            long elapsed = System.nanoTime() - flashStartNs;
            if (elapsed >= 0L && elapsed < FLASH_DURATION_NS) {
                float p = 1f - (float) elapsed / FLASH_DURATION_NS;
                float pulse = p * (0.65f + 0.35f * Mth.sin(p * 18f));
                int alpha = Mth.clamp(Math.round(pulse * 255f), 0, 255);
                int rgb = flashSuccess ? 0x8FF034 : 0xFF5668;
                int borderCol = (alpha << 24) | rgb;
                int glowFill = (Math.min(72, alpha / 3) << 24) | rgb;
                g.fill(L.midX + 2, L.midY + 2, L.midX + L.midW - 2, L.midY + L.midCardH - 2, glowFill);
                ScreenChromeRenderer.drawBorder(g, L.midX, L.midY, L.midW, L.midCardH, borderCol, 2);
            }
        }

        if (activeTab == TAB_FORGE) {
            renderForgeTab(g, L, mouseX, mouseY);
        } else if (activeTab == TAB_REFINE_AFFIX) {
            renderRefineAffixTab(g, L, mouseX, mouseY);
        } else {
            renderRefineChipTab(g, L, mouseX, mouseY);
        }
    }

    // ==================================================================
    // 胶囊 ①：词条锻造（附加 + 刷新重铸 + 锁定 + 开槽）
    // ==================================================================

    private void renderForgeTab(GuiGraphics g, Layout L, int mouseX, int mouseY) {
        int pad = 7;
        int cx = L.midX + pad;
        int cy = L.midY + pad;
        int cw = L.midW - pad * 2;
        int bottomY = L.midY + L.midCardH - pad;

        ItemStack target = stackAt(forgeTargetSlot);
        if (target.isEmpty() || !InherentAffixes.isEligibleForAffix(target)) {
            String subHint = isBookstore() ? tr("forge.bookstore_hint")
                    : (isReforge() ? tr("forge.reforge_hint") : tr("forge.hint"));
            String emptyBtn = isBookstore() ? tr("action.attach")
                    : (isReforge() ? tr("action.reroll") : tr("action.select"));
            drawEmptyCenterHint(g, L.midX, L.midY, L.midW, L.midCardH,
                    tr("forge.select"), subHint);
            ScreenChromeRenderer.drawButton(g, font, emptyBtn,
                    L.btnX, L.btnY, L.btnW, L.btnH, mouseX, mouseY, false, ScreenChromeRenderer.BtnStyle.PINK);
            return;
        }

        AffixComponent comp = AffixComponent.of(target);
        int maxSlots = comp == null ? 0 : comp.maxSlots();
        List<AffixEntry> entries = comp == null || comp.entries() == null ? List.of() : comp.entries();
        boolean hasEmpty = comp != null && comp.hasEmptySlot();
        boolean showUnlock = !isSingleMode() && comp != null && comp.canUnlockSlot();

        // 1) 上方：32×32 大图标 + 名称 + 倾向材料选择器（单模式隐藏材料选择，改显示服务说明）
        int iconBox = L.midCardH >= 175 ? 38 : 34;
        ScreenChromeRenderer.drawInsetBox(g, cx, cy, iconBox, iconBox, SUB_CARD_BG);
        drawScaledItem(g, target, cx + iconBox / 2f, cy + iconBox / 2f, iconBox >= 38 ? 2.0f : 1.75f);
        if (!materialPopupOpen && ScreenChromeRenderer.hit(mouseX, mouseY, cx, cy, iconBox, iconBox)) {
            hoveredTooltipStack = target;
        }

        int infoX = cx + iconBox + 7;
        int infoW = Math.max(60, cw - iconBox - 7);
        String slotBadge = tr("forge.slots", entries.size(), maxSlots);
        int badgeW = font.width(slotBadge);
        String itemName = ellipsize(target.getHoverName().getString(), infoW - badgeW - 6);
        g.drawString(font, itemName, infoX, cy + 1, ScreenChromeRenderer.TEXT_GOLD, true);
        g.drawString(font, slotBadge, infoX + infoW - badgeW, cy + 1, ScreenChromeRenderer.TEXT_CYAN, false);

        int matY = cy + 13;
        int matH = Math.max(19, iconBox - 13);
        AffixMaterial selMat = isSingleMode() || selectedMaterialId.isEmpty()
                ? null : AffixMaterial.byId(selectedMaterialId);
        if (!isSingleMode()) {
            // 全功能模式：保留 7 种倾向材料选择器按钮
            int selOwned = countMaterial(selMat);
            boolean matHover = !materialPopupOpen && ScreenChromeRenderer.hit(mouseX, mouseY, infoX, matY, infoW, matH);
            int matBg = materialPopupOpen ? 0xFF282040 : (matHover ? 0xFF23293A : 0xFF181B26);
            int matBorder = selMat != null ? ScreenChromeRenderer.YELLOW : ScreenChromeRenderer.INNER_LINE;
            ScreenChromeRenderer.drawBox(g, infoX, matY, infoW, matH, matBg, matBorder, 1);

            int textStart = infoX + 4;
            if (selMat != null && selMat.item() != null) {
                ItemStack matStack = new ItemStack(selMat.item());
                drawScaledItem(g, matStack, infoX + 9, matY + matH / 2f, 0.85f);
                textStart = infoX + 18;
            }
            String arrow = materialPopupOpen ? "▲" : "▼";
            int arrowW = font.width(arrow);
            int matMaxW = infoX + infoW - arrowW - 6 - textStart;
            String count = selMat == null ? "" : " ×" + selOwned;
            String matName = selMat == null ? tr("material.none") : selMat.displayName().getString();
            String matText = ellipsize(matName, matMaxW - font.width(count)) + count;
            g.drawString(font, matText, textStart, matY + (matH - 8) / 2,
                    selMat == null ? ScreenChromeRenderer.TEXT_MUTED : ScreenChromeRenderer.TEXT_WHITE, false);
            g.drawString(font, arrow, infoX + infoW - arrowW - 4, matY + (matH - 8) / 2,
                    ScreenChromeRenderer.TEXT_GOLD, false);
            if (matHover && selMat != null) {
                hoveredCustomTooltip = materialTooltip(selMat, selOwned);
            }
        } else {
            // 书店 / 重铸台单模式：隐藏 7 种倾向材料栏，展示当前工作台简洁说明
            ScreenChromeRenderer.drawBox(g, infoX, matY, infoW, matH, 0xFF151824, ScreenChromeRenderer.INNER_LINE, 1);
            String modeNote = isBookstore()
                    ? tr("forge.attach_note", AffixRoller.attachCost()) : tr("forge.reroll_note");
            ScreenChromeRenderer.drawScaledString(g, font, modeNote, infoX + 4, matY + (matH - 8) / 2,
                    fitScale(modeNote, infoW - 8, 1f), ScreenChromeRenderer.TEXT_SOFT, false);
        }

        // 2) 底部「开启新词条槽」独立操作行（仅全功能模式显示，书店/重铸台隐藏）
        int unlockH = showUnlock ? (L.midCardH >= 175 ? 22 : 19) : 0;
        int unlockY = bottomY - unlockH;
        if (showUnlock) {
            int shadowNeed = AffixRoller.unlockShadows(maxSlots);
            int unlockCoins = AffixRoller.unlockCoins(maxSlots);
            AffixMaterial shadowMat = AffixMaterial.SHADOW_CORE;
            int shadowOwned = countMaterial(shadowMat);
            boolean isQueen = ChipClientState.isQueen();
            boolean shadowOk = shadowOwned >= shadowNeed;
            boolean unlockLit = shadowOk && Coins.isButtonLit(coins, unlockCoins, isQueen);
            boolean unlockPay = shadowOk && Coins.canPay(coins, unlockCoins, isQueen);
            boolean uHover = !materialPopupOpen && ScreenChromeRenderer.hit(mouseX, mouseY, cx, unlockY, cw, unlockH);
            int uBg = uHover ? 0xFF28342A : 0xFF1A202C;
            int uBorder = unlockLit ? ScreenChromeRenderer.LIME
                    : (unlockPay ? 0xFFFFB259 : ScreenChromeRenderer.INNER_LINE);
            ScreenChromeRenderer.drawBox(g, cx, unlockY, cw, unlockH, uBg, uBorder, 1);

            String leftLabel = tr("forge.unlock");
            int labelW = Math.min(font.width(leftLabel), cw / 4);
            int textY = unlockY + (unlockH - 8) / 2;
            ScreenChromeRenderer.drawScaledString(g, font, leftLabel, cx + 5, textY,
                    fitScale(leftLabel, labelW, 1f), unlockLit ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.TEXT_SOFT, false);
            int costColor = unlockLit ? ScreenChromeRenderer.TEXT_GOLD
                    : (unlockPay ? 0xFFFFB259 : ScreenChromeRenderer.TEXT_BAD);
            drawMaterialCost(g, shadowMat, shadowOwned, shadowNeed, unlockCoins,
                    cx + labelW + 9, textY, cw - labelW - 14, costColor, costColor, uHover);
        }

        // 3) 中部：竖排词条槽列表（支持 3~5 槽裁剪滚动）
        int listTop = cy + iconBox + 6;
        int listBottom = showUnlock ? unlockY - 5 : bottomY;
        int listH = Math.max(36, listBottom - listTop);
        int slotCount = Math.max(1, maxSlots);
        int gap = 3;
        int rowH = Mth.clamp((listH - gap * (Math.min(slotCount, 3) - 1)) / Math.min(slotCount, 3), 18, 26);
        int contentH = slotCount * rowH + Math.max(0, slotCount - 1) * gap;
        forgeListMaxScrollY = Math.max(0.0, contentH - listH);
        forgeListScrollY = Mth.clamp(forgeListScrollY, 0.0, forgeListMaxScrollY);
        int rowW = forgeListMaxScrollY > 0.5 ? cw - 6 : cw;
        int scrollPx = (int) Math.round(forgeListScrollY);
        boolean inList = !materialPopupOpen && ScreenChromeRenderer.hit(mouseX, mouseY, cx, listTop, rowW, listH);

        g.enableScissor(cx, listTop, cx + rowW, listTop + listH);
        for (int i = 0; i < maxSlots; i++) {
            int ry = listTop + i * (rowH + gap) - scrollPx;
            if (ry + rowH < listTop || ry > listTop + listH) {
                continue;
            }
            if (i < entries.size() && entries.get(i) != null) {
                AffixEntry entry = entries.get(i);
                AffixTier tier = entry.tier() == null ? AffixTier.BLUE : entry.tier();
                AffixDef def = AffixRegistry.byId(entry.affixId());
                String affixText = def != null ? def.formatComponent(tier, entry.roll()).getString() : safeStr(entry.affixId());
                boolean wuxing = isWuxingEntry(entry);

                int rowBg = wuxing ? 0xFF282112 : (entry.locked() ? 0xFF221F2D : SUB_CARD_BG);
                ScreenChromeRenderer.drawBox(g, cx, ry, rowW, rowH, rowBg, ScreenChromeRenderer.INK, 1);
                // 左侧 4px 品质色条（蓝 / 紫 / 金）
                g.fill(cx + 1, ry + 1, cx + 5, ry + rowH - 1, tier.argb());

                int textRightEdge = cx + rowW - 4;
                boolean rightWidgetHover = false;

                if (wuxing) {
                    // 五行永久词条：行尾显示金色「永固」徽标（不渲染锁定切换按钮）
                    int permW = rowW >= 184 ? 34 : 26;
                    int permH = Math.min(rowH - 4, 16);
                    int permX = cx + rowW - permW - 3;
                    int permY = ry + (rowH - permH) / 2;
                    rightWidgetHover = inList && ScreenChromeRenderer.hit(mouseX, mouseY, permX, permY, permW, permH);
                    int permBg = rightWidgetHover ? 0xFF6B4C12 : 0xFF4A340C;
                    ScreenChromeRenderer.drawBox(g, permX, permY, permW, permH,
                            permBg, ScreenChromeRenderer.TEXT_GOLD, 1);
                    String permTxt = tr("forge.permanent");
                    ScreenChromeRenderer.drawScaledCentered(g, font, permTxt, permX + permW / 2f, permY + permH / 2f,
                            fitScale(permTxt, permW - 4, 1f), ScreenChromeRenderer.TEXT_GOLD, true);
                    if (rightWidgetHover) {
                        hoveredCustomTooltip = List.of(message("forge.permanent_hint"));
                    }
                    textRightEdge = permX - 4;
                } else if (!isBookstore()) {
                    // 非书店模式（重铸台 / 全功能工坊）：右侧锁定切换按钮
                    int lockW = rowW >= 184 ? 34 : 24;
                    int lockH = Math.min(rowH - 4, 16);
                    int lockX = cx + rowW - lockW - 3;
                    int lockY = ry + (rowH - lockH) / 2;
                    rightWidgetHover = inList
                            && ScreenChromeRenderer.hit(mouseX, mouseY, lockX, lockY, lockW, lockH);
                    int lockBg = entry.locked()
                            ? (rightWidgetHover ? 0xFF6B5314 : 0xFF4D3B10)
                            : (rightWidgetHover ? 0xFF33394A : 0xFF222634);
                    int lockBorder = entry.locked() ? ScreenChromeRenderer.TEXT_GOLD : ScreenChromeRenderer.INNER_LINE;
                    ScreenChromeRenderer.drawBox(g, lockX, lockY, lockW, lockH, lockBg, lockBorder, 1);
                    drawPixelLockIcon(g, lockX + 4, lockY + (lockH - 8) / 2, entry.locked());
                    if (lockW >= 32) {
                        String lTxt = entry.locked() ? tr("forge.locked") : tr("forge.lock");
                        ScreenChromeRenderer.drawScaledString(g, font, lTxt, lockX + 13, lockY + (lockH - 8) / 2,
                                fitScale(lTxt, lockW - 15, 1f),
                                entry.locked() ? ScreenChromeRenderer.TEXT_GOLD : ScreenChromeRenderer.TEXT_MUTED, false);
                    }
                    if (rightWidgetHover) {
                        hoveredCustomTooltip = List.of(entry.locked() ? message("forge.unlock_affix") : message("forge.lock"));
                    }
                    textRightEdge = lockX - 4;
                }

                // 品质短标 + 词条文字
                String tierTag = "[" + tierLabel(tier) + "] ";
                int tagW = font.width(tierTag);
                int textX = cx + 8;
                int textY = ry + (rowH - 8) / 2;
                g.drawString(font, tierTag, textX, textY, tier.argb(), false);

                int availTxtW = Math.max(20, textRightEdge - (textX + tagW));
                String clipped = ellipsize(affixText, availTxtW);
                g.drawString(font, clipped, textX + tagW, textY, ScreenChromeRenderer.TEXT_WHITE, false);

                if (inList && !rightWidgetHover
                        && ScreenChromeRenderer.hit(mouseX, mouseY, cx, ry, textRightEdge - cx, rowH)) {
                    if (wuxing) {
                        hoveredCustomTooltip = List.of(
                                Component.literal(tierTag + affixText),
                                message("forge.permanent_hint"));
                    } else if (font.width(affixText) > availTxtW) {
                        hoveredCustomTooltip = List.of(Component.literal(tierTag + affixText));
                    }
                }
            } else {
                // 空词条槽
                ScreenChromeRenderer.drawBox(g, cx, ry, rowW, rowH, 0x99121520, 0xFF3E4457, 1);
                String empty = tr("forge.empty_slot");
                g.drawString(font, empty, cx + (rowW - font.width(empty)) / 2,
                        ry + (rowH - 8) / 2, ScreenChromeRenderer.TEXT_MUTED, false);
            }
        }
        g.disableScissor();
        if (forgeListMaxScrollY > 0.5) {
            ScreenChromeRenderer.drawScrollbarV(g, cx + cw - 4, listTop, 3, listH,
                    (float) forgeListScrollY, (float) forgeListMaxScrollY, (float) listH / contentH);
        }

        // 4) 底部主操作按钮与提示栏（按模式严格区分：书店仅附加 / 重铸台仅刷新 / 全功能自动切换）
        int lockedNonWuxing = 0;
        int rerollableCount = 0;
        for (AffixEntry e : entries) {
            if (e == null || isWuxingEntry(e)) {
                continue;
            }
            if (e.locked()) {
                lockedNonWuxing++;
            } else {
                rerollableCount++;
            }
        }

        boolean isQueen = ChipClientState.isQueen();

        if (isBookstore()) {
            int cost = AffixRoller.attachCost();
            boolean coinLit = Coins.isButtonLit(coins, cost, isQueen);
            boolean coinPay = Coins.canPay(coins, cost, isQueen);
            boolean btnLit = !isActionLocked() && hasEmpty && coinLit;
            String hint;
            int hintCol;
            if (!hasEmpty) {
                hint = tr("forge.slots_full");
                hintCol = ScreenChromeRenderer.TEXT_BAD;
            } else if (!coinPay) {
                hint = tr("cost.insufficient");
                hintCol = ScreenChromeRenderer.TEXT_BAD;
            } else if (!coinLit) {
                hint = tr("cost.overdraft");
                hintCol = 0xFFFFB259;
            } else {
                hint = tr("forge.add");
                hintCol = ScreenChromeRenderer.TEXT_SOFT;
            }
            drawActionHint(g, L, mouseX, mouseY, hint, hintCol);
            ScreenChromeRenderer.drawPriceButton(g, font, priceLabel(L, tr("action.attach"), cost), cost,
                    L.btnX, L.btnY, L.btnW, L.btnH, mouseX, mouseY, btnLit, ScreenChromeRenderer.BtnStyle.PINK);
        } else if (isReforge()) {
            int cost = comp == null ? 0 : AffixRoller.rerollCost(comp);
            boolean noAffix = entries.isEmpty();
            boolean noRerollable = !noAffix && rerollableCount <= 0;
            boolean bizReady = !noAffix && !noRerollable;
            boolean coinLit = Coins.isButtonLit(coins, cost, isQueen);
            boolean coinPay = Coins.canPay(coins, cost, isQueen);
            boolean btnLit = !isActionLocked() && bizReady && coinLit;
            String hint;
            int hintCol;
            if (noAffix) {
                hint = tr("forge.no_affix");
                hintCol = ScreenChromeRenderer.TEXT_BAD;
            } else if (noRerollable) {
                hint = lockedNonWuxing > 0 ? tr("forge.all_locked") : tr("forge.only_permanent");
                hintCol = ScreenChromeRenderer.TEXT_BAD;
            } else if (!coinPay) {
                hint = tr("cost.insufficient");
                hintCol = ScreenChromeRenderer.TEXT_BAD;
            } else if (!coinLit) {
                hint = tr("cost.overdraft");
                hintCol = 0xFFFFB259;
            } else if (lockedNonWuxing > 0) {
                hint = tr("cost.locks", lockedNonWuxing);
                hintCol = ScreenChromeRenderer.TEXT_GOLD;
            } else {
                hint = tr("forge.reroll");
                hintCol = ScreenChromeRenderer.TEXT_SOFT;
            }
            drawActionHint(g, L, mouseX, mouseY, hint, hintCol);
            if (noAffix) {
                ScreenChromeRenderer.drawButton(g, font, tr("action.reroll"),
                        L.btnX, L.btnY, L.btnW, L.btnH, mouseX, mouseY, false, ScreenChromeRenderer.BtnStyle.PINK);
            } else {
                ScreenChromeRenderer.drawPriceButton(g, font, priceLabel(L, tr("action.reroll"), cost), cost,
                        L.btnX, L.btnY, L.btnW, L.btnH, mouseX, mouseY, btnLit, ScreenChromeRenderer.BtnStyle.PINK);
            }
        } else {
            int cost = hasEmpty ? AffixRoller.attachCost() : (comp == null ? 0 : AffixRoller.rerollCost(comp));
            boolean allLocked = !hasEmpty && !entries.isEmpty() && rerollableCount <= 0;
            boolean coinLit = Coins.isButtonLit(coins, cost, isQueen);
            boolean coinPay = Coins.canPay(coins, cost, isQueen);
            boolean btnLit = !isActionLocked() && !allLocked && coinLit;
            String btnPrefix = hasEmpty ? tr("action.attach") : tr("action.reroll");
            String hint;
            int hintCol;
            if (allLocked) {
                hint = lockedNonWuxing > 0 ? tr("forge.all_locked") : tr("forge.only_permanent");
                hintCol = ScreenChromeRenderer.TEXT_BAD;
            } else if (!coinPay) {
                hint = tr("cost.insufficient");
                hintCol = ScreenChromeRenderer.TEXT_BAD;
            } else if (!coinLit) {
                hint = tr("cost.overdraft");
                hintCol = 0xFFFFB259;
            } else if (!hasEmpty && lockedNonWuxing > 0) {
                hint = tr("cost.locks", lockedNonWuxing);
                hintCol = ScreenChromeRenderer.TEXT_GOLD;
            } else if (selMat != null) {
                hint = tr("material.selected", selMat.displayName());
                hintCol = ScreenChromeRenderer.TEXT_CYAN;
            } else {
                hint = hasEmpty ? tr("forge.add") : tr("forge.reroll");
                hintCol = ScreenChromeRenderer.TEXT_SOFT;
            }
            drawActionHint(g, L, mouseX, mouseY, hint, hintCol);
            ScreenChromeRenderer.drawPriceButton(g, font, priceLabel(L, btnPrefix, cost), cost,
                    L.btnX, L.btnY, L.btnW, L.btnH, mouseX, mouseY, btnLit, ScreenChromeRenderer.BtnStyle.PINK);
        }
    }

    private static List<Component> materialTooltip(AffixMaterial mat, int owned) {
        return List.of(message("material.owned", mat.displayName(), owned), mat.biasText(), mat.usageText());
    }

    /** 窄栏优先保留图标、拥有量/需求量与金币，悬停查看全名。 */
    private void drawMaterialCost(GuiGraphics g, AffixMaterial mat, int owned, int need, int cost,
                                  int x, int y, int width, int matColor, int coinColor, boolean hover) {
        String coinsText = tr("cost.coins", cost);
        int coinW = Math.min(font.width(coinsText), width / 2);
        int matW = width - coinW - 18;
        String counts = owned + "/" + need;
        String full = tr("cost.material", mat.displayName(), owned, need);
        String label = font.width(full) <= matW ? full : counts;
        drawScaledItem(g, new ItemStack(mat.item()), x + 6, y + 4, 0.72f);
        ScreenChromeRenderer.drawScaledString(g, font, label, x + 14, y, fitScale(label, matW, 1f), matColor, false);
        ScreenChromeRenderer.drawScaledString(g, font, coinsText, x + width - coinW, y,
                fitScale(coinsText, coinW, 1f), coinColor, false);
        if (hover) {
            hoveredCustomTooltip = List.of(Component.literal(full), Component.literal(coinsText), mat.usageText());
        }
    }

    /** 倾向材料下拉浮层（覆盖中栏，支持点击选择与滚动） */
    private void drawMaterialPopup(GuiGraphics g, Layout L, int mouseX, int mouseY) {
        int[] rect = materialPopupRect(L);
        int px = rect[0], py = rect[1], pw = rect[2], ph = rect[3];
        g.fill(px + 3, py + 3, px + pw + 3, py + ph + 3, 0x88000000);
        ScreenChromeRenderer.drawBox(g, px, py, pw, ph, 0xFA141724, ScreenChromeRenderer.YELLOW, 2);

        List<AffixMaterial> mats = List.of(AffixMaterial.values());
        int totalRows = 1 + mats.size();
        int rowH = 22;
        int innerX = px + 4;
        int innerY = py + 4;
        int innerW = pw - 12;
        int innerH = ph - 8;
        int contentH = totalRows * rowH;
        double maxScroll = Math.max(0.0, contentH - innerH);
        materialPopupScroll = Mth.clamp(materialPopupScroll, 0.0, maxScroll);

        g.enableScissor(innerX, innerY, innerX + innerW, innerY + innerH);
        int scrollPx = (int) Math.round(materialPopupScroll);
        boolean inList = ScreenChromeRenderer.hit(mouseX, mouseY, innerX, innerY, innerW, innerH);

        for (int i = 0; i < totalRows; i++) {
            int ry = innerY + i * rowH - scrollPx;
            if (ry + rowH < innerY || ry > innerY + innerH) {
                continue;
            }
            boolean isNone = (i == 0);
            AffixMaterial mat = isNone ? null : mats.get(i - 1);
            int owned = isNone ? 1 : countMaterial(mat);
            boolean selected = isNone ? selectedMaterialId.isEmpty()
                    : (mat != null && selectedMaterialId.equals(mat.id()));
            boolean hover = inList && ScreenChromeRenderer.hit(mouseX, mouseY, innerX, ry, innerW, rowH - 1);

            int bg = selected ? 0xFF283A24 : (hover ? 0xFF242A3E : 0xFF191D2C);
            ScreenChromeRenderer.drawBox(g, innerX, ry, innerW, rowH - 1, bg,
                    selected ? ScreenChromeRenderer.LIME : 0xFF343A4E, 1);

            if (isNone) {
                String randomLabel = tr("material.random");
                ScreenChromeRenderer.drawScaledString(g, font, randomLabel, innerX + 6, ry + 7,
                        fitScale(randomLabel, innerW - 12, 1f),
                        selected ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.TEXT_WHITE, false);
            } else if (mat != null) {
                if (mat.item() != null) {
                    drawScaledItem(g, new ItemStack(mat.item()), innerX + 10, ry + 10, 0.9f);
                }
                String cntStr = "×" + owned;
                int cntW = font.width(cntStr);
                int nameX = innerX + 20;
                int nameMaxW = innerW - 28 - cntW;
                String matName = mat.displayName().getString();
                ScreenChromeRenderer.drawScaledString(g, font, matName, nameX, ry + 2,
                        fitScale(matName, nameMaxW, 1f),
                        owned > 0 ? ScreenChromeRenderer.TEXT_WHITE : ScreenChromeRenderer.TEXT_MUTED, false);
                g.drawString(font, ellipsize(mat.biasText().getString(), nameMaxW), nameX, ry + 11,
                        ScreenChromeRenderer.TEXT_MUTED, false);
                g.drawString(font, cntStr, innerX + innerW - cntW - 4, ry + 7,
                        owned > 0 ? ScreenChromeRenderer.TEXT_GOLD : ScreenChromeRenderer.TEXT_BAD, false);
                if (hover) {
                    hoveredCustomTooltip = materialTooltip(mat, owned);
                }
            }
        }
        g.disableScissor();

        if (maxScroll > 0.5) {
            ScreenChromeRenderer.drawScrollbarV(g, px + pw - 6, innerY, 3, innerH,
                    (float) materialPopupScroll, (float) maxScroll, (float) innerH / contentH);
        }
    }

    private int[] materialPopupRect(Layout L) {
        int pw = Math.max(136, L.midW - 10);
        int ph = Math.min(L.midCardH - 12, 140);
        int px = L.midX + (L.midW - pw) / 2;
        int py = L.midY + 24;
        if (py + ph > L.midY + L.midCardH - 4) {
            py = L.midY + L.midCardH - ph - 4;
        }
        return new int[]{px, py, pw, ph};
    }

    // ==================================================================
    // 胶囊 ②：词条精炼（纯材料精炼，当前→精炼后数值实时对比）
    // ==================================================================

    private void renderRefineAffixTab(GuiGraphics g, Layout L, int mouseX, int mouseY) {
        int pad = 7;
        int cx = L.midX + pad;
        int cy = L.midY + pad;
        int cw = L.midW - pad * 2;
        int bottomY = L.midY + L.midCardH - pad;

        ItemStack target = stackAt(refineAffixSlot);
        if (!hasRefinableAffix(target)) {
            drawEmptyCenterHint(g, L.midX, L.midY, L.midW, L.midCardH,
                    tr("refine.select"), tr("refine.hint", AffixMaterial.MOONLIGHT_DUST.displayName()));
            ScreenChromeRenderer.drawButton(g, font, tr("action.refine_affix"),
                    L.btnX, L.btnY, L.btnW, L.btnH, mouseX, mouseY, false, ScreenChromeRenderer.BtnStyle.PINK);
            return;
        }

        AffixComponent comp = AffixComponent.of(target);
        List<AffixEntry> entries = comp == null || comp.entries() == null ? List.of() : comp.entries();

        // 1) 顶部物品行
        int hdrBox = 24;
        ScreenChromeRenderer.drawInsetBox(g, cx, cy, hdrBox, hdrBox, SUB_CARD_BG);
        drawScaledItem(g, target, cx + hdrBox / 2f, cy + hdrBox / 2f, 1.15f);
        if (ScreenChromeRenderer.hit(mouseX, mouseY, cx, cy, hdrBox, hdrBox)) {
            hoveredTooltipStack = target;
        }
        g.drawString(font, ellipsize(target.getHoverName().getString(), cw - hdrBox - 8),
                cx + hdrBox + 6, cy + 2, ScreenChromeRenderer.TEXT_GOLD, true);
        String chooseHint = tr("refine.choose");
        ScreenChromeRenderer.drawScaledString(g, font, chooseHint, cx + hdrBox + 6, cy + 13,
                fitScale(chooseHint, cw - hdrBox - 8, 1f), ScreenChromeRenderer.TEXT_MUTED, false);

        // 2) 底部对比预览卡高度预留
        int previewH = L.midCardH >= 180 ? 64 : 52;
        int previewY = bottomY - previewH;

        // 3) 中部：可精炼词条列表（支持 3~5 条裁剪滚动）
        int listTop = cy + hdrBox + 5;
        int listH = Math.max(24, previewY - 5 - listTop);
        int count = Math.max(1, entries.size());
        int gap = 3;
        int rowH = Mth.clamp((listH - gap * (Math.min(count, 3) - 1)) / Math.min(count, 3), 16, 22);
        int contentH = count * rowH + Math.max(0, count - 1) * gap;
        refineListMaxScrollY = Math.max(0.0, contentH - listH);
        refineListScrollY = Mth.clamp(refineListScrollY, 0.0, refineListMaxScrollY);
        int rowW = refineListMaxScrollY > 0.5 ? cw - 6 : cw;
        int scrollPx = (int) Math.round(refineListScrollY);
        boolean inList = ScreenChromeRenderer.hit(mouseX, mouseY, cx, listTop, rowW, listH);

        g.enableScissor(cx, listTop, cx + rowW, listTop + listH);
        for (int i = 0; i < entries.size(); i++) {
            int ry = listTop + i * (rowH + gap) - scrollPx;
            if (ry + rowH < listTop || ry > listTop + listH) {
                continue;
            }
            AffixEntry entry = entries.get(i);
            if (entry == null) {
                continue;
            }
            AffixTier tier = entry.tier() == null ? AffixTier.BLUE : entry.tier();
            boolean refinable = tier.next() != null;
            boolean sel = (i == refineEntryIndex && refinable);
            boolean hover = inList && refinable && ScreenChromeRenderer.hit(mouseX, mouseY, cx, ry, rowW, rowH);

            int bg = !refinable ? 0xB0181A22 : (sel ? 0xFF1E3320 : (hover ? 0xFF22283A : SUB_CARD_BG));
            int border = sel ? ScreenChromeRenderer.LIME : (hover ? ScreenChromeRenderer.TEXT_SOFT : ScreenChromeRenderer.INK);
            ScreenChromeRenderer.drawBox(g, cx, ry, rowW, rowH, bg, border, 1);
            g.fill(cx + 1, ry + 1, cx + 5, ry + rowH - 1, tier.argb());

            AffixDef def = AffixRegistry.byId(entry.affixId());
            String txt = def != null ? def.formatComponent(tier, entry.roll()).getString() : safeStr(entry.affixId());
            String status = refinable ? tierLabel(tier) + "→" + tierLabel(tier.next()) : tr("refine.max");
            int stW = font.width(status);
            int txtAvail = Math.max(20, rowW - stW - 14);
            g.drawString(font, ellipsize(txt, txtAvail), cx + 8, ry + (rowH - 8) / 2,
                    refinable ? ScreenChromeRenderer.TEXT_WHITE : ScreenChromeRenderer.TEXT_MUTED, false);
            g.drawString(font, status, cx + rowW - stW - 4, ry + (rowH - 8) / 2,
                    refinable ? tier.next().argb() : ScreenChromeRenderer.TEXT_GOLD, false);
            if (inList && ScreenChromeRenderer.hit(mouseX, mouseY, cx, ry, rowW, rowH)
                    && font.width(txt) > txtAvail) {
                hoveredCustomTooltip = List.of(Component.literal("[" + tierLabel(tier) + "] " + txt));
            }
        }
        g.disableScissor();
        if (refineListMaxScrollY > 0.5) {
            ScreenChromeRenderer.drawScrollbarV(g, cx + cw - 4, listTop, 3, listH,
                    (float) refineListScrollY, (float) refineListMaxScrollY, (float) listH / contentH);
        }

        // 4) 下部：当前数值 → 精炼后数值 实时对比卡片 + 月光之尘消耗
        ScreenChromeRenderer.drawBox(g, cx, previewY, cw, previewH, 0xFF131622, ScreenChromeRenderer.INNER_LINE, 1);
        AffixEntry chosen = (refineEntryIndex >= 0 && refineEntryIndex < entries.size())
                ? entries.get(refineEntryIndex) : null;
        if (chosen == null || chosen.tier() == null || chosen.tier().next() == null) {
            ScreenChromeRenderer.drawScaledCentered(g, font, chooseHint, cx + cw / 2f, previewY + previewH / 2f,
                    fitScale(chooseHint, cw - 8, 1f), ScreenChromeRenderer.TEXT_MUTED, false);
            ScreenChromeRenderer.drawButton(g, font, tr("action.refine_affix"),
                    L.btnX, L.btnY, L.btnW, L.btnH, mouseX, mouseY, false, ScreenChromeRenderer.BtnStyle.PINK);
            return;
        }

        AffixTier curTier = chosen.tier();
        AffixTier nextTier = curTier.next();
        AffixDef def = AffixRegistry.byId(chosen.affixId());
        String curStr = def != null ? def.formatComponent(curTier, chosen.roll()).getString() : safeStr(chosen.affixId());
        String nextStr = def != null ? def.formatComponent(nextTier, chosen.roll()).getString() : safeStr(chosen.affixId());

        int cardTop = previewY + 4;
        int cardH = previewH - 22;
        int arrowW = 16;
        int halfW = (cw - 12 - arrowW) / 2;
        int leftCardX = cx + 4;
        int rightCardX = leftCardX + halfW + arrowW;

        // 左卡：当前数值
        ScreenChromeRenderer.drawBox(g, leftCardX, cardTop, halfW, cardH, 0xFF1A1E2E, curTier.argb(), 1);
        String currentLabel = tr("refine.current", tierLabel(curTier));
        ScreenChromeRenderer.drawScaledString(g, font, currentLabel, leftCardX + 4, cardTop + 3,
                fitScale(currentLabel, halfW - 8, 1f), curTier.argb(), false);
        g.drawString(font, ellipsize(curStr, halfW - 8), leftCardX + 4, cardTop + Math.max(13, cardH - 12),
                ScreenChromeRenderer.TEXT_SOFT, false);

        // 中间箭头
        ScreenChromeRenderer.drawScaledCentered(g, font, "→",
                leftCardX + halfW + arrowW * 0.5f, cardTop + cardH * 0.5f,
                1.2f, ScreenChromeRenderer.TEXT_GOLD, true);

        // 右卡：精炼后数值
        ScreenChromeRenderer.drawBox(g, rightCardX, cardTop, halfW, cardH, 0xFF211C30, nextTier.argb(), 1);
        String nextLabel = tr("refine.after", tierLabel(nextTier));
        ScreenChromeRenderer.drawScaledString(g, font, nextLabel, rightCardX + 4, cardTop + 3,
                fitScale(nextLabel, halfW - 8, 1f), nextTier.argb(), false);
        g.drawString(font, ellipsize(nextStr, halfW - 8), rightCardX + 4, cardTop + Math.max(13, cardH - 12),
                ScreenChromeRenderer.TEXT_WHITE, true);
        if (ScreenChromeRenderer.hit(mouseX, mouseY, cx, cardTop, cw, cardH)) {
            hoveredCustomTooltip = List.of(Component.literal(currentLabel + "  " + curStr),
                    Component.literal(nextLabel + "  " + nextStr));
        }

        // 底部材料行：月光之尘拥有量/需求量 + 金币
        int dustNeed = AffixRoller.refineDust(curTier);
        int coinNeed = AffixRoller.refineCoins(curTier);
        AffixMaterial dustMat = AffixMaterial.MOONLIGHT_DUST;
        int dustOwned = countMaterial(dustMat);
        boolean dustOk = dustOwned >= dustNeed;
        boolean isQueen = ChipClientState.isQueen();
        boolean coinLit = Coins.isButtonLit(coins, coinNeed, isQueen);
        boolean coinPay = Coins.canPay(coins, coinNeed, isQueen);

        int matRowY = previewY + previewH - 14;
        drawMaterialCost(g, dustMat, dustOwned, dustNeed, coinNeed, cx + 5, matRowY + 1, cw - 10,
                dustOk ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.TEXT_BAD,
                coinLit ? ScreenChromeRenderer.TEXT_GOLD : (coinPay ? 0xFFFFB259 : ScreenChromeRenderer.TEXT_BAD),
                ScreenChromeRenderer.hit(mouseX, mouseY, cx, matRowY - 2, cw, 15));

        // 主按钮左侧说明 + 右下「材料精炼 -X 金币」
        if (!dustOk) {
            drawActionHint(g, L, mouseX, mouseY, tr("cost.missing", dustMat.displayName()), ScreenChromeRenderer.TEXT_BAD);
        } else if (!coinPay) {
            drawActionHint(g, L, mouseX, mouseY, tr("cost.insufficient"), ScreenChromeRenderer.TEXT_BAD);
        } else if (!coinLit) {
            drawActionHint(g, L, mouseX, mouseY, tr("cost.overdraft"), 0xFFFFB259);
        } else {
            drawActionHint(g, L, mouseX, mouseY, tr("refine.guaranteed"), ScreenChromeRenderer.TEXT_CYAN);
        }
        ScreenChromeRenderer.drawPriceButton(g, font, priceLabel(L, tr("action.refine_affix"), coinNeed), coinNeed,
                L.btnX, L.btnY, L.btnW, L.btnH, mouseX, mouseY,
                !isActionLocked() && dustOk && coinLit, ScreenChromeRenderer.BtnStyle.PINK);
    }

    // ==================================================================
    // 胶囊 ③：筹码精炼（《美食大战老鼠》强化屋 1+3 槽位布局）
    // ==================================================================

    private record ChipRefineGeom(
            int coreX, int coreY, int coreSz,
            int[] feedX, int feedY, int feedSz,
            int checkX, int checkY, int checkW, int checkH,
            int dataTop, int dataBottom) {
    }

    private ChipRefineGeom computeChipRefineGeom(Layout L) {
        int pad = 6;
        int cx = L.midX + pad;
        int cw = L.midW - pad * 2;
        int top = L.midY + pad;
        int bottom = L.midY + L.midCardH - pad;
        int h = bottom - top;

        boolean spacious = h >= 176;
        int coreSz = spacious ? 42 : 32;
        int feedSz = spacious ? 34 : 26;
        int connH = spacious ? 12 : 8;
        int checkH = 16;

        int coreX = cx + (cw - coreSz) / 2;
        int coreY = top + (spacious ? 6 : 2);

        int feedGap = Mth.clamp((cw - feedSz * 3) / 4, 6, 18);
        int feedRowW = feedSz * 3 + feedGap * 2;
        int feedStartX = cx + (cw - feedRowW) / 2;
        int feedY = coreY + coreSz + connH;
        int[] feedX = {
                feedStartX,
                feedStartX + feedSz + feedGap,
                feedStartX + (feedSz + feedGap) * 2
        };

        int checkY = feedY + feedSz + (spacious ? 10 : 6);
        int checkW = Math.min(cw - 4, 176);
        int checkX = cx + (cw - checkW) / 2;

        int dataTop = checkY + checkH + (spacious ? 6 : 3);
        int dataBottom = bottom;
        return new ChipRefineGeom(coreX, coreY, coreSz, feedX, feedY, feedSz,
                checkX, checkY, checkW, checkH, dataTop, dataBottom);
    }

    private void renderRefineChipTab(GuiGraphics g, Layout L, int mouseX, int mouseY) {
        ChipRefineGeom G = computeChipRefineGeom(L);
        ChipDef coreDef = chipDefAt(chipCoreSlot);
        ItemStack coreStack = stackAt(chipCoreSlot);
        ChipRefineService.Preview preview = currentChipPreview();

        // 1) 核心主槽 ↔ 3 个副筹垫槽 强化屋能量连接线
        int midLineX = G.coreX + G.coreSz / 2;
        int busY = G.coreY + G.coreSz + (G.feedY - (G.coreY + G.coreSz)) / 2;
        int lineCol = coreDef != null ? 0xFF8C52FF : 0xFF3E445A;
        g.fill(midLineX - 1, G.coreY + G.coreSz, midLineX + 1, busY + 1, lineCol);
        int busLeft = G.feedX[0] + G.feedSz / 2;
        int busRight = G.feedX[2] + G.feedSz / 2;
        g.fill(busLeft, busY, busRight + 1, busY + 2, lineCol);
        for (int i = 0; i < 3; i++) {
            int fx = G.feedX[i] + G.feedSz / 2;
            int col = chipFeederSlots[i] >= 0 ? ScreenChromeRenderer.TEXT_GOLD : lineCol;
            g.fill(fx - 1, busY, fx + 1, G.feedY, col);
        }

        // 2) 上方居中：大核心主槽
        boolean coreHover = ScreenChromeRenderer.hit(mouseX, mouseY, G.coreX, G.coreY, G.coreSz, G.coreSz);
        int coreBg = coreDef != null ? 0xFF28203A : 0xFF171A26;
        int coreBorder = coreDef != null
                ? (coreHover ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.TEXT_GOLD)
                : (coreHover ? ScreenChromeRenderer.TEXT_SOFT : 0xFF5A6078);
        ScreenChromeRenderer.drawBox(g, G.coreX - 2, G.coreY - 2, G.coreSz + 4, G.coreSz + 4,
                coreBg, ScreenChromeRenderer.INK, 2);
        ScreenChromeRenderer.drawBorder(g, G.coreX, G.coreY, G.coreSz, G.coreSz, coreBorder, 2);

        if (coreDef != null && !coreStack.isEmpty()) {
            drawScaledItem(g, coreStack, G.coreX + G.coreSz * 0.5f, G.coreY + G.coreSz * 0.5f,
                    G.coreSz >= 40 ? 2.0f : 1.5f);
            if (coreHover) {
                hoveredTooltipStack = coreStack;
            }
            // 核心主槽右侧：星级升级箭头徽标（如 1★ → 2★ 或 3★ MAX）
            int curStar = Mth.clamp(coreDef.cost(), 1, 3);
            int badgeX = G.coreX + G.coreSz + 6;
            int badgeMaxW = (L.midX + L.midW - 6) - badgeX;
            if (badgeMaxW >= 34) {
                String starText = curStar >= 3 ? tr("chip.max_badge", curStar) : (curStar + "★ → " + (curStar + 1) + "★");
                int bw = Math.min(badgeMaxW, font.width(starText) + 10);
                int bh = 14;
                int by = G.coreY + (G.coreSz - bh) / 2;
                int bBg = curStar >= 3 ? 0xFF422820 : 0xFF2E2248;
                int bRim = curStar >= 3 ? ScreenChromeRenderer.TEXT_BAD : ScreenChromeRenderer.TEXT_GOLD;
                ScreenChromeRenderer.drawBox(g, badgeX, by, bw, bh, bBg, bRim, 1);
                ScreenChromeRenderer.drawScaledCentered(g, font, starText, badgeX + bw / 2f, by + bh / 2f,
                        fitScale(starText, bw - 4, 1f), bRim, true);
            }
            // 核心主槽左侧：筹码名 + 体系标
            int leftW = G.coreX - (L.midX + 12);
            if (leftW >= 36) {
                String cName = ellipsize(coreStack.getHoverName().getString(), leftW);
                g.drawString(font, cName, G.coreX - 6 - font.width(cName), G.coreY + 5,
                        ScreenChromeRenderer.TEXT_WHITE, true);
                ChipSystem sys = coreDef.system();
                String sysTxt = ellipsize(tr("system." + sys.configKey()), leftW);
                g.drawString(font, sysTxt, G.coreX - 6 - font.width(sysTxt), G.coreY + 17,
                        ScreenChromeRenderer.opaque(sys.color()), false);
            }
        } else {
            String coreLabel = tr("chip.core");
            ScreenChromeRenderer.drawScaledCentered(g, font, coreLabel,
                    G.coreX + G.coreSz * 0.5f, G.coreY + G.coreSz * 0.5f,
                    fitScale(coreLabel, G.coreSz - 4, 0.95f), ScreenChromeRenderer.TEXT_MUTED, false);
        }

        // 3) 中部横排：3 个副筹垫槽（+ 号与「消耗」标语）
        for (int i = 0; i < 3; i++) {
            int fx = G.feedX[i];
            int fy = G.feedY;
            int fz = G.feedSz;
            int invSlot = chipFeederSlots[i];
            ItemStack fStack = stackAt(invSlot);
            ChipDef fDef = chipDefAt(invSlot);
            boolean fHover = ScreenChromeRenderer.hit(mouseX, mouseY, fx, fy, fz, fz);

            int fBg = fDef != null ? 0xFF241B35 : 0xFF161824;
            int fBorder = fDef != null
                    ? (fHover ? ScreenChromeRenderer.LIME : 0xFFC066FF)
                    : (fHover ? ScreenChromeRenderer.TEXT_SOFT : 0xFF474D66);
            ScreenChromeRenderer.drawBox(g, fx, fy, fz, fz, fBg, fBorder, 1);

            if (fDef != null && !fStack.isEmpty()) {
                drawScaledItem(g, fStack, fx + fz * 0.5f, fy + fz * 0.44f, fz >= 32 ? 1.25f : 1.0f);
                // 左上星级角标
                ScreenChromeRenderer.drawScaledString(g, font, fDef.cost() + "★",
                        fx + 2, fy + 2, 0.78f, ScreenChromeRenderer.TEXT_GOLD, true);
                if (fHover) {
                    hoveredTooltipStack = fStack;
                }
            } else {
                ScreenChromeRenderer.drawScaledCentered(g, font, "+",
                        fx + fz * 0.5f, fy + fz * 0.40f, 1.2f, 0xFF6E7590, false);
            }

            // 槽底「消耗」标语条
            int tagH = 8;
            int tagY = fy + fz - tagH - 1;
            g.fill(fx + 1, tagY, fx + fz - 1, fy + fz - 1, fDef != null ? 0xCC5A192A : 0xAA10121A);
            String feedLabel = tr("chip.consume");
            ScreenChromeRenderer.drawScaledCentered(g, font, feedLabel,
                    fx + fz * 0.5f, tagY + tagH * 0.5f, fitScale(feedLabel, fz - 3, 0.75f),
                    fDef != null ? 0xFFFF9EA8 : ScreenChromeRenderer.TEXT_MUTED, false);
        }

        // 4) 辅助行：保险金勾选框
        boolean checkHover = ScreenChromeRenderer.hit(mouseX, mouseY, G.checkX, G.checkY, G.checkW, G.checkH);
        int cbBg = checkHover ? 0xFF24293D : 0xFF171A27;
        ScreenChromeRenderer.drawBox(g, G.checkX, G.checkY, G.checkW, G.checkH, cbBg,
                chipInsured ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.INNER_LINE, 1);
        int boxSz = 10;
        int bx = G.checkX + 4;
        int by = G.checkY + (G.checkH - boxSz) / 2;
        ScreenChromeRenderer.drawBox(g, bx, by, boxSz, boxSz,
                chipInsured ? ScreenChromeRenderer.LIME : 0xFF10121A, ScreenChromeRenderer.INK, 1);
        if (chipInsured) {
            // 像素勾号
            g.fill(bx + 2, by + 5, bx + 4, by + 7, ScreenChromeRenderer.LIME_TEXT);
            g.fill(bx + 4, by + 6, bx + 5, by + 8, ScreenChromeRenderer.LIME_TEXT);
            g.fill(bx + 5, by + 4, bx + 7, by + 6, ScreenChromeRenderer.LIME_TEXT);
            g.fill(bx + 7, by + 2, bx + 8, by + 4, ScreenChromeRenderer.LIME_TEXT);
        }
        int insureCost = preview == null ? 0 : Math.max(0, preview.insureCoins());
        String insureLabel = insureCost > 0
                ? tr("chip.insure_cost", insureCost) : tr("chip.insure");
        if (checkHover) {
            hoveredCustomTooltip = List.of(Component.literal(insureLabel), message("chip.insure_hint"));
        }
        ScreenChromeRenderer.drawScaledString(g, font, insureLabel, bx + boxSz + 5,
                G.checkY + (G.checkH - 8) / 2,
                fitScale(insureLabel, G.checkW - 22, 1f),
                chipInsured ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.TEXT_SOFT, false);

        // 5) 醒目数据区：居中大字实时跳动「总升星成功率 XX%」+ 细分概率
        int dataH = Math.max(24, G.dataBottom - G.dataTop);
        int dataX = L.midX + 6;
        int dataW = L.midW - 12;
        ScreenChromeRenderer.drawBox(g, dataX, G.dataTop, dataW, dataH, 0xFF121521, 0xFF393E54, 1);

        if (coreDef == null) {
            String tip = tr("chip.select");
            ScreenChromeRenderer.drawScaledCentered(g, font, tip,
                    dataX + dataW * 0.5f, G.dataTop + dataH * 0.5f,
                    fitScale(tip, dataW - 8, 1f), ScreenChromeRenderer.TEXT_MUTED, false);
        } else if (coreDef.cost() >= 3) {
            String maxMsg = tr("chip.max", 3);
            ScreenChromeRenderer.drawScaledCentered(g, font, maxMsg,
                    dataX + dataW * 0.5f, G.dataTop + dataH * 0.5f,
                    fitScale(maxMsg, dataW - 8, 1.05f), ScreenChromeRenderer.TEXT_GOLD, true);
        } else if (preview == null || !preview.valid()) {
            String clipped = ellipsize(tr("chip.invalid"), dataW - 8);
            g.drawString(font, clipped, dataX + (dataW - font.width(clipped)) / 2,
                    G.dataTop + (dataH - 8) / 2, ScreenChromeRenderer.TEXT_GOLD, true);
        } else {
            int totalSuccess = Mth.clamp(preview.sameSysPct() + preview.diffSysPct(), 0, 100);
            int totalFail = Math.max(0, preview.failSamePct() + preview.failDiffPct());
            if (totalSuccess != lastTotalSuccessPct) {
                lastTotalSuccessPct = totalSuccess;
                ratePulseStartNs = System.nanoTime();
            }
            float pulseScale = 1.0f;
            if (ratePulseStartNs != 0L) {
                long dt = System.nanoTime() - ratePulseStartNs;
                if (dt >= 0L && dt < RATE_PULSE_NS) {
                    float t = (float) dt / RATE_PULSE_NS;
                    pulseScale = 1.0f + 0.24f * Mth.sin(t * (float) Math.PI) * (1f - t * 0.4f);
                }
            }

            int rateCol = totalSuccess >= 75 ? ScreenChromeRenderer.LIME
                    : (totalSuccess >= 40 ? ScreenChromeRenderer.YELLOW_HI : 0xFFFF7A59);
            String bigText = tr("chip.success", totalSuccess);
            float baseScale = dataW >= 210 && dataH >= 34 ? 1.32f : 1.10f;
            ScreenChromeRenderer.drawScaledCentered(g, font, bigText,
                    dataX + dataW * 0.5f, G.dataTop + Math.max(10, dataH * 0.34f),
                    fitScale(bigText, dataW - 8, baseScale * pulseScale), rateCol, true);

            String detailFull = tr("chip.rates", preview.sameSysPct(), preview.diffSysPct(), totalFail);
            if (chipInsured) {
                detailFull = tr("chip.insured_rates", detailFull);
            }
            String subText = font.width(detailFull) <= dataW - 8 ? detailFull
                    : tr("chip.rates_short", preview.sameSysPct(), preview.diffSysPct(), totalFail);
            if (ScreenChromeRenderer.hit(mouseX, mouseY, dataX, G.dataTop, dataW, dataH)) {
                hoveredCustomTooltip = List.of(Component.literal(bigText), Component.literal(detailFull));
            }
            int subY = G.dataTop + Math.max(19, dataH - 11);
            ScreenChromeRenderer.drawScaledCentered(g, font, subText,
                    dataX + dataW * 0.5f, subY, fitScale(subText, dataW - 8, 0.92f),
                    ScreenChromeRenderer.TEXT_SOFT, false);
        }

        // 6) 底部主按钮：「开始精炼 -X 金币」
        int totalCost = preview == null ? 0
                : Math.max(0, preview.baseCoins() + (chipInsured ? preview.insureCoins() : 0));
        boolean bizRefine = coreDef != null && coreDef.cost() < 3 && preview != null && preview.valid();
        boolean isQueen = ChipClientState.isQueen();
        boolean coinLit = Coins.isButtonLit(coins, totalCost, isQueen);
        boolean coinPay = Coins.canPay(coins, totalCost, isQueen);
        boolean btnLit = !isActionLocked() && bizRefine && coinLit;

        if (coreDef != null && coreDef.cost() >= 3) {
            drawActionHint(g, L, mouseX, mouseY, tr("chip.max", 3), ScreenChromeRenderer.TEXT_MUTED);
        } else if (bizRefine && !coinPay) {
            drawActionHint(g, L, mouseX, mouseY, tr("cost.insufficient"), ScreenChromeRenderer.TEXT_BAD);
        } else if (bizRefine && !coinLit) {
            drawActionHint(g, L, mouseX, mouseY, tr("cost.overdraft"), 0xFFFFB259);
        } else {
            drawActionHint(g, L, mouseX, mouseY, tr("chip.remove"), ScreenChromeRenderer.TEXT_MUTED);
        }

        if (preview != null && preview.valid()) {
            ScreenChromeRenderer.drawPriceButton(g, font, priceLabel(L, tr("action.refine_chip"), totalCost), totalCost,
                    L.btnX, L.btnY, L.btnW, L.btnH, mouseX, mouseY, btnLit, ScreenChromeRenderer.BtnStyle.PINK);
        } else {
            ScreenChromeRenderer.drawButton(g, font, tr("action.refine_chip"),
                    L.btnX, L.btnY, L.btnW, L.btnH, mouseX, mouseY, false, ScreenChromeRenderer.BtnStyle.PINK);
        }
    }

    // ==================================================================
    // 鼠标与键盘交互
    // ==================================================================

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (ShopIntro.active(this)) {
            return true;
        }
        validateSelections();
        Layout L = computeLayout();

        // 1) 材料选择浮层优先截获点击（仅全功能模式启用）
        if (!isSingleMode() && activeTab == TAB_FORGE && materialPopupOpen) {
            if (handleMaterialPopupClick(L, mouseX, mouseY, button)) {
                return true;
            }
            // 点在浮层外直接收起
            materialPopupOpen = false;
            UiSound.click();
            return true;
        }

        // 2) 左侧 3 个胶囊页签点击（单模式隐藏，不响应点击）
        if (!isSingleMode() && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            for (int i = 0; i < TAB_LABELS.length; i++) {
                boolean active = (i == activeTab);
                int tx = L.tabX + (active ? L.tabActiveShift : 0);
                int ty = L.tabY0 + i * (L.tabH + L.tabGap);
                if (ScreenChromeRenderer.hit(mouseX, mouseY, tx, ty, L.tabW, L.tabH)) {
                    switchTab(i, true);
                    return true;
                }
            }
        }

        // 3) 右栏筛选切换与拖拽起点
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            if (activeTab == TAB_FORGE) {
                int hdrX = L.boardInnerX + 4;
                int hdrY = L.boardInnerY + 3;
                int hdrW = L.boardInnerW - 8;
                int gap = 3;
                int fw = (hdrW - gap * 2) / 3;
                int fh = L.bagHdrH - 4;
                for (int f = 0; f < FILTER_LABELS.length; f++) {
                    int fx = hdrX + f * (fw + gap);
                    if (ScreenChromeRenderer.hit(mouseX, mouseY, fx, hdrY, fw, fh)) {
                        if (forgeFilter != f) {
                            forgeFilter = f;
                            bagScrollY = 0.0;
                            UiSound.click();
                        }
                        return true;
                    }
                }
            }
            if (ScreenChromeRenderer.hit(mouseX, mouseY, L.gridX, L.gridY, L.gridW, L.gridH)) {
                draggingBag = true;
                movedBagDrag = false;
                bagDragStartY = mouseY;
                bagDragStartScroll = bagScrollY;
                return true;
            }
        }

        // 4) 中栏页签交互
        if (activeTab == TAB_FORGE) {
            if (handleForgeClick(L, mouseX, mouseY, button)) {
                return true;
            }
        } else if (activeTab == TAB_REFINE_AFFIX) {
            if (handleRefineAffixClick(L, mouseX, mouseY, button)) {
                return true;
            }
        } else {
            if (handleRefineChipClick(L, mouseX, mouseY, button)) {
                return true;
            }
        }

        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (draggingBag && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            double dy = mouseY - bagDragStartY;
            if (Math.abs(dy) >= DRAG_THRESHOLD) {
                movedBagDrag = true;
            }
            bagScrollY = Mth.clamp(bagDragStartScroll - dy, 0.0, bagMaxScrollY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (draggingBag && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            boolean wasDrag = movedBagDrag;
            draggingBag = false;
            movedBagDrag = false;
            if (!wasDrag) {
                Layout L = computeLayout();
                handleBagCardClick(L, mouseX, mouseY);
            }
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        Layout L = computeLayout();
        if (!isSingleMode() && activeTab == TAB_FORGE && materialPopupOpen) {
            int[] rect = materialPopupRect(L);
            if (ScreenChromeRenderer.hit(mouseX, mouseY, rect[0], rect[1], rect[2], rect[3])) {
                int contentH = (1 + AffixMaterial.values().length) * 22;
                double maxScroll = Math.max(0.0, contentH - (rect[3] - 8));
                materialPopupScroll = Mth.clamp(materialPopupScroll - scrollY * 18.0, 0.0, maxScroll);
                return true;
            }
        }
        if (ScreenChromeRenderer.hit(mouseX, mouseY, L.rightX, L.rightY, L.rightW, L.rightH)) {
            bagScrollY = Mth.clamp(bagScrollY - scrollY * 22.0, 0.0, bagMaxScrollY);
            return true;
        }
        if (ScreenChromeRenderer.hit(mouseX, mouseY, L.midX, L.midY, L.midW, L.midCardH)) {
            if (activeTab == TAB_FORGE && forgeListMaxScrollY > 0.5) {
                forgeListScrollY = Mth.clamp(forgeListScrollY - scrollY * 18.0, 0.0, forgeListMaxScrollY);
                return true;
            }
            if (activeTab == TAB_REFINE_AFFIX && refineListMaxScrollY > 0.5) {
                refineListScrollY = Mth.clamp(refineListScrollY - scrollY * 18.0, 0.0, refineListMaxScrollY);
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE
                || (this.minecraft != null && this.minecraft.options.keyInventory.matches(keyCode, scanCode))) {
            if (!isSingleMode() && activeTab == TAB_FORGE && materialPopupOpen) {
                materialPopupOpen = false;
                UiSound.click();
                return true;
            }
            UiSound.cancel();
            onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void handleBagCardClick(Layout L, double mouseX, double mouseY) {
        if (!ScreenChromeRenderer.hit(mouseX, mouseY, L.gridX, L.gridY, L.gridW, L.gridH)) {
            return;
        }
        List<Integer> bagSlots = scanBagSlotsForCurrentTab();
        int scrollPx = (int) Math.round(bagScrollY);
        for (int idx = 0; idx < bagSlots.size(); idx++) {
            int col = idx % L.gridCols;
            int row = idx / L.gridCols;
            int cx = L.gridX + col * (L.cellW + L.cellGap);
            int cy = L.gridY + row * (L.cellH + L.cellGap) - scrollPx;
            if (!ScreenChromeRenderer.hit(mouseX, mouseY, cx, cy, L.cellW, L.cellH)) {
                continue;
            }
            int invSlot = bagSlots.get(idx);
            if (activeTab == TAB_FORGE) {
                if (forgeTargetSlot != invSlot) {
                    forgeTargetSlot = invSlot;
                    forgeListScrollY = 0.0;
                }
                UiSound.click();
            } else if (activeTab == TAB_REFINE_AFFIX) {
                if (refineAffixSlot != invSlot) {
                    refineAffixSlot = invSlot;
                    refineListScrollY = 0.0;
                }
                AffixComponent comp = AffixComponent.of(stackAt(invSlot));
                List<AffixEntry> list = comp == null || comp.entries() == null ? List.of() : comp.entries();
                refineEntryIndex = firstRefinableIndex(list);
                UiSound.click();
            } else {
                // 胶囊③ 筹码精炼：已入槽格禁用防重复选；核心槽为空优先填主槽，主槽已满依次填 3 个副槽
                if (bagSlotRole(invSlot) > 0) {
                    UiSound.cancel();
                    return;
                }
                if (chipCoreSlot < 0) {
                    chipCoreSlot = invSlot;
                    UiSound.confirm();
                } else {
                    boolean placed = false;
                    for (int f = 0; f < 3; f++) {
                        if (chipFeederSlots[f] < 0) {
                            chipFeederSlots[f] = invSlot;
                            placed = true;
                            UiSound.confirm();
                            break;
                        }
                    }
                    if (!placed) {
                        UiSound.cancel();
                    }
                }
            }
            return;
        }
    }

    private boolean handleMaterialPopupClick(Layout L, double mouseX, double mouseY, int button) {
        int[] rect = materialPopupRect(L);
        int px = rect[0], py = rect[1], pw = rect[2], ph = rect[3];
        if (!ScreenChromeRenderer.hit(mouseX, mouseY, px, py, pw, ph)) {
            return false;
        }
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return true;
        }
        int innerX = px + 4;
        int innerY = py + 4;
        int innerW = pw - 12;
        int innerH = ph - 8;
        if (!ScreenChromeRenderer.hit(mouseX, mouseY, innerX, innerY, innerW, innerH)) {
            return true;
        }
        AffixMaterial[] mats = AffixMaterial.values();
        int rowH = 22;
        int row = (int) ((mouseY - innerY + materialPopupScroll) / rowH);
        if (row == 0) {
            selectedMaterialId = "";
            materialPopupOpen = false;
            UiSound.click();
            return true;
        }
        if (row >= 1 && row <= mats.length) {
            AffixMaterial mat = mats[row - 1];
            if (mat != null && countMaterial(mat) > 0) {
                selectedMaterialId = mat.id();
                materialPopupOpen = false;
                UiSound.confirm();
            } else {
                UiSound.cancel();
            }
            return true;
        }
        return true;
    }

    private boolean handleForgeClick(Layout L, double mouseX, double mouseY, int button) {
        ItemStack target = stackAt(forgeTargetSlot);
        if (target.isEmpty() || !InherentAffixes.isEligibleForAffix(target)) {
            return false;
        }
        AffixComponent comp = AffixComponent.of(target);
        int maxSlots = comp == null ? 0 : comp.maxSlots();
        List<AffixEntry> entries = comp == null || comp.entries() == null ? List.of() : comp.entries();
        boolean hasEmpty = comp != null && comp.hasEmptySlot();
        boolean showUnlock = !isSingleMode() && comp != null && comp.canUnlockSlot();

        int pad = 7;
        int cx = L.midX + pad;
        int cy = L.midY + pad;
        int cw = L.midW - pad * 2;
        int bottomY = L.midY + L.midCardH - pad;
        int iconBox = L.midCardH >= 175 ? 38 : 34;
        int infoX = cx + iconBox + 7;
        int infoW = Math.max(60, cw - iconBox - 7);
        int matY = cy + 13;
        int matH = Math.max(19, iconBox - 13);

        // 1) 倾向材料选择器（仅全功能模式启用，单模式隐藏）
        if (!isSingleMode() && ScreenChromeRenderer.hit(mouseX, mouseY, infoX, matY, infoW, matH)) {
            if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
                cycleOwnedMaterial();
                UiSound.click();
            } else if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                materialPopupOpen = !materialPopupOpen;
                materialPopupScroll = 0.0;
                UiSound.click();
            }
            return true;
        }

        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return false;
        }

        // 2) 开启新词条槽（仅全功能模式启用，书店/重铸台隐藏）
        int unlockH = showUnlock ? (L.midCardH >= 175 ? 22 : 19) : 0;
        int unlockY = bottomY - unlockH;
        if (showUnlock && ScreenChromeRenderer.hit(mouseX, mouseY, cx, unlockY, cw, unlockH)) {
            int shadowNeed = AffixRoller.unlockShadows(maxSlots);
            int unlockCoins = AffixRoller.unlockCoins(maxSlots);
            if (countMaterial(AffixMaterial.SHADOW_CORE) < shadowNeed
                    || !Coins.canPay(coins, unlockCoins, ChipClientState.isQueen())) {
                UiSound.cancel();
                return true;
            }
            UiSound.click();
            sendAction(new AffixWorkshopActionPayload(
                    AffixWorkshopActionPayload.OP_UNLOCK_SLOT,
                    forgeTargetSlot, "", -1, List.of(), false));
            return true;
        }

        // 统计非五行已锁与可刷新条数
        int lockedNonWuxing = 0;
        int rerollableCount = 0;
        for (AffixEntry e : entries) {
            if (e == null || isWuxingEntry(e)) {
                continue;
            }
            if (e.locked()) {
                lockedNonWuxing++;
            } else {
                rerollableCount++;
            }
        }

        // 3) 词条锁定切换按钮（书店模式隐藏；五行永久词条不发锁定包）
        if (!isBookstore()) {
            int listTop = cy + iconBox + 6;
            int listBottom = showUnlock ? unlockY - 5 : bottomY;
            int listH = Math.max(36, listBottom - listTop);
            int slotCount = Math.max(1, maxSlots);
            int gap = 3;
            int rowH = Mth.clamp((listH - gap * (Math.min(slotCount, 3) - 1)) / Math.min(slotCount, 3), 18, 26);
            int contentH = slotCount * rowH + Math.max(0, slotCount - 1) * gap;
            forgeListMaxScrollY = Math.max(0.0, contentH - listH);
            forgeListScrollY = Mth.clamp(forgeListScrollY, 0.0, forgeListMaxScrollY);
            int rowW = forgeListMaxScrollY > 0.5 ? cw - 6 : cw;
            int scrollPx = (int) Math.round(forgeListScrollY);
            int lockW = rowW >= 184 ? 34 : 24;
            int lockH = Math.min(rowH - 4, 16);
            int lockX = cx + rowW - lockW - 3;

            if (ScreenChromeRenderer.hit(mouseX, mouseY, cx, listTop, rowW, listH)) {
                for (int i = 0; i < Math.min(maxSlots, entries.size()); i++) {
                    AffixEntry entry = entries.get(i);
                    if (entry == null || isWuxingEntry(entry)) {
                        continue;
                    }
                    int ry = listTop + i * (rowH + gap) - scrollPx;
                    int lockY = ry + (rowH - lockH) / 2;
                    if (ScreenChromeRenderer.hit(mouseX, mouseY, lockX, lockY, lockW, lockH)) {
                        if (!entry.locked() && lockedNonWuxing >= 2) {
                            this.bannerMessage = tr("forge.lock_limit");
                            this.bannerOk = false;
                            this.bannerSuccess = false;
                            this.bannerStartNs = System.nanoTime();
                            UiSound.cancel();
                            return true;
                        }
                        UiSound.click();
                        sendAction(new AffixWorkshopActionPayload(
                                AffixWorkshopActionPayload.OP_TOGGLE_LOCK,
                                forgeTargetSlot, "", i, List.of(), false));
                        return true;
                    }
                }
            }
        }

        // 4) 主按钮：按模式严格分流（书店仅附加 / 重铸台仅刷新 / 全功能自动切换）
        if (ScreenChromeRenderer.hit(mouseX, mouseY, L.btnX, L.btnY, L.btnW, L.btnH)) {
            boolean isQueen = ChipClientState.isQueen();
            if (isBookstore()) {
                int cost = AffixRoller.attachCost();
                if (!hasEmpty || !Coins.canPay(coins, cost, isQueen)) {
                    UiSound.cancel();
                    return true;
                }
                if (!isActionLocked()) {
                    UiSound.play(Holder.direct(SoundEvents.ENCHANTMENT_TABLE_USE), 1.0f);
                }
                sendAction(new AffixWorkshopActionPayload(
                        AffixWorkshopActionPayload.OP_ATTACH,
                        forgeTargetSlot, "", -1, List.of(), false));
                return true;
            }
            if (isReforge()) {
                int cost = comp == null ? 0 : AffixRoller.rerollCost(comp);
                if (entries.isEmpty() || rerollableCount <= 0 || !Coins.canPay(coins, cost, isQueen)) {
                    UiSound.cancel();
                    return true;
                }
                if (!isActionLocked()) {
                    UiSound.play(Holder.direct(SoundEvents.ANVIL_USE), 1.0f);
                }
                sendAction(new AffixWorkshopActionPayload(
                        AffixWorkshopActionPayload.OP_REROLL,
                        forgeTargetSlot, "", -1, List.of(), false));
                return true;
            }

            int cost = hasEmpty ? AffixRoller.attachCost() : (comp == null ? 0 : AffixRoller.rerollCost(comp));
            boolean allLocked = !hasEmpty && !entries.isEmpty() && rerollableCount <= 0;
            if (allLocked || !Coins.canPay(coins, cost, isQueen)) {
                UiSound.cancel();
                return true;
            }
            UiSound.click();
            int op = hasEmpty ? AffixWorkshopActionPayload.OP_ATTACH : AffixWorkshopActionPayload.OP_REROLL;
            sendAction(new AffixWorkshopActionPayload(
                    op, forgeTargetSlot, selectedMaterialId, -1, List.of(), false));
            return true;
        }
        return false;
    }

    private void cycleOwnedMaterial() {
        List<String> ownedIds = new ArrayList<>();
        ownedIds.add("");
        for (AffixMaterial m : AffixMaterial.values()) {
            if (m != null && countMaterial(m) > 0) {
                ownedIds.add(m.id());
            }
        }
        int cur = ownedIds.indexOf(selectedMaterialId);
        int next = (cur + 1) % ownedIds.size();
        selectedMaterialId = ownedIds.get(next);
    }

    private boolean handleRefineAffixClick(Layout L, double mouseX, double mouseY, int button) {
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return false;
        }
        ItemStack target = stackAt(refineAffixSlot);
        if (!hasRefinableAffix(target)) {
            return false;
        }
        AffixComponent comp = AffixComponent.of(target);
        List<AffixEntry> entries = comp == null || comp.entries() == null ? List.of() : comp.entries();

        int pad = 7;
        int cx = L.midX + pad;
        int cy = L.midY + pad;
        int cw = L.midW - pad * 2;
        int bottomY = L.midY + L.midCardH - pad;
        int hdrBox = 24;
        int previewH = L.midCardH >= 180 ? 64 : 52;
        int previewY = bottomY - previewH;
        int listTop = cy + hdrBox + 5;
        int listH = Math.max(24, previewY - 5 - listTop);
        int count = Math.max(1, entries.size());
        int gap = 3;
        int rowH = Mth.clamp((listH - gap * (Math.min(count, 3) - 1)) / Math.min(count, 3), 16, 22);
        int contentH = count * rowH + Math.max(0, count - 1) * gap;
        refineListMaxScrollY = Math.max(0.0, contentH - listH);
        refineListScrollY = Mth.clamp(refineListScrollY, 0.0, refineListMaxScrollY);
        int rowW = refineListMaxScrollY > 0.5 ? cw - 6 : cw;
        int scrollPx = (int) Math.round(refineListScrollY);

        if (ScreenChromeRenderer.hit(mouseX, mouseY, cx, listTop, rowW, listH)) {
            for (int i = 0; i < entries.size(); i++) {
                int ry = listTop + i * (rowH + gap) - scrollPx;
                if (ScreenChromeRenderer.hit(mouseX, mouseY, cx, ry, rowW, rowH)) {
                    AffixEntry e = entries.get(i);
                    if (e != null && e.tier() != null && e.tier().next() != null) {
                        refineEntryIndex = i;
                        UiSound.click();
                    } else {
                        UiSound.cancel();
                    }
                    return true;
                }
            }
        }

        if (ScreenChromeRenderer.hit(mouseX, mouseY, L.btnX, L.btnY, L.btnW, L.btnH)) {
            if (refineEntryIndex < 0 || refineEntryIndex >= entries.size()) {
                UiSound.cancel();
                return true;
            }
            AffixEntry chosen = entries.get(refineEntryIndex);
            if (chosen == null || chosen.tier() == null || chosen.tier().next() == null) {
                UiSound.cancel();
                return true;
            }
            int dustNeed = AffixRoller.refineDust(chosen.tier());
            int coinNeed = AffixRoller.refineCoins(chosen.tier());
            if (countMaterial(AffixMaterial.MOONLIGHT_DUST) < dustNeed
                    || !Coins.canPay(coins, coinNeed, ChipClientState.isQueen())) {
                UiSound.cancel();
                return true;
            }
            UiSound.click();
            sendAction(new AffixWorkshopActionPayload(
                    AffixWorkshopActionPayload.OP_REFINE_AFFIX,
                    refineAffixSlot, "", refineEntryIndex, List.of(), false));
            return true;
        }
        return false;
    }

    private boolean handleRefineChipClick(Layout L, double mouseX, double mouseY, int button) {
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return false;
        }
        ChipRefineGeom G = computeChipRefineGeom(L);

        // 1) 点击核心主槽：取回
        if (chipCoreSlot >= 0 && ScreenChromeRenderer.hit(mouseX, mouseY, G.coreX, G.coreY, G.coreSz, G.coreSz)) {
            chipCoreSlot = -1;
            lastTotalSuccessPct = -1;
            UiSound.cancel();
            return true;
        }

        // 2) 点击 3 个副筹垫槽：取回对应槽位
        for (int i = 0; i < 3; i++) {
            if (chipFeederSlots[i] >= 0
                    && ScreenChromeRenderer.hit(mouseX, mouseY, G.feedX[i], G.feedY, G.feedSz, G.feedSz)) {
                chipFeederSlots[i] = -1;
                UiSound.cancel();
                return true;
            }
        }

        // 3) 保险金勾选框
        if (ScreenChromeRenderer.hit(mouseX, mouseY, G.checkX, G.checkY, G.checkW, G.checkH)) {
            chipInsured = !chipInsured;
            UiSound.click();
            return true;
        }

        // 4) 主按钮：「开始精炼」
        if (ScreenChromeRenderer.hit(mouseX, mouseY, L.btnX, L.btnY, L.btnW, L.btnH)) {
            ChipDef coreDef = chipDefAt(chipCoreSlot);
            ChipRefineService.Preview preview = currentChipPreview();
            if (coreDef == null || coreDef.cost() >= 3 || preview == null || !preview.valid()) {
                UiSound.cancel();
                return true;
            }
            int totalCost = Math.max(0, preview.baseCoins() + (chipInsured ? preview.insureCoins() : 0));
            if (!Coins.canPay(coins, totalCost, ChipClientState.isQueen())) {
                UiSound.cancel();
                return true;
            }
            UiSound.click();
            sendAction(new AffixWorkshopActionPayload(
                    AffixWorkshopActionPayload.OP_REFINE_CHIP,
                    chipCoreSlot, "", -1, activeFeederSlotList(), chipInsured));
            return true;
        }
        return false;
    }

    // ==================================================================
    // 像素绘图辅助工具
    // ==================================================================

    private float fitScale(String text, int maxWidth, float scale) {
        return Math.min(scale, Math.max(1, maxWidth) / (float) Math.max(1, font.width(text)));
    }

    private String priceLabel(Layout L, String label, int cost) {
        // drawPriceButton 还会绘制金额、3px 间距和 10px 金币图标。
        return ellipsize(label, L.btnW - 21 - font.width(" -" + cost));
    }

    private void drawActionHint(GuiGraphics g, Layout L, int mouseX, int mouseY, String hint, int color) {
        int space = L.btnX - 6 - L.midX;
        if (space >= 44) {
            g.drawString(font, ellipsize(hint, space), L.midX + 2, L.btnY + (L.btnH - 8) / 2, color, true);
        }
        if (!materialPopupOpen && ScreenChromeRenderer.hit(mouseX, mouseY, L.midX, L.btnY, L.midW, L.btnH)) {
            hoveredCustomTooltip = List.of(Component.literal(hint));
        }
    }

    private void drawEmptyCenterHint(GuiGraphics g, int x, int y, int w, int h, String line1, String line2) {
        var titleLines = font.split(Component.literal(line1), w - 16);
        var hintLines = font.split(Component.literal(line2), w - 16);
        int top = y + (h - (titleLines.size() + hintLines.size()) * font.lineHeight - 4) / 2;
        for (var line : titleLines) {
            g.drawString(font, line, x + (w - font.width(line)) / 2, top, ScreenChromeRenderer.TEXT_GOLD, true);
            top += font.lineHeight;
        }
        top += 4;
        for (var line : hintLines) {
            g.drawString(font, line, x + (w - font.width(line)) / 2, top, ScreenChromeRenderer.TEXT_MUTED, false);
            top += font.lineHeight;
        }
    }

    /** 缩放绘制物品图标（中心锚点），避免大槽图标发虚或错位。 */
    private static void drawScaledItem(GuiGraphics g, ItemStack stack, float cx, float cy, float scale) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        PoseStack ps = g.pose();
        ps.pushPose();
        ps.translate(cx - 8f * scale, cy - 8f * scale, 0f);
        ps.scale(scale, scale, 1f);
        g.renderItem(stack, 0, 0);
        ps.popPose();
    }

    /** 7×8 像素手绘锁头图标（规避 MC 字体缺失 emoji 方框）。 */
    private static void drawPixelLockIcon(GuiGraphics g, int x, int y, boolean locked) {
        int shackleCol = locked ? ScreenChromeRenderer.TEXT_GOLD : ScreenChromeRenderer.TEXT_MUTED;
        int bodyCol = locked ? 0xFFF5C02E : 0xFF8C94A8;
        int holeCol = 0xFF1A1C26;
        // 锁梁
        g.fill(x + 2, y, x + 5, y + 1, shackleCol);
        g.fill(x + 1, y + 1, x + 2, y + 4, shackleCol);
        if (locked) {
            g.fill(x + 5, y + 1, x + 6, y + 4, shackleCol);
        } else {
            g.fill(x + 5, y + 1, x + 6, y + 2, shackleCol);
        }
        // 锁体
        g.fill(x, y + 4, x + 7, y + 8, bodyCol);
        g.fill(x + 3, y + 5, x + 4, y + 7, holeCol);
    }

    private String ellipsize(String text, int maxWidth) {
        if (text == null || text.isEmpty() || maxWidth <= 6) {
            return "";
        }
        if (font.width(text) <= maxWidth) {
            return text;
        }
        String ellipsis = "…";
        int ew = font.width(ellipsis);
        if (maxWidth <= ew) {
            return ellipsis;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (font.width(sb.toString() + ch) + ew > maxWidth) {
                break;
            }
            sb.append(ch);
        }
        return sb.append(ellipsis).toString();
    }

    private static String safeStr(@Nullable String s) {
        return s == null ? "" : s;
    }
}
