package com.besson.dice_game.client.card;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.annotation.Nullable;

import org.lwjgl.glfw.GLFW;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.api.card.CardKind;
import com.besson.dice_game.card.CardCraftRecipes;
import com.besson.dice_game.card.CardCraftService;
import com.besson.dice_game.card.CardDef;
import com.besson.dice_game.card.CardDefs;
import com.besson.dice_game.client.UiSound;
import com.besson.dice_game.client.UiTakeover;
import com.besson.dice_game.client.chip.ChipClientState;
import com.besson.dice_game.client.render.CoinAmountRenderer;
import com.besson.dice_game.client.render.ScreenChromeRenderer;
import com.besson.dice_game.client.shop.ShopIntro;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.net.CardCraftOpenPayload;
import com.besson.dice_game.net.CardCraftResultPayload;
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
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.registries.DeferredItem;

/**
 * 合成屋 · 卡片制作界面。
 *
 * <p>严格沿用本模组暗色棋盘格像素风视觉规范（{@link ScreenChromeRenderer} 棋盘格底板、
 * 纯黑附着像素描边、顶部居中粉红标题牌、亮黄激活页签、暗色凹槽工作台与像素按钮）：</p>
 * <ul>
 *   <li>左半区：最左侧贴边竖排激活「卡片制作」页签 + 中央暗色制作工作台（上方横向 3 个材料槽：
 *       白卡 / 滤镜材料 / 对应物品；正下方居中金框成品配方槽；紧贴成品槽下方的紧凑「制作」按钮；
 *       左下角「需金币：1」消耗展示与底部状态提示条）；</li>
 *   <li>右半区：合并单大暗色凹槽框 + 中部水平分割线严格 1:1 划分（上区 3 分类配方图鉴网格；
 *       下区「材料」栏仅展示背包已持有配方原料）。</li>
 * </ul>
 */
public final class CardCraftScreen extends Screen {

    private static final int FILTER_ALL = 0;
    private static final int FILTER_BATTLE = 1;
    private static final int FILTER_EFFECT = 2;
    private static final String[] FILTER_LABELS = {
            "gui.dice_game.card_craft.all", "gui.dice_game.card_craft.battle", "gui.dice_game.card_craft.effect"
    };

    /** 本模组暗色像素槽位与页签色板 */
    private static final int TAB_ACTIVE_BG = ScreenChromeRenderer.YELLOW_HI;
    private static final int TAB_ACTIVE_FG = 0xFF191A22;
    private static final int SUB_SLOT_BG = 0xF0151824;
    private static final int SUB_SLOT_HOVER = 0xF0202638;
    private static final int GOLD_SLOT_BG = 0xF0241D14;
    private static final int CELL_BG = 0xFF171B26;
    private static final int CELL_BORDER = 0xFF394055;
    private static final int CELL_SELECTED_BG = 0xFF2B2414;
    private static final int CELL_CRAFTABLE_BG = 0xFF17291A;
    private static final int HEADER_BAR_BG = 0x70000000;

    private static final long CRAFT_THROTTLE_NS = 180_000_000L;
    private static final long SLOW_RESPONSE_NS = 10_000_000_000L;
    private static final long STATUS_DURATION_NS = 3_600_000_000L;
    private static final long FLASH_DURATION_NS = 680_000_000L;
    private static final double DRAG_THRESHOLD = 4.0;

    private final UUID sessionId;
    private boolean sessionValid = true;
    private int requestId;
    private boolean waiting;
    private int coins;
    private int activeFilterIdx = FILTER_ALL;
    private String selectedCardId = "";

    /** 右上区配方网格滚动与拖拽状态 */
    private double recipeScrollY;
    private double recipeMaxScrollY;
    private boolean draggingRecipes;
    private boolean movedRecipeDrag;
    private double recipeDragStartY;
    private double recipeDragStartScroll;

    /** 右下区材料栏滚动状态 */
    private double matScrollY;
    private double matMaxScrollY;

    /** 制作防连点节流与服务端回包反馈 */
    private long lastCraftClickNs;
    private Component statusMessage = Component.empty();
    private boolean statusOk;
    private long statusStartNs;
    private long flashStartNs;
    private boolean flashSuccess;

    /** 延迟到最顶层渲染的悬停提示 */
    @Nullable
    private ItemStack hoveredTooltipStack;
    @Nullable
    private List<Component> hoveredCustomTooltip;

    private CardCraftScreen(CardCraftOpenPayload payload) {
        super(Component.translatable("gui.dice_game.card_craft.title"));
        this.sessionId = payload.sessionId();
        this.coins = payload.coins();
        ensureValidSelection();
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    // ==================================================================
    // 服务端回调入口
    // ==================================================================

    public static void openFromServer(CardCraftOpenPayload payload) {
        if (payload == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof CardCraftScreen screen && screen.sessionId.equals(payload.sessionId())) {
            return;
        }
        UiTakeover.open(new CardCraftScreen(payload));
    }

    public static void onServerResult(CardCraftResultPayload payload) {
        if (payload == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof CardCraftScreen screen) {
            screen.applyResult(payload);
        }
    }

    private void applyResult(CardCraftResultPayload payload) {
        // 旧界面、旧请求和重复回包都不能改变余额、等待状态或当前浏览的配方。
        if (!waiting || !sessionId.equals(payload.sessionId()) || requestId != payload.requestId()) {
            return;
        }
        waiting = false;
        sessionValid = payload.sessionValid();
        if (sessionValid) {
            coins = payload.newCoins();
        }
        long now = System.nanoTime();
        this.statusMessage = payload.message();
        this.statusOk = payload.ok();
        this.statusStartNs = now;
        this.flashStartNs = now;
        this.flashSuccess = payload.ok();

        if (payload.ok()) {
            UiSound.confirm();
            UiSound.play(Holder.direct(SoundEvents.PLAYER_LEVELUP), 1.35f, 0.50f);
        } else {
            UiSound.cancel();
        }
    }

    // ==================================================================
    // 生命周期
    // ==================================================================

    @Override
    protected void init() {
        ShopIntro.begin(this);
        ensureValidSelection();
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
    public void removed() {
        // ESC、背包键及其他界面接管都经此处。按会话关闭，离线由 ClientNet 拦截。
        ClientNet.closeCardCraft(sessionId);
        ShopIntro.reset();
        super.removed();
    }

    // ==================================================================
    // 配方与背包材料辅助查询
    // ==================================================================

    @Nullable
    private Player player() {
        return Minecraft.getInstance().player;
    }

    private static boolean isBattleRecipe(CardCraftRecipes.Recipe recipe) {
        if (recipe == null) {
            return false;
        }
        CardDef def = CardDefs.byId(recipe.cardId());
        if (def != null) {
            return def.type() == CardKind.ATTACK || def.type() == CardKind.DEFENSE;
        }
        return CardCraftRecipes.GROUP_ATTACK.equals(recipe.group())
                || CardCraftRecipes.GROUP_DEFENSE.equals(recipe.group());
    }

    private static boolean isEffectRecipe(CardCraftRecipes.Recipe recipe) {
        if (recipe == null) {
            return false;
        }
        CardDef def = CardDefs.byId(recipe.cardId());
        if (def != null) {
            return def.type() == CardKind.EFFECT;
        }
        return !isBattleRecipe(recipe);
    }

    private List<CardCraftRecipes.Recipe> filteredRecipes() {
        List<CardCraftRecipes.Recipe> all = CardCraftRecipes.all();
        if (all == null || all.isEmpty()) {
            return List.of();
        }
        if (activeFilterIdx == FILTER_ALL) {
            return all;
        }
        List<CardCraftRecipes.Recipe> out = new ArrayList<>();
        for (CardCraftRecipes.Recipe r : all) {
            if (r == null) {
                continue;
            }
            if (activeFilterIdx == FILTER_BATTLE && isBattleRecipe(r)) {
                out.add(r);
            } else if (activeFilterIdx == FILTER_EFFECT && isEffectRecipe(r)) {
                out.add(r);
            }
        }
        return out;
    }

    private void ensureValidSelection() {
        if (selectedCardId != null && !selectedCardId.isEmpty()
                && CardCraftRecipes.byCardId(selectedCardId) != null) {
            return;
        }
        List<CardCraftRecipes.Recipe> all = CardCraftRecipes.all();
        if (all != null && !all.isEmpty() && all.get(0) != null) {
            selectedCardId = all.get(0).cardId();
        } else {
            selectedCardId = "";
        }
    }

    @Nullable
    private CardCraftRecipes.Recipe selectedRecipe() {
        ensureValidSelection();
        if (selectedCardId == null || selectedCardId.isEmpty()) {
            return null;
        }
        return CardCraftRecipes.byCardId(selectedCardId);
    }

    private static ItemStack cardStackOf(String cardId) {
        if (cardId == null || cardId.isEmpty()) {
            return ItemStack.EMPTY;
        }
        DeferredItem<Item> handle = DiceGameMod.cardItem(cardId);
        if (handle != null) {
            return new ItemStack(handle.get());
        }
        return ItemStack.EMPTY;
    }

    private static String cardNameOf(String cardId, ItemStack stack) {
        CardDef def = CardDefs.byId(cardId);
        if (def != null) {
            String cn = def.cn();
            if (cn != null && !cn.isEmpty()) {
                return cn;
            }
        }
        if (stack != null && !stack.isEmpty()) {
            return stack.getHoverName().getString();
        }
        return cardId == null ? "" : cardId;
    }

    private int countBlankCard() {
        Player p = player();
        if (p == null) {
            return 0;
        }
        Item blank = DiceGameMod.BLANK_CARD.get();
        return CardCraftRecipes.countMatching(p.getInventory(), st -> st != null && !st.isEmpty() && st.is(blank));
    }

    private int countFilterItem(@Nullable CardCraftRecipes.Recipe recipe) {
        Player p = player();
        if (p == null || recipe == null || recipe.filterItem() == null) {
            return 0;
        }
        Item item = recipe.filterItem();
        return CardCraftRecipes.countMatching(p.getInventory(), st -> st != null && !st.isEmpty() && st.is(item));
    }

    private int countCoreItem(@Nullable CardCraftRecipes.Recipe recipe) {
        Player p = player();
        if (p == null || recipe == null) {
            return 0;
        }
        return CardCraftRecipes.countMatching(p.getInventory(),
                st -> st != null && !st.isEmpty() && CardCraftRecipes.matchesCore(st, recipe));
    }

    private boolean canCraft(@Nullable CardCraftRecipes.Recipe recipe) {
        if (recipe == null || !sessionValid || waiting) {
            return false;
        }
        return Coins.canPay(coins, CardCraftService.CRAFT_COIN_COST, ChipClientState.isQueen())
                && countBlankCard() >= 1
                && countFilterItem(recipe) >= 1
                && countCoreItem(recipe) >= 1;
    }

    private boolean isCraftThrottled() {
        return lastCraftClickNs != 0L && (System.nanoTime() - lastCraftClickNs) < CRAFT_THROTTLE_NS;
    }

    /** 背包材料栏条目（仅包含背包已有项，含是否属于当前选中配方）。 */
    private record MaterialEntry(String key, ItemStack displayStack, int owned, boolean requiredBySelected) {
    }

    private List<MaterialEntry> buildInventoryMaterials(@Nullable CardCraftRecipes.Recipe selected) {
        Player p = player();
        Inventory inv = p == null ? null : p.getInventory();
        if (inv == null) {
            return List.of();
        }
        Map<String, MaterialEntry> map = new LinkedHashMap<>();

        // 1) 白卡（仅持有 > 0 时收录）
        Item blank = DiceGameMod.BLANK_CARD.get();
        int blankCnt = CardCraftRecipes.countMatching(inv, st -> st != null && !st.isEmpty() && st.is(blank));
        if (blankCnt > 0) {
            map.put("blank_card", new MaterialEntry("blank_card", new ItemStack(blank), blankCnt, selected != null));
        }

        // 2) 基础滤镜材料（红石粉、青金石、4 色染料：黄绿/橙/红/淡蓝）
        Item[] baseFilters = {
                Items.REDSTONE, Items.LAPIS_LAZULI,
                Items.LIME_DYE, Items.ORANGE_DYE, Items.RED_DYE, Items.LIGHT_BLUE_DYE
        };
        for (Item item : baseFilters) {
            addOwnedSimpleMaterial(map, inv, item, selected != null && selected.filterItem() == item);
        }

        // 3) 若配方里有额外滤镜材料，自动补充（仅持有 > 0）
        List<CardCraftRecipes.Recipe> all = CardCraftRecipes.all();
        if (all != null) {
            for (CardCraftRecipes.Recipe r : all) {
                if (r != null && r.filterItem() != null) {
                    addOwnedSimpleMaterial(map, inv, r.filterItem(),
                            selected != null && selected.filterItem() == r.filterItem());
                }
            }
        }

        // 4) 当前选中配方的核心原版物品优先排前（仅持有 > 0）
        if (selected != null) {
            addOwnedCoreMaterial(map, inv, selected, true);
        }

        // 5) 其余全部配方的核心原版物品（仅持有 > 0）
        if (all != null) {
            for (CardCraftRecipes.Recipe r : all) {
                if (r != null) {
                    addOwnedCoreMaterial(map, inv, r, isSameCore(selected, r));
                }
            }
        }

        return new ArrayList<>(map.values());
    }

    private static void addOwnedSimpleMaterial(Map<String, MaterialEntry> map, Inventory inv,
                                               Item item, boolean required) {
        if (item == null) {
            return;
        }
        int cnt = CardCraftRecipes.countMatching(inv, st -> st != null && !st.isEmpty() && st.is(item));
        if (cnt <= 0) {
            return;
        }
        String key = "item:" + item.getDescriptionId();
        MaterialEntry existing = map.get(key);
        if (existing != null) {
            if (required && !existing.requiredBySelected) {
                map.put(key, new MaterialEntry(key, existing.displayStack, existing.owned, true));
            }
            return;
        }
        map.put(key, new MaterialEntry(key, new ItemStack(item), cnt, required));
    }

    private static void addOwnedCoreMaterial(Map<String, MaterialEntry> map, Inventory inv,
                                             CardCraftRecipes.Recipe recipe, boolean required) {
        int cnt = CardCraftRecipes.countMatching(inv,
                st -> st != null && !st.isEmpty() && CardCraftRecipes.matchesCore(st, recipe));
        if (cnt <= 0) {
            return;
        }
        ItemStack display = CardCraftRecipes.displayCoreStack(recipe);
        if (display == null || display.isEmpty()) {
            return;
        }
        String potKey = recipe.requiredPotion() == null ? "" : recipe.requiredPotion().location().toString();
        String key = potKey.isEmpty()
                ? ("item:" + recipe.coreItem().getDescriptionId())
                : ("potion:" + recipe.coreItem().getDescriptionId() + ":" + potKey);
        MaterialEntry existing = map.get(key);
        if (existing != null) {
            if (required && !existing.requiredBySelected) {
                map.put(key, new MaterialEntry(key, existing.displayStack, existing.owned, true));
            }
            return;
        }
        map.put(key, new MaterialEntry(key, display, cnt, required));
    }

    private static boolean isSameCore(@Nullable CardCraftRecipes.Recipe a, @Nullable CardCraftRecipes.Recipe b) {
        if (a == null || b == null) {
            return false;
        }
        if (a.coreItem() != b.coreItem()) {
            return false;
        }
        if (a.requiredPotion() == null && b.requiredPotion() == null) {
            return true;
        }
        return a.requiredPotion() != null && a.requiredPotion().equals(b.requiredPotion());
    }

    // ==================================================================
    // 响应式左右双区像素布局（854×480 ~ 1920×1080 全缩放自适应不溢出）
    // ==================================================================

    private record Layout(
            int px, int py, int pw, int ph,
            int ix, int iy, int iw, int ih,
            boolean compactH,
            int hdrH, int titleW, int titleH,
            // 左半区：竖排「卡片制作」页签 + 中央暗色制作工作台
            int bookmarkX, int bookmarkY, int bookmarkW, int bookmarkH,
            int benchX, int benchY, int benchW, int benchH,
            int slotSz, int[] matSlotX, int matSlotY,
            int outSlotX, int outSlotY, int outSlotSz,
            int craftBtnX, int craftBtnY, int craftBtnW, int craftBtnH,
            int costRowX, int costRowY, int costRowH,
            int statusX, int statusY, int statusW, int statusH,
            // 右半区：合并单凹槽大框 + 中间 2px 水平分割线严格 1:1 划分
            int rightX, int rightY, int rightW, int rightH,
            int topBoxY, int topBoxH,
            int dividerY, int dividerH,
            int filterY, int filterH,
            int gridX, int gridY, int gridW, int gridH,
            int gridCols, int cellSz, int cellGap,
            int botBoxY, int botBoxH,
            int matHdrY, int matHdrH,
            int matGridX, int matGridY, int matGridW, int matGridH,
            int matCols, int matCellSz, int matCellGap) {
    }

    private Layout computeLayout() {
        int maxW = Math.max(300, width - 8);
        int maxH = Math.max(196, height - 8);
        int pw = Mth.clamp((int) (width * 0.92f), Math.min(maxW, 356), Math.min(maxW, 560));
        int ph = Mth.clamp((int) (height * 0.90f), Math.min(maxH, 212), Math.min(maxH, 338));
        int px = (width - pw) / 2;
        int py = (height - ph) / 2;

        int ix = px + 3;
        int iy = py + 3;
        int iw = pw - 6;
        int ih = ph - 6;

        boolean compactH = ph <= 248;
        int hdrH = compactH ? 22 : 26;
        int titleH = compactH ? 19 : 22;
        String titleStr = getTitle().getString();
        int titleW = Math.max(82, Math.round(font.width(titleStr) * 1.15f) + 26);

        int contentTop = iy + hdrH + 5;
        int contentBottom = iy + ih - (compactH ? 5 : 7);
        int contentH = Math.max(120, contentBottom - contentTop);

        int padL = 6;
        int padR = 6;
        int colGap = iw >= 450 ? 8 : 5;

        int availW = iw - padL - padR - colGap;
        int leftZoneW = Math.max(150, (int) (availW * 0.50f));
        int rightW = Math.max(140, availW - leftZoneW);
        int rightX = ix + padL + leftZoneW + colGap;
        int rightY = contentTop;
        int rightH = contentH;

        int bookmarkW = compactH ? 16 : 19;
        int bookmarkH = compactH ? 54 : 66;
        int bookmarkX = ix + padL;
        int bookmarkY = contentTop + (compactH ? 10 : 14);

        int benchX = bookmarkX + bookmarkW - 2; // 竖排页签紧贴制作台左缘
        int benchY = contentTop;
        int benchW = Math.max(132, leftZoneW - bookmarkW + 2);
        int benchH = contentH;

        int innerTop = benchY + (compactH ? 7 : 10);
        int innerBottom = benchY + benchH - (compactH ? 5 : 8);
        int innerH = Math.max(100, innerBottom - innerTop);
        int innerPadX = compactH ? 7 : 10;
        int innerW = benchW - innerPadX * 2;

        // 底部自底向上：状态提示条 ← 「需金币：1」行
        int statusH = compactH ? 14 : 17;
        int statusX = benchX + innerPadX;
        int statusW = innerW;
        int statusY = innerBottom - statusH;

        int costRowH = compactH ? 12 : 14;
        int costRowX = benchX + innerPadX;
        int costRowY = statusY - (compactH ? 3 : 5) - costRowH;

        // 上排横向 3 个材料槽
        int slotSz = compactH ? 25 : (innerH >= 220 ? 33 : 29);
        int matGap = Mth.clamp((innerW - slotSz * 3) / 4, 6, 20);
        int matRowW = slotSz * 3 + matGap * 2;
        int matStartX = benchX + (benchW - matRowW) / 2;
        int matSlotY = innerTop + (compactH ? 1 : 4);
        int[] matSlotX = {
                matStartX,
                matStartX + slotSz + matGap,
                matStartX + (slotSz + matGap) * 2
        };

        // 中部：成品配方槽 + 紧贴其下方的紧凑「制作」按钮（整体垂直居中于材料字块与需金币行之间）
        int labelBlockH = compactH ? 16 : 19;
        int midTop = matSlotY + slotSz + labelBlockH + (compactH ? 3 : 6);
        int midBottom = costRowY - (compactH ? 3 : 5);
        int midAvailH = Math.max(46, midBottom - midTop);

        int craftBtnH = compactH ? 17 : 20;
        int craftBtnW = Mth.clamp((int) (innerW * 0.34f), 48, 72);
        int outBtnGap = compactH ? 4 : 6;
        int outSlotSz = Mth.clamp(midAvailH - craftBtnH - outBtnGap - 2, 26, compactH ? 31 : 38);
        int pairH = outSlotSz + outBtnGap + craftBtnH;
        int pairTop = midTop + Math.max(0, (midAvailH - pairH) / 2);

        int outSlotX = benchX + (benchW - outSlotSz) / 2;
        int outSlotY = pairTop;
        int craftBtnX = benchX + (benchW - craftBtnW) / 2;
        int craftBtnY = outSlotY + outSlotSz + outBtnGap;

        // 右半区：单一大凹槽框 + 中间 2px 水平分割线严格 1:1 切分上下
        int innerRightTop = rightY + 3;
        int innerRightH = Math.max(90, rightH - 6);
        int dividerH = 2;
        int topBoxY = innerRightTop;
        int topBoxH = (innerRightH - dividerH) / 2;
        int dividerY = topBoxY + topBoxH;
        int botBoxY = dividerY + dividerH;
        int botBoxH = Math.max(40, innerRightH - dividerH - topBoxH);

        int padInner = 4;
        int sbW = 4;
        int filterY = topBoxY + 3;
        int filterH = compactH ? 13 : 15;

        int gridX = rightX + 3 + padInner;
        int gridY = filterY + filterH + 3;
        int gridW = Math.max(80, (rightW - 6) - padInner * 2 - sbW - 2);
        int gridH = Math.max(26, (topBoxY + topBoxH - 3) - gridY);

        int gridCols = gridW >= 196 ? 8 : (gridW >= 162 ? 7 : 6);
        int cellGap = 2;
        int cellSz = Mth.clamp((gridW - cellGap * (gridCols - 1)) / gridCols, 18, 28);

        int matHdrY = botBoxY + 3;
        int matHdrH = compactH ? 12 : 14;
        int matGridX = rightX + 3 + padInner;
        int matGridY = matHdrY + matHdrH + 3;
        int matGridW = Math.max(80, (rightW - 6) - padInner * 2 - sbW - 2);
        int matGridH = Math.max(24, (botBoxY + botBoxH - 3) - matGridY);

        int matCols = matGridW >= 196 ? 8 : (matGridW >= 162 ? 7 : 6);
        int matCellGap = 2;
        int matCellSz = Mth.clamp((matGridW - matCellGap * (matCols - 1)) / matCols, 18, 26);

        return new Layout(
                px, py, pw, ph,
                ix, iy, iw, ih,
                compactH,
                hdrH, titleW, titleH,
                bookmarkX, bookmarkY, bookmarkW, bookmarkH,
                benchX, benchY, benchW, benchH,
                slotSz, matSlotX, matSlotY,
                outSlotX, outSlotY, outSlotSz,
                craftBtnX, craftBtnY, craftBtnW, craftBtnH,
                costRowX, costRowY, costRowH,
                statusX, statusY, statusW, statusH,
                rightX, rightY, rightW, rightH,
                topBoxY, topBoxH,
                dividerY, dividerH,
                filterY, filterH,
                gridX, gridY, gridW, gridH,
                gridCols, cellSz, cellGap,
                botBoxY, botBoxH,
                matHdrY, matHdrH,
                matGridX, matGridY, matGridW, matGridH,
                matCols, matCellSz, matCellGap);
    }

    // ==================================================================
    // 主渲染流程
    // ==================================================================

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);
        ensureValidSelection();
        hoveredTooltipStack = null;
        hoveredCustomTooltip = null;

        Layout L = computeLayout();
        float[] introRect = new float[]{L.px, L.py, L.pw, L.ph};
        boolean pushed = ShopIntro.push(g, this, introRect);

        // 1) 主底板：本模组暗色像素棋盘格底板
        ScreenChromeRenderer.drawCheckerPanel(g, L.px, L.py, L.pw, L.ph);

        // 2) 顶栏：顶部居中贴顶粉红标题牌「卡片制作」+ 右上角金币余额（无 × 关闭按钮）
        drawTopBar(g, L);

        // 3) 左半区：竖排亮黄激活「卡片制作」页签 + 暗色制作工作台
        CardCraftRecipes.Recipe selected = selectedRecipe();
        drawLeftWorkbench(g, L, selected, mouseX, mouseY);

        // 4) 右半区：单一大暗色凹槽框 + 水平分割线严格 1:1 划分（上配方 / 下材料）
        List<CardCraftRecipes.Recipe> recipes = filteredRecipes();
        drawRightPanel(g, L, recipes, selected, mouseX, mouseY);

        if (pushed) {
            ShopIntro.pop(g);
        }

        // 5) 顶层原版 ItemTooltip / 自定义提示
        if (!ShopIntro.active(this)) {
            if (hoveredTooltipStack != null && !hoveredTooltipStack.isEmpty()) {
                g.renderTooltip(font, hoveredTooltipStack, mouseX, mouseY);
            } else if (hoveredCustomTooltip != null && !hoveredCustomTooltip.isEmpty()) {
                g.renderComponentTooltip(font, hoveredCustomTooltip, mouseX, mouseY);
            }
        }
    }

    private void drawTopBar(GuiGraphics g, Layout L) {
        // 半透暗顶带 + 2px 纯黑底分割线
        g.fill(L.ix, L.iy, L.ix + L.iw, L.iy + L.hdrH, HEADER_BAR_BG);
        g.fill(L.ix, L.iy + L.hdrH, L.ix + L.iw, L.iy + L.hdrH + 2, ScreenChromeRenderer.INK);

        // 顶部居中贴顶粉红标题牌（左/右/下 2px 纯黑描边，顶边贴死面板内顶，与 drawShopHeader 一致）
        int titleX = L.px + (L.pw - L.titleW) / 2;
        g.fill(titleX, L.iy, titleX + L.titleW, L.iy + L.titleH, ScreenChromeRenderer.PINK);
        g.fill(titleX, L.iy, titleX + 2, L.iy + L.titleH, ScreenChromeRenderer.INK);
        g.fill(titleX + L.titleW - 2, L.iy, titleX + L.titleW, L.iy + L.titleH, ScreenChromeRenderer.INK);
        g.fill(titleX, L.iy + L.titleH - 2, titleX + L.titleW, L.iy + L.titleH, ScreenChromeRenderer.INK);
        ScreenChromeRenderer.drawScaledCentered(g, font, getTitle().getString(),
                titleX + L.titleW * 0.5f, L.iy + (L.titleH - 2) * 0.5f,
                1.15f, ScreenChromeRenderer.TEXT_WHITE, true);

        // 右上角直接右对齐金币余额
        CoinAmountRenderer.drawBalanceRight(g, font, L.ix + L.iw - 8, L.iy + L.hdrH / 2, coins);
    }

    // ==================================================================
    // 左半区：竖排激活页签 + 暗色像素制作工作台
    // ==================================================================

    private void drawLeftWorkbench(GuiGraphics g, Layout L, @Nullable CardCraftRecipes.Recipe selected,
                                   int mouseX, int mouseY) {
        // 1) 中央暗色像素凹槽底板
        ScreenChromeRenderer.drawInsetBox(g, L.benchX, L.benchY, L.benchW, L.benchH, ScreenChromeRenderer.SLOT_BG);

        // 2) 最左侧贴边竖排亮黄激活「卡片制作」页签
        ScreenChromeRenderer.drawPixelCapsule(g, L.bookmarkX, L.bookmarkY, L.bookmarkW + 2, L.bookmarkH,
                2, 2, true, false, TAB_ACTIVE_BG, ScreenChromeRenderer.INK);
        String bookmark = tr("gui.dice_game.card_craft.bookmark");
        float stepY = (L.bookmarkH - 8f) / Math.max(1, bookmark.codePointCount(0, bookmark.length()));
        float vScale = Math.min(L.compactH ? 0.85f : 0.95f, stepY / font.lineHeight);
        for (int i = 0, offset = 0; offset < bookmark.length(); i++) {
            int codePoint = bookmark.codePointAt(offset);
            offset += Character.charCount(codePoint);
            float cy = L.bookmarkY + 4 + stepY * (i + 0.5f);
            ScreenChromeRenderer.drawScaledCentered(g, font, Character.toString(codePoint),
                    L.bookmarkX + L.bookmarkW * 0.5f + 0.5f, cy, vScale, TAB_ACTIVE_FG, false);
        }

        // 成败闪光边框反馈
        if (flashStartNs != 0L) {
            long elapsed = System.nanoTime() - flashStartNs;
            if (elapsed >= 0L && elapsed < FLASH_DURATION_NS) {
                float p = 1f - (float) elapsed / FLASH_DURATION_NS;
                float pulse = p * (0.65f + 0.35f * Mth.sin(p * 18f));
                int alpha = Mth.clamp(Math.round(pulse * 240f), 0, 255);
                int rgb = flashSuccess ? 0x8FF034 : 0xFF5668;
                g.fill(L.benchX + 2, L.benchY + 2, L.benchX + L.benchW - 2, L.benchY + L.benchH - 2,
                        (Math.min(64, alpha / 3) << 24) | rgb);
                ScreenChromeRenderer.drawBorder(g, L.benchX, L.benchY, L.benchW, L.benchH,
                        (alpha << 24) | rgb, 2);
            }
        }

        if (selected == null) {
            String tip = ellipsize(tr("gui.dice_game.card_craft.no_recipes"), L.benchW - 6);
            g.drawString(font, tip, L.benchX + (L.benchW - font.width(tip)) / 2,
                    L.benchY + L.benchH / 2 - 4, ScreenChromeRenderer.TEXT_MUTED, false);
            return;
        }

        // 3) 上排横向并排 3 个暗色材料槽（白卡 | 滤镜材料 | 对应物品）
        ItemStack blankStack = new ItemStack(DiceGameMod.BLANK_CARD.get());
        ItemStack filterStack = selected.filterItem() == null ? ItemStack.EMPTY : new ItemStack(selected.filterItem());
        ItemStack coreStack = CardCraftRecipes.displayCoreStack(selected);
        if (coreStack == null) {
            coreStack = ItemStack.EMPTY;
        }

        int blankCnt = countBlankCard();
        int filterCnt = countFilterItem(selected);
        int coreCnt = countCoreItem(selected);
        boolean matsReady = blankCnt >= 1 && filterCnt >= 1 && coreCnt >= 1;
        boolean isQueen = ChipClientState.isQueen();
        boolean coinLit = Coins.isButtonLit(coins, CardCraftService.CRAFT_COIN_COST, isQueen);
        boolean coinPay = Coins.canPay(coins, CardCraftService.CRAFT_COIN_COST, isQueen);
        boolean canExec = matsReady && coinPay;
        boolean btnLit = sessionValid && !waiting && matsReady && coinLit && !isCraftThrottled();

        ItemStack[] matStacks = {blankStack, filterStack, coreStack};
        int[] matCounts = {blankCnt, filterCnt, coreCnt};
        String[] matRoleNames = {"item.dice_game.blank_card", "gui.dice_game.card_craft.filter",
                "gui.dice_game.card_craft.core"};

        // 3 材料槽汇流能量线 → 下方居中成品配方槽
        int lineCol = matsReady ? ScreenChromeRenderer.LIME : 0xFF474E66;
        int busY = L.matSlotY + L.slotSz + (L.compactH ? 15 : 19);
        int x0 = L.matSlotX[0] + L.slotSz / 2;
        int x1 = L.matSlotX[1] + L.slotSz / 2;
        int x2 = L.matSlotX[2] + L.slotSz / 2;
        if (busY < L.outSlotY - 1) {
            g.fill(x0, busY, x2 + 1, busY + 1, lineCol);
            g.fill(x1, busY, x1 + 1, L.outSlotY, lineCol);
        }

        int matMaxLabelW = Math.max(30, (L.matSlotX[1] - L.matSlotX[0]) - 2);
        for (int i = 0; i < 3; i++) {
            int sx = L.matSlotX[i];
            int sy = L.matSlotY;
            int sz = L.slotSz;
            boolean ok = matCounts[i] >= 1;
            boolean hover = ScreenChromeRenderer.hit(mouseX, mouseY, sx, sy, sz, sz);

            int bg = hover ? SUB_SLOT_HOVER : SUB_SLOT_BG;
            int rim = hover ? ScreenChromeRenderer.YELLOW_HI
                    : (ok ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.TEXT_BAD);
            ScreenChromeRenderer.drawBox(g, sx, sy, sz, sz, bg, ScreenChromeRenderer.INK, 2);
            ScreenChromeRenderer.drawBorder(g, sx + 1, sy + 1, sz - 2, sz - 2, rim, 1);

            ItemStack st = matStacks[i];
            if (!st.isEmpty()) {
                float itemScale = sz >= 32 ? 1.35f : (sz >= 28 ? 1.15f : 1.0f);
                drawScaledItem(g, st, sx + sz * 0.5f, sy + sz * 0.5f, itemScale);
                if (hover) {
                    hoveredTooltipStack = st;
                }
            } else {
                ScreenChromeRenderer.drawScaledCentered(g, font, ellipsize(tr(matRoleNames[i]), sz),
                        sx + sz * 0.5f, sy + sz * 0.5f, 0.8f, ScreenChromeRenderer.TEXT_MUTED, false);
            }

            // 槽下方材料名 + 持有量 x/1（足绿、缺红）
            String rawName = st.isEmpty() ? tr(matRoleNames[i]) : st.getHoverName().getString();
            float nameScale = L.compactH ? 0.72f : 0.78f;
            String shortName = ellipsize(rawName, Math.round(matMaxLabelW / nameScale));
            ScreenChromeRenderer.drawScaledCentered(g, font, shortName,
                    sx + sz * 0.5f, sy + sz + (L.compactH ? 4.5f : 5.5f),
                    nameScale, ScreenChromeRenderer.TEXT_SOFT, false);

            String cntText = matCounts[i] + "/1";
            ScreenChromeRenderer.drawScaledCentered(g, font, cntText,
                    sx + sz * 0.5f, sy + sz + (L.compactH ? 11.5f : 13.0f),
                    L.compactH ? 0.80f : 0.86f,
                    ok ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.TEXT_BAD, false);
        }

        // 4) 正中下方 1 个金框「配方 / 成品卡」槽（已去除左侧分类徽标，仅保留右侧卡牌名与状态）
        ItemStack outStack = cardStackOf(selected.cardId());
        boolean outHover = ScreenChromeRenderer.hit(mouseX, mouseY, L.outSlotX, L.outSlotY, L.outSlotSz, L.outSlotSz);
        ScreenChromeRenderer.drawBox(g, L.outSlotX - 2, L.outSlotY - 2, L.outSlotSz + 4, L.outSlotSz + 4,
                GOLD_SLOT_BG, ScreenChromeRenderer.INK, 2);
        ScreenChromeRenderer.drawBorder(g, L.outSlotX, L.outSlotY, L.outSlotSz, L.outSlotSz,
                outHover ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.TEXT_GOLD, 2);

        if (!outStack.isEmpty()) {
            float outScale = L.outSlotSz >= 36 ? 1.75f : (L.outSlotSz >= 30 ? 1.40f : 1.15f);
            drawScaledItem(g, outStack, L.outSlotX + L.outSlotSz * 0.5f, L.outSlotY + L.outSlotSz * 0.5f, outScale);
            if (outHover) {
                hoveredTooltipStack = outStack;
            }
        }

        int rightInfoX = L.outSlotX + L.outSlotSz + 7;
        int rightSpaceW = (L.benchX + L.benchW - 7) - rightInfoX;
        if (rightSpaceW >= 30) {
            String cardName = cardNameOf(selected.cardId(), outStack);
            g.drawString(font, ellipsize(cardName, rightSpaceW),
                    rightInfoX, L.outSlotY + (L.compactH ? 3 : 6), ScreenChromeRenderer.TEXT_GOLD, true);
            String sub;
            int subCol;
            if (!sessionValid) {
                sub = tr("gui.dice_game.card_craft.closed");
                subCol = ScreenChromeRenderer.TEXT_BAD;
            } else if (waiting) {
                sub = tr("gui.dice_game.card_craft.wait");
                subCol = ScreenChromeRenderer.TEXT_GOLD;
            } else if (!matsReady) {
                sub = tr("gui.dice_game.card_craft.need_items");
                subCol = ScreenChromeRenderer.TEXT_BAD;
            } else if (coinLit) {
                sub = tr("gui.dice_game.card_craft.ready");
                subCol = ScreenChromeRenderer.LIME;
            } else if (coinPay) {
                sub = tr("gui.dice_game.card_craft.credit");
                subCol = 0xFFFFB259;
            } else {
                sub = tr("gui.dice_game.card_craft.no_coins");
                subCol = ScreenChromeRenderer.TEXT_BAD;
            }
            g.drawString(font, ellipsize(sub, rightSpaceW),
                    rightInfoX, L.outSlotY + (L.compactH ? 15 : 19), subCol, false);
        }

        // 5) 紧贴成品槽下方的紧凑「制作」按钮（普通玩家超额支付时暗色但仍可点击）
        String buttonKey = !sessionValid ? "gui.dice_game.card_craft.closed"
                : waiting ? "gui.dice_game.card_craft.wait" : "gui.dice_game.card_craft.craft";
        ScreenChromeRenderer.drawButton(g, font, ellipsize(tr(buttonKey), L.craftBtnW - 6),
                L.craftBtnX, L.craftBtnY, L.craftBtnW, L.craftBtnH,
                mouseX, mouseY, btnLit, ScreenChromeRenderer.BtnStyle.PINK);

        // 6) 左下角「需金币：1」（11px 金币图标 + 费用数字，足金/可透支橙黄/不足红）
        drawCoinCostRow(g, L, coinLit, coinPay);

        // 7) 底部暗色结果提示 / 缺金币或透支或缺料明细栏
        drawStatusBar(g, L, mouseX, mouseY, matsReady, coinLit, coinPay, canExec, blankCnt, filterCnt, coreCnt,
                blankStack, filterStack, coreStack);
    }

    private void drawCoinCostRow(GuiGraphics g, Layout L, boolean coinLit, boolean coinPay) {
        String label = tr("gui.dice_game.card_craft.cost");
        int labelW = font.width(label);
        int iconSz = 11;
        String costStr = Integer.toString(CardCraftService.CRAFT_COIN_COST);
        int costW = font.width(costStr);

        int textY = L.costRowY + (L.costRowH - 8) / 2;
        int boxW = Math.min(L.statusW, labelW + iconSz + 2 + costW + 10);
        ScreenChromeRenderer.drawBox(g, L.costRowX, L.costRowY, boxW, L.costRowH,
                ScreenChromeRenderer.DESC_BG, ScreenChromeRenderer.INNER_LINE, 1);

        int x = L.costRowX + 5;
        g.drawString(font, label, x, textY, ScreenChromeRenderer.TEXT_SOFT, false);
        x += labelW;
        int iconY = L.costRowY + (L.costRowH - iconSz) / 2;
        g.blit(CoinAmountRenderer.COIN_TEXTURE, x, iconY, iconSz, iconSz, 0, 0, 32, 32, 32, 32);
        x += iconSz + 2;
        int costCol = coinLit ? ScreenChromeRenderer.TEXT_GOLD
                : (coinPay ? 0xFFFFB259 : ScreenChromeRenderer.TEXT_BAD);
        g.drawString(font, costStr, x, textY, costCol, true);
    }

    private void drawStatusBar(GuiGraphics g, Layout L, int mouseX, int mouseY,
                               boolean matsReady, boolean coinLit, boolean coinPay,
                               boolean canExec, int blankCnt, int filterCnt, int coreCnt,
                               ItemStack blankStack, ItemStack filterStack, ItemStack coreStack) {
        String text;
        int bg = ScreenChromeRenderer.DESC_BG;
        int border = ScreenChromeRenderer.INNER_LINE;
        int fg = ScreenChromeRenderer.TEXT_SOFT;

        long now = System.nanoTime();
        boolean showServerStatus = !sessionValid || (statusStartNs != 0L
                && (now - statusStartNs) >= 0L && (now - statusStartNs) < STATUS_DURATION_NS);

        if (waiting) {
            text = tr(now - lastCraftClickNs >= SLOW_RESPONSE_NS
                    ? "gui.dice_game.card_craft.slow" : "gui.dice_game.card_craft.waiting");
            border = ScreenChromeRenderer.TEXT_GOLD;
            fg = ScreenChromeRenderer.TEXT_GOLD;
        } else if (showServerStatus) {
            text = statusMessage.getString();
            bg = statusOk ? 0xE6183018 : 0xE63B141C;
            border = statusOk ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.TEXT_BAD;
            fg = statusOk ? 0xFFD9FFB3 : 0xFFFFBFC6;
        } else if (!coinPay) {
            text = ChipClientState.isQueen() ? tr("gui.dice_game.card_craft.debt_limit")
                    : tr("gui.dice_game.card_craft.need_coins", CardCraftService.CRAFT_COIN_COST);
            bg = 0xE62E141A;
            border = ScreenChromeRenderer.TEXT_BAD;
            fg = ScreenChromeRenderer.TEXT_BAD;
        } else if (canExec && !coinLit) {
            text = tr("gui.dice_game.card_craft.overdraft");
            bg = 0xE6302212;
            border = 0xFFFFB259;
            fg = 0xFFFFD08A;
        } else if (matsReady) {
            text = tr("gui.dice_game.card_craft.prompt");
            bg = 0xE6162A18;
            border = ScreenChromeRenderer.LIME;
            fg = ScreenChromeRenderer.LIME;
        } else {
            List<String> missing = new ArrayList<>(3);
            if (blankCnt < 1) {
                missing.add(blankStack.isEmpty() ? tr("item.dice_game.blank_card") : blankStack.getHoverName().getString());
            }
            if (filterCnt < 1) {
                missing.add(filterStack.isEmpty() ? tr("gui.dice_game.card_craft.filter") : filterStack.getHoverName().getString());
            }
            if (coreCnt < 1) {
                missing.add(coreStack.isEmpty() ? tr("gui.dice_game.card_craft.core") : coreStack.getHoverName().getString());
            }
            text = tr("gui.dice_game.card_craft.missing", String.join(tr("gui.dice_game.card_craft.separator"), missing));
            bg = 0xE62E141A;
            border = ScreenChromeRenderer.TEXT_BAD;
            fg = ScreenChromeRenderer.TEXT_BAD;
        }

        ScreenChromeRenderer.drawBox(g, L.statusX, L.statusY, L.statusW, L.statusH, bg, border, 1);
        float scale = L.compactH ? 0.80f : 0.86f;
        int maxTextPx = Math.max(24, Math.round((L.statusW - 8) / scale));
        String clipped = ellipsize(text, maxTextPx);
        if (!text.equals(clipped) && ScreenChromeRenderer.hit(mouseX, mouseY, L.statusX, L.statusY, L.statusW, L.statusH)) {
            hoveredCustomTooltip = List.of(Component.literal(text));
        }
        ScreenChromeRenderer.drawScaledCentered(g, font, clipped,
                L.statusX + L.statusW * 0.5f, L.statusY + L.statusH * 0.5f, scale, fg, true);
    }

    // ==================================================================
    // 右半区：单一大凹槽框 + 中部水平分割线严格 1:1（上配方图鉴 / 下材料）
    // ==================================================================

    private void drawRightPanel(GuiGraphics g, Layout L, List<CardCraftRecipes.Recipe> recipes,
                                @Nullable CardCraftRecipes.Recipe selected,
                                int mouseX, int mouseY) {
        // 合并单大凹槽框
        ScreenChromeRenderer.drawInsetBox(g, L.rightX, L.rightY, L.rightW, L.rightH, ScreenChromeRenderer.SLOT_BG);

        // 上半区：3 分类配方图鉴网格
        drawRecipeCatalogSection(g, L, recipes, selected, mouseX, mouseY);

        // 中部 2px 纯黑水平分割线 + 1px 细灰高光边
        int innerLeft = L.rightX + 3;
        int innerRight = L.rightX + L.rightW - 3;
        g.fill(innerLeft, L.dividerY - 1, innerRight, L.dividerY, ScreenChromeRenderer.INNER_LINE);
        g.fill(innerLeft, L.dividerY, innerRight, L.dividerY + L.dividerH, ScreenChromeRenderer.INK);
        g.fill(innerLeft, L.dividerY + L.dividerH, innerRight, L.dividerY + L.dividerH + 1,
                ScreenChromeRenderer.INNER_LINE);

        // 下半区：材料栏（仅显示背包内已有材料）
        drawInventoryMaterialsSection(g, L, selected, mouseX, mouseY);
    }

    private void drawRecipeCatalogSection(GuiGraphics g, Layout L, List<CardCraftRecipes.Recipe> recipes,
                                          @Nullable CardCraftRecipes.Recipe selected,
                                          int mouseX, int mouseY) {
        // 3 个精简分类筛选胶囊：全部配方 / 战斗牌配方 / 效果牌配方
        int padX = 6;
        int barX = L.rightX + padX;
        int barW = L.rightW - padX * 2;
        int gap = 3;
        int n = FILTER_LABELS.length;
        int pillW = Math.max(28, (barW - gap * (n - 1)) / n);
        int usedW = pillW * n + gap * (n - 1);
        int startX = barX + (barW - usedW) / 2;

        for (int i = 0; i < n; i++) {
            int fx = startX + i * (pillW + gap);
            boolean active = (i == activeFilterIdx);
            boolean hover = !active && ScreenChromeRenderer.hit(mouseX, mouseY, fx, L.filterY, pillW, L.filterH);
            int bg = active ? ScreenChromeRenderer.PINK : (hover ? 0xFF31374A : 0xFF222634);
            int fg = active ? ScreenChromeRenderer.TEXT_WHITE : ScreenChromeRenderer.TEXT_SOFT;
            ScreenChromeRenderer.drawBox(g, fx, L.filterY, pillW, L.filterH, bg, ScreenChromeRenderer.INK, 1);
            String lbl = tr(FILTER_LABELS[i]);
            float fScale = Math.min(0.90f, (pillW - 4f) / Math.max(1, font.width(lbl)));
            ScreenChromeRenderer.drawScaledCentered(g, font, lbl,
                    fx + pillW * 0.5f, L.filterY + L.filterH * 0.5f, fScale, fg, active);
        }

        // 计算滚动上界
        int rows = (recipes.size() + L.gridCols - 1) / L.gridCols;
        int contentH = rows == 0 ? 0 : rows * L.cellSz + (rows - 1) * L.cellGap;
        recipeMaxScrollY = Math.max(0.0, contentH - L.gridH);
        recipeScrollY = Mth.clamp(recipeScrollY, 0.0, recipeMaxScrollY);

        int gridTotalW = L.gridCols * L.cellSz + (L.gridCols - 1) * L.cellGap;
        int gridStartX = L.gridX + Math.max(0, (L.gridW - gridTotalW) / 2);

        g.enableScissor(L.gridX, L.gridY, L.gridX + L.gridW, L.gridY + L.gridH);
        if (recipes.isEmpty()) {
            String empty = tr("gui.dice_game.card_craft.no_recipes");
            String clipped = ellipsize(empty, L.gridW - 6);
            g.drawString(font, clipped, L.gridX + (L.gridW - font.width(clipped)) / 2,
                    L.gridY + L.gridH / 2 - 4, ScreenChromeRenderer.TEXT_MUTED, false);
        } else {
            int scrollPx = (int) Math.round(recipeScrollY);
            boolean inGrid = ScreenChromeRenderer.hit(mouseX, mouseY, L.gridX, L.gridY, L.gridW, L.gridH);
            for (int idx = 0; idx < recipes.size(); idx++) {
                CardCraftRecipes.Recipe recipe = recipes.get(idx);
                if (recipe == null) {
                    continue;
                }
                int col = idx % L.gridCols;
                int row = idx / L.gridCols;
                int cx = gridStartX + col * (L.cellSz + L.cellGap);
                int cy = L.gridY + row * (L.cellSz + L.cellGap) - scrollPx;
                if (cy + L.cellSz < L.gridY || cy > L.gridY + L.gridH) {
                    continue;
                }
                boolean isSel = selected != null && selected.cardId().equals(recipe.cardId());
                boolean craftable = canCraft(recipe);
                boolean hover = inGrid && ScreenChromeRenderer.hit(mouseX, mouseY, cx, cy, L.cellSz, L.cellSz);

                int bg = isSel ? CELL_SELECTED_BG
                        : (craftable ? CELL_CRAFTABLE_BG : (hover ? SUB_SLOT_HOVER : CELL_BG));
                int borderCol = hover ? ScreenChromeRenderer.TEXT_WHITE
                        : (craftable ? ScreenChromeRenderer.LIME : CELL_BORDER);
                ScreenChromeRenderer.drawBox(g, cx, cy, L.cellSz, L.cellSz, bg, ScreenChromeRenderer.INK, 1);
                ScreenChromeRenderer.drawBorder(g, cx + 1, cy + 1, L.cellSz - 2, L.cellSz - 2, borderCol, 1);

                if (isSel) {
                    ScreenChromeRenderer.drawBorder(g, cx + 1, cy + 1, L.cellSz - 2, L.cellSz - 2,
                            ScreenChromeRenderer.YELLOW_HI, 2);
                }

                ItemStack stack = cardStackOf(recipe.cardId());
                if (!stack.isEmpty()) {
                    float scale = L.cellSz >= 26 ? 1.08f : (L.cellSz >= 22 ? 0.95f : 0.82f);
                    drawScaledItem(g, stack, cx + L.cellSz * 0.5f, cy + L.cellSz * 0.5f, scale);
                    if (hover) {
                        hoveredTooltipStack = stack;
                    }
                }

                // 背包材料与金币均齐备可直接制作：右上角亮绿像素圆点角标
                if (craftable) {
                    int dx = cx + L.cellSz - 6;
                    int dy = cy + 2;
                    g.fill(dx - 1, dy - 1, dx + 5, dy + 5, ScreenChromeRenderer.INK);
                    g.fill(dx, dy, dx + 4, dy + 4, ScreenChromeRenderer.LIME);
                }
            }
        }
        g.disableScissor();

        if (recipeMaxScrollY > 0.5) {
            int sbX = L.gridX + L.gridW + 2;
            ScreenChromeRenderer.drawScrollbarV(g, sbX, L.gridY, 3, L.gridH,
                    (float) recipeScrollY, (float) recipeMaxScrollY,
                    contentH <= 0 ? 1f : (float) L.gridH / contentH);
        }
    }

    private void drawInventoryMaterialsSection(GuiGraphics g, Layout L, @Nullable CardCraftRecipes.Recipe selected,
                                               int mouseX, int mouseY) {
        // 标题条：仅保留简洁「材料」标题（已移除白卡统计）
        int hdrX = L.rightX + 6;
        int hdrW = L.rightW - 12;
        g.fill(hdrX, L.matHdrY, hdrX + hdrW, L.matHdrY + L.matHdrH, 0xFF202434);
        g.drawString(font, tr("gui.dice_game.card_craft.materials"), hdrX + 4,
                L.matHdrY + (L.matHdrH - 8) / 2, ScreenChromeRenderer.TEXT_SOFT, false);

        List<MaterialEntry> entries = buildInventoryMaterials(selected);
        int rows = (entries.size() + L.matCols - 1) / L.matCols;
        int contentH = rows == 0 ? 0 : rows * L.matCellSz + (rows - 1) * L.matCellGap;
        matMaxScrollY = Math.max(0.0, contentH - L.matGridH);
        matScrollY = Mth.clamp(matScrollY, 0.0, matMaxScrollY);

        int gridTotalW = L.matCols * L.matCellSz + (L.matCols - 1) * L.matCellGap;
        int gridStartX = L.matGridX + Math.max(0, (L.matGridW - gridTotalW) / 2);

        g.enableScissor(L.matGridX, L.matGridY, L.matGridX + L.matGridW, L.matGridY + L.matGridH);
        if (entries.isEmpty()) {
            String empty = tr("gui.dice_game.card_craft.no_materials");
            String clipped = ellipsize(empty, L.matGridW - 6);
            g.drawString(font, clipped, L.matGridX + (L.matGridW - font.width(clipped)) / 2,
                    L.matGridY + L.matGridH / 2 - 4, ScreenChromeRenderer.TEXT_MUTED, false);
        } else {
            int scrollPx = (int) Math.round(matScrollY);
            boolean inGrid = ScreenChromeRenderer.hit(mouseX, mouseY, L.matGridX, L.matGridY, L.matGridW, L.matGridH);

            for (int idx = 0; idx < entries.size(); idx++) {
                MaterialEntry entry = entries.get(idx);
                int col = idx % L.matCols;
                int row = idx / L.matCols;
                int cx = gridStartX + col * (L.matCellSz + L.matCellGap);
                int cy = L.matGridY + row * (L.matCellSz + L.matCellGap) - scrollPx;
                if (cy + L.matCellSz < L.matGridY || cy > L.matGridY + L.matGridH) {
                    continue;
                }
                boolean hover = inGrid && ScreenChromeRenderer.hit(mouseX, mouseY, cx, cy, L.matCellSz, L.matCellSz);
                boolean needed = entry.requiredBySelected();

                int bg = needed ? 0xFF282414 : (hover ? SUB_SLOT_HOVER : CELL_BG);
                int border = hover ? ScreenChromeRenderer.TEXT_WHITE
                        : (needed ? ScreenChromeRenderer.YELLOW : CELL_BORDER);
                ScreenChromeRenderer.drawBox(g, cx, cy, L.matCellSz, L.matCellSz, bg, ScreenChromeRenderer.INK, 1);
                ScreenChromeRenderer.drawBorder(g, cx + 1, cy + 1, L.matCellSz - 2, L.matCellSz - 2, border, 1);

                float scale = L.matCellSz >= 24 ? 0.95f : 0.78f;
                drawScaledItem(g, entry.displayStack(), cx + L.matCellSz * 0.5f, cy + L.matCellSz * 0.46f, scale);

                // 右下角持有数（深黑衬底 + 清晰白字）
                String num = entry.owned() > 999 ? "999+" : Integer.toString(entry.owned());
                float numScale = 0.72f;
                int nw = Math.round(font.width(num) * numScale);
                int nx = cx + L.matCellSz - nw - 2;
                int ny = cy + L.matCellSz - 7;
                g.fill(nx - 1, ny - 1, cx + L.matCellSz - 1, cy + L.matCellSz - 1, 0xCC090914);
                ScreenChromeRenderer.drawScaledString(g, font, num, nx, ny, numScale,
                        ScreenChromeRenderer.TEXT_WHITE, false);

                if (hover) {
                    hoveredTooltipStack = entry.displayStack();
                }
            }
        }
        g.disableScissor();

        if (matMaxScrollY > 0.5) {
            int sbX = L.matGridX + L.matGridW + 2;
            ScreenChromeRenderer.drawScrollbarV(g, sbX, L.matGridY, 3, L.matGridH,
                    (float) matScrollY, (float) matMaxScrollY,
                    contentH <= 0 ? 1f : (float) L.matGridH / contentH);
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
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return super.mouseClicked(mouseX, mouseY, button);
        }

        Layout L = computeLayout();

        // 1) 左侧「制作」按钮
        if (ScreenChromeRenderer.hit(mouseX, mouseY, L.craftBtnX, L.craftBtnY, L.craftBtnW, L.craftBtnH)) {
            CardCraftRecipes.Recipe selected = selectedRecipe();
            if (selected == null || !canCraft(selected) || isCraftThrottled()) {
                UiSound.cancel();
                return true;
            }
            lastCraftClickNs = System.nanoTime();
            waiting = true;
            requestId++;
            flashStartNs = 0L;
            UiSound.click();
            ClientNet.sendCardCraft(sessionId, requestId, selected.cardId());
            return true;
        }

        // 2) 右上区 3 分类筛选胶囊
        int padX = 6;
        int barX = L.rightX + padX;
        int barW = L.rightW - padX * 2;
        int gap = 3;
        int n = FILTER_LABELS.length;
        int pillW = Math.max(28, (barW - gap * (n - 1)) / n);
        int usedW = pillW * n + gap * (n - 1);
        int startX = barX + (barW - usedW) / 2;
        for (int i = 0; i < n; i++) {
            int fx = startX + i * (pillW + gap);
            if (ScreenChromeRenderer.hit(mouseX, mouseY, fx, L.filterY, pillW, L.filterH)) {
                if (activeFilterIdx != i) {
                    activeFilterIdx = i;
                    recipeScrollY = 0.0;
                    UiSound.click();
                }
                return true;
            }
        }

        // 3) 右上区配方网格点击/拖拽起点
        if (ScreenChromeRenderer.hit(mouseX, mouseY, L.gridX, L.gridY, L.gridW, L.gridH)) {
            draggingRecipes = true;
            movedRecipeDrag = false;
            recipeDragStartY = mouseY;
            recipeDragStartScroll = recipeScrollY;
            return true;
        }

        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (draggingRecipes && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            double dy = mouseY - recipeDragStartY;
            if (Math.abs(dy) >= DRAG_THRESHOLD) {
                movedRecipeDrag = true;
            }
            recipeScrollY = Mth.clamp(recipeDragStartScroll - dy, 0.0, recipeMaxScrollY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (draggingRecipes && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            boolean wasDrag = movedRecipeDrag;
            draggingRecipes = false;
            movedRecipeDrag = false;
            if (!wasDrag) {
                handleRecipeGridClick(computeLayout(), mouseX, mouseY);
            }
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private void handleRecipeGridClick(Layout L, double mouseX, double mouseY) {
        if (!ScreenChromeRenderer.hit(mouseX, mouseY, L.gridX, L.gridY, L.gridW, L.gridH)) {
            return;
        }
        List<CardCraftRecipes.Recipe> recipes = filteredRecipes();
        int gridTotalW = L.gridCols * L.cellSz + (L.gridCols - 1) * L.cellGap;
        int gridStartX = L.gridX + Math.max(0, (L.gridW - gridTotalW) / 2);
        int scrollPx = (int) Math.round(recipeScrollY);

        for (int idx = 0; idx < recipes.size(); idx++) {
            int col = idx % L.gridCols;
            int row = idx / L.gridCols;
            int cx = gridStartX + col * (L.cellSz + L.cellGap);
            int cy = L.gridY + row * (L.cellSz + L.cellGap) - scrollPx;
            if (ScreenChromeRenderer.hit(mouseX, mouseY, cx, cy, L.cellSz, L.cellSz)) {
                CardCraftRecipes.Recipe picked = recipes.get(idx);
                if (picked != null && !picked.cardId().equals(selectedCardId)) {
                    selectedCardId = picked.cardId();
                    matScrollY = 0.0;
                }
                UiSound.click();
                return;
            }
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        Layout L = computeLayout();
        if (ScreenChromeRenderer.hit(mouseX, mouseY, L.rightX, L.topBoxY, L.rightW, L.topBoxH)) {
            recipeScrollY = Mth.clamp(recipeScrollY - scrollY * 20.0, 0.0, recipeMaxScrollY);
            return true;
        }
        if (ScreenChromeRenderer.hit(mouseX, mouseY, L.rightX, L.botBoxY, L.rightW, L.botBoxH)) {
            matScrollY = Mth.clamp(matScrollY - scrollY * 18.0, 0.0, matMaxScrollY);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE
                || (this.minecraft != null && this.minecraft.options.keyInventory.matches(keyCode, scanCode))) {
            UiSound.cancel();
            onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    // ==================================================================
    // 绘图辅助
    // ==================================================================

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
}
