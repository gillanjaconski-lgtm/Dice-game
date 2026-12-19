package com.besson.dice_game.client.chip;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.lwjgl.glfw.GLFW;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ChipDef;
import com.besson.dice_game.chip.ChipDefs;
import com.besson.dice_game.chip.ChipItem;
import com.besson.dice_game.chip.ChipStackCount;
import com.besson.dice_game.chip.ChipSystem;
import com.besson.dice_game.chip.ChipText;
import com.besson.dice_game.client.UiSound;
import com.besson.dice_game.client.chip.SkillTextLayout.RichBlock;
import com.besson.dice_game.client.chip.SkillTextLayout.RichRun;
import com.besson.dice_game.client.combat.CombatKeys;
import com.besson.dice_game.client.target.SelectorSettingsPanel;
import com.besson.dice_game.client.render.ScreenChromeRenderer;
import com.besson.dice_game.client.render.CoinAmountRenderer;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.data.RoleCardData;
import com.besson.dice_game.data.RoleCards;
import com.besson.dice_game.data.RoleCurve;
import com.besson.dice_game.data.RoleUpgrades;
import com.besson.dice_game.item.RoleCardItem;
import com.besson.dice_game.net.ChipActionPayload;
import com.besson.dice_game.net.RoleCardEquipPayload;
import com.besson.dice_game.net.RoleCardUnequipPayload;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 能力配置界面（筹码装配 / 角色属性 / 选择器三页签 · 统一像素风格定稿版）。
 *
 * <ul>
 *   <li>紫蓝像素星光底板 + 左上角「能力配置」+ 标准尺寸「筹码装配 / 角色属性 / 选择器」页签 + 右上角放大金币；</li>
 *   <li><b>筹码装配</b>：3–4–3 低清像素阶梯大胶囊（空槽无六齿底纹、仅留简洁中心圆）、无间隙连续体系色像素胶囊点数条、
 *       单选已装配筹码说明框、右上「筹码详情」（体系名 + 分段像素胶囊点数条）、右下放大横向可拖拽未装配背包条 + 圆形操作钮；</li>
 *   <li><b>角色属性</b>：左对齐技能卡大槽 + 角色名与同字号等级同行内联（宽度不足自动换行）、统一 ATK/DEF/HP 单框、
 *       纵向可拖拽/滚轮技能区（突破替换原值灰字删线 + 亮绿新值）、无顶栏全高 Lv.1–Lv.6+突破列表、
 *       MC 像素阶梯胶囊经验条（「下一级所需经验」/ 满级「已达到最高等级」）+ 圆形升级/突破钮。</li>
 *   <li><b>选择器</b>：原小键盘 6 的独立选择器设置界面整栏搬进来（效果牌 / 角色技能两级、每个来源
 *       「视线 / 平面」两格点选 + 父级「默认视线 / 默认平面」批量钮），小键盘 6 直接定位到这一栏。</li>
 * </ul>
 */
public class ChipAssemblyScreen extends Screen {

    /** 3–4–3 每页 10 槽 */
    private static final int POD_PAGE_SIZE = 10;
    private static final int[] POD_ROW_COUNTS = {3, 4, 3};
    private static final double DRAG_THRESHOLD = 4.0;

    /** 由服务端「右键技能卡」打开的入口标记：下一次 init 直接进角色页 */
    public static boolean enterRoleMode;
    /** 由小键盘 6 打开的入口标记：下一次 init 直接进「选择器」栏 */
    public static boolean enterSelectorMode;
    /** 小键盘 6 打开界面的时刻：同一次按键可能紧跟着落到 keyPressed，防止界面被立刻关掉 */
    public static long selectorOpenedAt;
    /** 右键技能卡带来的「待装备」编号（1~30，0 = 无） */
    public static int pendingEquip;
    /** 预览那张卡的等级与潜能（未装备时显示/升级用） */
    public static int pendingLevel = 1;
    public static int pendingPotential;

    private final Player viewer;
    private int page;
    private boolean roleMode;
    /** 「选择器」栏（第三页签） */
    private boolean selectorMode;
    private final SelectorSettingsPanel selectorPanel = new SelectorSettingsPanel();
    private int pending;
    private int previewLevel = 1;
    private int previewPotential;

    /** 筹码页当前选中：筹码 ID 与是否来自已装配槽位 */
    private String selChip;
    private boolean selEquipped;
    /** 最近一次点击的已装配筹码 ID（左下说明框只展示当前点击的已装配筹码） */
    private String selEquippedDetail;

    /** 筹码页：背包横向拖动滚动 & 详情纵向滚动 */
    private double bagScrollX;
    private boolean draggingBag;
    private boolean movedBagDrag;
    private double bagDragStartX;
    private double bagDragStartScroll;
    private double detailScrollY;
    private double detailMaxScrollY;

    /** 角色页：左侧技能区纵向拖动/滚轮 & 右侧 Lv.1-6+突破列表纵向滚动 */
    private double skillScrollY;
    private double skillMaxScrollY;
    private boolean draggingSkill;
    private double skillDragStartY;
    private double skillDragStartScroll;

    private double trackScrollY;
    private double trackMaxScrollY;
    private boolean draggingTrack;
    private double trackDragStartY;
    private double trackDragStartScroll;

    /** 角色页：点击技能卡槽切换右侧为「背包技能卡选择页」（无顶栏，右下圆钮变为「出击」） */
    private boolean roleCardPickerMode;
    private int pickerRoleId;
    private int pickerLevel = 1;
    private int pickerPotential;
    private boolean pickerFromBag;
    private double cardPickerScrollY;
    private double cardPickerMaxScrollY;
    private boolean draggingCardPicker;
    private boolean movedCardPickerDrag;
    private double cardPickerDragStartY;
    private double cardPickerDragStartScroll;

    /** 背包未装配筹码去重项 */
    private record BagChip(String id, int count, ItemStack stack) {
    }

    /** 角色技能卡页面中的技能卡条目（含当前出战卡与背包中持有的技能卡） */
    private record OwnedRoleCard(int roleId, int level, boolean potential, int count, boolean equipped, ItemStack stack) {
    }
    public ChipAssemblyScreen() {
        super(Component.translatable("gui.dice_game.assembly.title"));
        this.viewer = Minecraft.getInstance().player;
    }

    @Override
    protected void init() {
        if (enterSelectorMode) {
            this.selectorMode = true;
            this.roleMode = false;
            enterSelectorMode = false;
        } else if (enterRoleMode) {
            this.roleMode = true;
            this.selectorMode = false;
            enterRoleMode = false;
        }
        this.pending = pendingEquip;
        this.previewLevel = Math.max(1, pendingLevel);
        this.previewPotential = pendingPotential;
        ensureDefaultSelection();
    }

    /** 服务端送来新的「待装备」编号时刷新 */
    public void setPending(int index) {
        setPending(index, pendingLevel, pendingPotential);
    }

    /** 服务端带着预览卡等级/潜能一起刷新 */
    public void setPending(int index, int level, int potential) {
        this.previewLevel = Math.max(1, level);
        this.previewPotential = potential;
        this.pending = index;
        if (index > 0) {
            this.roleMode = true;
            this.selectorMode = false;
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void renderBlurredBackground(float partialTick) {
        // 禁用模糊后处理，保持清晰像素质感
    }

    // ==================================================================
    // 数据读取
    // ==================================================================

    private List<String> equipped() {
        return ChipClientState.equipped;
    }

    private int pages() {
        return Math.max(1, (equipped().size() + POD_PAGE_SIZE - 1) / POD_PAGE_SIZE);
    }

    private String equippedIdAtPage(int slotIdx) {
        int index = page * POD_PAGE_SIZE + slotIdx;
        List<String> list = equipped();
        return index >= 0 && index < list.size() ? list.get(index) : null;
    }

    /** 扫描玩家 36 格背包中的筹码物品，按筹码 ID 去重汇总。 */
    private List<BagChip> collectBagChips() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, ItemStack> samples = new LinkedHashMap<>();
        if (viewer != null) {
            var inv = viewer.getInventory();
            for (int i = 0; i < 36; i++) {
                ItemStack st = inv.getItem(i);
                if (st.isEmpty() || !(st.getItem() instanceof ChipItem item)) {
                    continue;
                }
                String id = item.def().id();
                counts.merge(id, st.getCount(), Integer::sum);
                samples.putIfAbsent(id, st);
            }
        }
        List<BagChip> out = new ArrayList<>(counts.size());
        for (var e : counts.entrySet()) {
            out.add(new BagChip(e.getKey(), e.getValue(), samples.get(e.getKey())));
        }
        return out;
    }
    /** 收集玩家背包中拥有的技能卡（与 RoleEquip.equipByIndex 优先级一致），若已有出战卡则置首标记。 */
    private List<OwnedRoleCard> collectOwnedRoleCards() {
        List<OwnedRoleCard> out = new ArrayList<>();
        if (ChipClientState.equipped() && ChipClientState.roleId >= 1 && ChipClientState.roleId <= RoleCards.count()) {
            int eqId = ChipClientState.roleId;
            var holder = DiceGameMod.ROLE_CARDS.get(RoleCards.id(eqId - 1));
            ItemStack eqStack = holder == null ? ItemStack.EMPTY : new ItemStack(holder.get());
            out.add(new OwnedRoleCard(eqId, Math.max(1, ChipClientState.roleLevel),
                    ChipClientState.rolePotential != 0, 1, true, eqStack));
        }
        if (viewer == null) {
            return out;
        }
        // 按主手 -> 副手 -> 背包槽位顺序汇总，确保每个 roleId 展示的等级/潜能与服务端 equipByIndex 实际装备的那张卡严格一致
        Map<Integer, ItemStack> firstStack = new LinkedHashMap<>();
        Map<Integer, Integer> counts = new LinkedHashMap<>();
        ItemStack main = viewer.getMainHandItem();
        if (!main.isEmpty() && main.getItem() instanceof RoleCardItem rci) {
            firstStack.putIfAbsent(rci.index(), main);
        }
        ItemStack off = viewer.getOffhandItem();
        if (!off.isEmpty() && off.getItem() instanceof RoleCardItem rci) {
            firstStack.putIfAbsent(rci.index(), off);
        }
        var inv = viewer.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty() || !(st.getItem() instanceof RoleCardItem rci)) {
                continue;
            }
            int idx = rci.index();
            if (idx < 1 || idx > RoleCards.count()) {
                continue;
            }
            firstStack.putIfAbsent(idx, st);
            counts.merge(idx, st.getCount(), Integer::sum);
        }
        for (var entry : firstStack.entrySet()) {
            int idx = entry.getKey();
            int cnt = counts.getOrDefault(idx, 1);
            if (cnt <= 0) {
                continue;
            }
            ItemStack st = entry.getValue();
            RoleCardData data = st.getOrDefault(DiceGameMod.ROLE_DATA.get(), RoleCardData.DEFAULT);
            out.add(new OwnedRoleCard(idx, data.level(), data.potential(), cnt, false, st));
        }
        return out;
    }

    /** 打开技能卡选择页时初始化选中项：已装备技能卡时优先选中出战卡（可直接「收回」），否则选待装备/背包首张卡（「出击」）。 */
    private void syncPickerSelection(List<OwnedRoleCard> cards) {
        if (cards.isEmpty()) {
            pickerRoleId = 0;
            pickerFromBag = false;
            return;
        }
        for (OwnedRoleCard c : cards) {
            if (c.roleId() == pickerRoleId && (!c.equipped() == pickerFromBag)) {
                pickerLevel = c.level();
                pickerPotential = c.potential() ? 1 : 0;
                return;
            }
        }
        if (!ChipClientState.equipped() && pending > 0) {
            for (OwnedRoleCard c : cards) {
                if (!c.equipped() && c.roleId() == pending) {
                    selectPickerCard(c);
                    return;
                }
            }
        }
        for (OwnedRoleCard c : cards) {
            if (c.equipped()) {
                selectPickerCard(c);
                return;
            }
        }
        selectPickerCard(cards.get(0));
    }
    private void selectPickerCard(OwnedRoleCard c) {
        pickerRoleId = c.roleId();
        pickerLevel = c.level();
        pickerPotential = c.potential() ? 1 : 0;
        pickerFromBag = !c.equipped();
    }

    private void ensureDefaultSelection() {
        if (selChip != null) {
            if (selEquipped && !equipped().contains(selChip)) {
                selChip = null;
                selEquipped = false;
            }
        }
        if (selEquippedDetail != null && !equipped().contains(selEquippedDetail)) {
            selEquippedDetail = null;
        }
        if (selChip == null) {
            List<BagChip> bag = collectBagChips();
            if (!bag.isEmpty()) {
                selChip = bag.get(0).id();
                selEquipped = false;
            } else if (!equipped().isEmpty()) {
                selChip = equipped().get(0);
                selEquipped = true;
                selEquippedDetail = selChip;
            }
        }
    }

    private int displayId() {
        if (roleCardPickerMode && pickerRoleId > 0) {
            return pickerRoleId;
        }
        return ChipClientState.equipped() ? ChipClientState.roleId : pending;
    }

    private int displayLevel() {
        if (roleCardPickerMode && pickerRoleId > 0) {
            return pickerLevel;
        }
        return ChipClientState.equipped() ? ChipClientState.roleLevel : previewLevel;
    }

    private int displayPotential() {
        if (roleCardPickerMode && pickerRoleId > 0) {
            return pickerPotential;
        }
        return ChipClientState.equipped() ? ChipClientState.rolePotential : previewPotential;
    }
    private String roleName(int id) {
        return id >= 1 && id <= RoleCards.count() ? RoleCards.name(id - 1) : I18n.get("gui.dice_game.assembly.role.unequipped");
    }

    private static ItemStack chipStack(String id) {
        ChipDef def = ChipDefs.byId(id);
        if (def == null) {
            return ItemStack.EMPTY;
        }
        var holder = DiceGameMod.CHIPS.get(def.id());
        return holder == null ? ItemStack.EMPTY : new ItemStack(holder.get());
    }

    private String systemFullReason(ChipDef def) {
        if (def == null || !def.system().restricted()) {
            return null;
        }
        Set<ChipSystem> systems = EnumSet.noneOf(ChipSystem.class);
        for (String id : equipped()) {
            ChipDef d = ChipDefs.byId(id);
            if (d != null && d.system().restricted()) {
                systems.add(d.system());
            }
        }
        if (systems.contains(def.system()) || systems.size() < ChipDefs.MAX_SYSTEMS) {
            return null;
        }
        return I18n.get("gui.dice_game.assembly.chip.system_limit", ChipDefs.MAX_SYSTEMS);
    }

    private boolean canEquipChip(ChipDef def) {
        if (def == null) {
            return false;
        }
        if (ChipClientState.isOverCapacity()) {
            return false;
        }
        if (systemFullReason(def) != null) {
            return false;
        }
        return ChipClientState.pointsFree() >= def.cost();
    }

    // ==================================================================
    // 布局几何（三页统一居中大面板，严格比例与零重叠）
    // ==================================================================

    private record BaseLayout(int px, int py, int pw, int ph,
                              int mastBottom,
                              int tab0X, int tab1X, int tab2X, int tabY, int tabW, int tabH,
                              int leftX, int leftW, int rightX, int rightW,
                              int bodyTop, int bodyBottom) {
    }

    private BaseLayout computeBase() {
        int pw = Mth.clamp((int) (width * 0.86f), 368, 520);
        int ph = Mth.clamp((int) (height * 0.86f), 228, 304);
        int px = (width - pw) / 2;
        int py = (height - ph) / 2;

        int mastH = 30;
        int mastBottom = py + 3 + mastH + 2;

        int tabH = 22;
        int tabW = Mth.clamp(pw / 6, 62, 92);
        int tabGap = 5;
        int tabTotal = tabW * 3 + tabGap * 2;
        int tab0X = px + (pw - tabTotal) / 2;
        int tab1X = tab0X + tabW + tabGap;
        int tab2X = tab1X + tabW + tabGap;
        int tabY = py + 3 + mastH - tabH;

        int pad = 10;
        int colGap = 10;
        int innerW = pw - pad * 2 - colGap;
        int leftW = Math.round(innerW * 0.44f);
        int rightW = innerW - leftW;
        int leftX = px + pad;
        int rightX = leftX + leftW + colGap;

        int bodyTop = mastBottom + 8;
        int bodyBottom = py + ph - pad;

        return new BaseLayout(px, py, pw, ph, mastBottom,
                tab0X, tab1X, tab2X, tabY, tabW, tabH,
                leftX, leftW, rightX, rightW, bodyTop, bodyBottom);
    }

    /** 筹码装配页专属矩形 */
    private record ChipLayout(int podX, int podY, int podW, int podH,
                              int arrowLX, int arrowRX, int arrowY, int arrowW, int arrowH,
                              int socketR, int[][] socketCenters,
                              int ptsLabelY, int ptsBarY, int ptsBarH,
                              int eqDescY, int eqDescH,
                              int detailY, int detailH,
                              int bagX, int bagY, int bagW, int bagH, int bagSlotSz, int bagGap,
                              int orbCx, int orbCy, int orbR) {
    }

    private ChipLayout computeChipLayout(BaseLayout B) {
        int bodyH = B.bodyBottom - B.bodyTop;

        // 左上：3–4–3 像素阶梯筹码大胶囊
        int podW = B.leftW;
        int podH = Mth.clamp(Math.round(bodyH * 0.50f), 86, 122);
        int podX = B.leftX;
        int podY = B.bodyTop;

        int arrowW = 14;
        int arrowH = 26;
        int arrowLX = podX + 5;
        int arrowRX = podX + podW - 5 - arrowW;
        int arrowY = podY + (podH - arrowH) / 2;

        // 3–4–3 槽位坐标
        int availW = podW - arrowW * 2 - 20;
        int availH = podH - 14;
        int maxDiaW = (availW - 3 * 4) / 4;
        int maxDiaH = (availH - 2 * 3) / 3;
        int dia = Mth.clamp(Math.min(maxDiaW, maxDiaH), 18, 32);
        int socketR = dia / 2;
        int hGap = 4;
        int vGap = 3;
        int totalRowsH = dia * 3 + vGap * 2;
        int startY = podY + (podH - totalRowsH) / 2 + socketR;
        int centerX = podX + podW / 2;
        int[][] centers = new int[POD_PAGE_SIZE][2];
        int k = 0;
        for (int row = 0; row < 3; row++) {
            int n = POD_ROW_COUNTS[row];
            int rowW = n * dia + (n - 1) * hGap;
            int rx0 = centerX - rowW / 2 + socketR;
            int ry = startY + row * (dia + vGap);
            for (int c = 0; c < n; c++) {
                centers[k][0] = rx0 + c * (dia + hGap);
                centers[k][1] = ry;
                k++;
            }
        }

        // 左下：无间隙连续体系色点数胶囊条 + 单选已装配说明框（无冗余标题）
        int ptsLabelY = podY + podH + 7;
        int ptsBarY = ptsLabelY + 11;
        int ptsBarH = 12;
        int eqDescY = ptsBarY + ptsBarH + 6;
        int eqDescH = Math.max(32, B.bodyBottom - eqDescY);

        // 右下：放大横向可拖拽背包条 + 圆形像素阶梯操作钮（装配/卸下）
        int orbR = Mth.clamp(bodyH / 8, 22, 30);
        int bottomH = orbR * 2 + 4;
        int bagY = B.bodyBottom - bottomH;
        int bagH = bottomH;
        int orbCx = B.rightX + B.rightW - orbR - 2;
        int orbCy = bagY + bagH / 2;
        int bagX = B.rightX;
        int bagW = Math.max(80, orbCx - orbR - 8 - bagX);
        int bagSlotSz = Mth.clamp(bagH - 12, 28, 44);
        int bagGap = 5;

        // 右上：筹码详情框
        int detailY = B.bodyTop;
        int detailH = Math.max(64, bagY - 8 - detailY);

        return new ChipLayout(podX, podY, podW, podH,
                arrowLX, arrowRX, arrowY, arrowW, arrowH,
                socketR, centers,
                ptsLabelY, ptsBarY, ptsBarH,
                eqDescY, eqDescH,
                detailY, detailH,
                bagX, bagY, bagW, bagH, bagSlotSz, bagGap,
                orbCx, orbCy, orbR);
    }

    /** 角色属性页专属矩形（左栏三段紧邻无缝合框、单横线分割，技能框延伸至 GUI 底部） */
    private record RoleLayout(int leftBottom,
                              int cardX, int cardY, int cardW, int cardH,
                              int infoX, int infoY, int infoW, int infoH,
                              int statDivY, int statY, int statH,
                              int skillDivY, int skillY, int skillH,
                              int trackY, int trackH,
                              int xpY, int xpW, int xpBarY, int xpBarH,
                              int orbCx, int orbCy, int orbR) {
    }

    private RoleLayout computeRoleLayout(BaseLayout B) {
        int bodyH = B.bodyBottom - B.bodyTop;
        // 左栏紧邻向下延伸至 GUI 底边框内沿
        int leftBottom = B.py + B.ph - 3;

        // 左上：延长后的可点击技能卡槽 + 紧邻右侧角色信息（共享统一外框，单竖线分割）
        int cardW = Mth.clamp(Math.round(B.leftW * 0.30f), 42, 58);
        int topBlockH = Math.max(58, Math.round(cardW * 1.30f));
        int cardX = B.leftX + 2;
        int cardY = B.bodyTop + 2;
        int cardH = topBlockH - 2;

        int infoX = cardX + cardW + 2;
        int infoW = Math.max(56, B.leftX + B.leftW - 2 - infoX);
        int infoY = B.bodyTop + 2;
        int infoH = topBlockH - 2;

        // 左中：紧邻上方技能卡与信息区，以单道 2px 横线分割（无重叠边框）
        int statDivY = B.bodyTop + topBlockH;
        int statY = statDivY + 2;
        int statH = 20;

        // 左下：紧邻上方三围栏，以单道 2px 横线分割，向下延伸至 GUI 底部
        int skillDivY = statY + statH;
        int skillY = skillDivY + 2;
        int skillH = Math.max(46, (leftBottom - 2) - skillY);

        // 右下：MC 像素阶梯胶囊经验条 + 圆形操作钮（升级/突破/已突破 或 技能卡页「出击/收回」）
        int orbR = Mth.clamp(bodyH / 8, 22, 30);
        int bottomH = orbR * 2 + 4;
        int xpY = B.bodyBottom - bottomH;
        int orbCx = B.rightX + B.rightW - orbR - 2;
        int orbCy = xpY + bottomH / 2;
        int xpW = Math.max(84, orbCx - orbR - 8 - B.rightX);
        int xpBarH = 14;
        int xpBarY = xpY + bottomH - xpBarH - 12;

        // 右上：无顶栏全高区（常规为 Lv.1–Lv.6+突破列表；点击技能卡槽后切换为背包技能卡网格页）
        int trackY = B.bodyTop;
        int trackH = Math.max(76, xpY - 8 - trackY);

        return new RoleLayout(leftBottom,
                cardX, cardY, cardW, cardH,
                infoX, infoY, infoW, infoH,
                statDivY, statY, statH,
                skillDivY, skillY, skillH,
                trackY, trackH,
                xpY, xpW, xpBarY, xpBarH,
                orbCx, orbCy, orbR);
    }

    // ==================================================================
    // 主渲染
    // ==================================================================

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);
        ensureDefaultSelection();
        BaseLayout B = computeBase();

        // 1) 紫蓝像素星底大面板
        ScreenChromeRenderer.drawStarryLobbyPanel(g, B.px, B.py, B.pw, B.ph);

        // 2) 统一顶栏：左上「能力配置」+ 居中「筹码装配 / 角色属性 / 选择器」页签 + 右上放大金币
        int mastTop = B.py + 3;
        int mastH = B.mastBottom - mastTop - 2;
        g.fill(B.px + 3, mastTop, B.px + B.pw - 3, mastTop + mastH, ScreenChromeRenderer.LOBBY_MAST);
        g.fill(B.px + 3, mastTop + mastH, B.px + B.pw - 3, B.mastBottom, ScreenChromeRenderer.INK);

        // 左上角「能力配置」
        int brandX = B.px + 12;
        int brandY = mastTop + (mastH - 8) / 2;
        g.drawString(font, "✦", brandX, brandY, 0xFFD897FF, true);
        drawFitted(g, getTitle().getString(), brandX + 10, brandY, B.tab0X - brandX - 14, 0xFFE6E4FF, true);

        // 居中三枚页签按钮（激活亮绿黑字、未选粉红白字，底边贴黑分割线）
        drawTabButton(g, I18n.get("key.dice_game.chip_assembly"), B.tab0X, B.tabY, B.tabW, B.tabH, !roleMode && !selectorMode, mouseX, mouseY);
        drawTabButton(g, I18n.get("gui.dice_game.assembly.tab.role"), B.tab1X, B.tabY, B.tabW, B.tabH, roleMode, mouseX, mouseY);
        drawTabButton(g, I18n.get("key.dice_game.target_settings"), B.tab2X, B.tabY, B.tabW, B.tabH, selectorMode, mouseX, mouseY);

        // 右上角放大金币
        CoinAmountRenderer.drawBalanceRight(g, font, B.px + B.pw - 10, mastTop + mastH / 2, ChipClientState.coins);

        // 3) 分页主内容
        if (selectorMode) {
            renderSelectorPage(g, B, mouseX, mouseY);
        } else if (roleMode) {
            renderRolePage(g, B, mouseX, mouseY);
        } else {
            renderChipPage(g, B, mouseX, mouseY);
        }
    }

    private void drawTabButton(GuiGraphics g, String label, int x, int y, int w, int h,
                               boolean active, int mx, int my) {
        boolean hover = ScreenChromeRenderer.hit(mx, my, x, y, w, h);
        int bg = active ? ScreenChromeRenderer.LIME : (hover ? ScreenChromeRenderer.PINK_HI : ScreenChromeRenderer.PINK);
        int fg = active ? ScreenChromeRenderer.LIME_TEXT : ScreenChromeRenderer.TEXT_WHITE;
        g.fill(x, y, x + w, y + h, bg);
        g.fill(x, y, x + w, y + 2, ScreenChromeRenderer.INK);
        g.fill(x, y, x + 2, y + h, ScreenChromeRenderer.INK);
        g.fill(x + w - 2, y, x + w, y + h, ScreenChromeRenderer.INK);
        float scale = fitScale(label, w - 8, 1f);
        ScreenChromeRenderer.drawScaledCentered(g, font, label, x + w * 0.5f, y + h * 0.5f, scale, fg, !active);
    }

    private float fitScale(String text, int maxWidth, float preferred) {
        return Math.min(preferred, Math.max(1, maxWidth) / (float) Math.max(1, font.width(text)));
    }

    /** 给同一行的数值或图标留出空间，返回实际绘制宽度。 */
    private int drawFitted(GuiGraphics g, String text, int x, int y, int maxWidth, int color, boolean shadow) {
        float scale = fitScale(text, maxWidth, 1f);
        ScreenChromeRenderer.drawScaledString(g, font, text, x, y + 4f * (1f - scale), scale, color, shadow);
        return Math.round(font.width(text) * scale);
    }

    // ==================================================================
    // 页签 3：选择器（原小键盘 6 的独立设置界面整栏搬进来）
    // ==================================================================

    private void renderSelectorPage(GuiGraphics g, BaseLayout B, int mx, int my) {
        int x = B.leftX;
        int w = B.rightX + B.rightW - B.leftX;
        int y = B.bodyTop;
        int h = B.bodyBottom - B.bodyTop;
        selectorPanel.render(g, font, x, y, w, h, mx, my);
    }

    // ==================================================================
    // 页签 1：筹码装配
    // ==================================================================

    private void renderChipPage(GuiGraphics g, BaseLayout B, int mx, int my) {
        ChipLayout C = computeChipLayout(B);
        int maxPage = pages() - 1;
        page = Mth.clamp(page, 0, maxPage);

        // 1) 左上：3–4–3 低清像素阶梯筹码大胶囊 + 常驻翻页箭头
        ScreenChromeRenderer.drawPixelCapsule(g, C.podX, C.podY, C.podW, C.podH,
                3, 3, true, true, 0xFF101022, 0xFF07070E);

        boolean canLeft = page > 0;
        boolean canRight = page < maxPage;
        boolean hovL = canLeft && ScreenChromeRenderer.hit(mx, my, C.arrowLX, C.arrowY, C.arrowW, C.arrowH);
        boolean hovR = canRight && ScreenChromeRenderer.hit(mx, my, C.arrowRX, C.arrowY, C.arrowW, C.arrowH);
        int colL = !canLeft ? 0xFF5D607C : (hovL ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.TEXT_WHITE);
        int colR = !canRight ? 0xFF5D607C : (hovR ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.TEXT_WHITE);
        ScreenChromeRenderer.drawScaledCentered(g, font, "<", C.arrowLX + C.arrowW * 0.5f, C.arrowY + C.arrowH * 0.5f, 1.5f, colL, true);
        ScreenChromeRenderer.drawScaledCentered(g, font, ">", C.arrowRX + C.arrowW * 0.5f, C.arrowY + C.arrowH * 0.5f, 1.5f, colR, true);

        // 10 个像素圆槽（空槽严格仅留中心圆，无六齿底纹！）
        for (int i = 0; i < POD_PAGE_SIZE; i++) {
            int cx = C.socketCenters[i][0];
            int cy = C.socketCenters[i][1];
            String id = equippedIdAtPage(i);
            boolean occupied = id != null;
            boolean sel = occupied && selEquipped && id.equals(selChip);
            boolean hov = occupied && ScreenChromeRenderer.hitCircle(mx, my, cx, cy, C.socketR);
            ScreenChromeRenderer.drawChipSocket(g, cx, cy, C.socketR, sel, hov, occupied);
            if (occupied) {
                ItemStack st = chipStack(id);
                if (!st.isEmpty()) {
                    int iconSide = Math.max(12, Math.round((C.socketR - 2) * 1.75f));
                    drawItemFit(g, st, cx - iconSide / 2, cy - iconSide / 2, iconSide);
                    // MC 原版从上往下降的白幕冷却遮罩（按圆槽裁剪）
                    float cdFrac = ChipCooldownClient.progress(id);
                    if (cdFrac > 0.001f) {
                        g.pose().pushPose();
                        g.pose().translate(0f, 0f, 210f);
                        ScreenChromeRenderer.fillPixelCircleCooldownCurtain(g, cx, cy, C.socketR - 2,
                                C.socketR >= 18 ? 2 : 1, cdFrac);
                        g.pose().popPose();
                    }
                    drawStackBadge(g, id, cx - C.socketR + 2, cy - C.socketR + 2, C.socketR * 2 - 4);
                }
            }
        }

        // 2) 左下：点数标签 + 无间隙连续体系色像素胶囊点数条（相同颜色向左合并）
        int totalPts = Math.max(0, ChipClientState.pointsTotal);
        int barMaxPts = Math.max(1, totalPts);
        int usedPts = Math.max(0, ChipClientState.pointsUsed);
        int freePts = ChipClientState.pointsFree();
        boolean overCap = ChipClientState.isOverCapacity();
        String ptsRatio = overCap
                ? I18n.get("gui.dice_game.assembly.chip.over_ratio", usedPts, totalPts, freePts)
                : (usedPts + "/" + totalPts);
        drawFitted(g, I18n.get("gui.dice_game.assembly.chip.points"), B.leftX + 2, C.ptsLabelY,
                B.leftW - 8 - font.width(ptsRatio), overCap ? ScreenChromeRenderer.TEXT_BAD : ScreenChromeRenderer.TEXT_SOFT, false);
        int ptsCol = overCap ? ScreenChromeRenderer.TEXT_BAD
                : (usedPts >= totalPts ? ScreenChromeRenderer.TEXT_GOLD : ScreenChromeRenderer.LIME);
        g.drawString(font, ptsRatio, B.leftX + B.leftW - 2 - font.width(ptsRatio), C.ptsLabelY,
                ptsCol, false);

        Map<Integer, Integer> mergedByColor = new LinkedHashMap<>();
        for (String id : equipped()) {
            ChipDef def = ChipDefs.byId(id);
            if (def == null) {
                continue;
            }
            int col = ScreenChromeRenderer.opaque(def.system().color());
            mergedByColor.merge(col, Math.max(1, def.cost()), Integer::sum);
        }
        List<Integer> unitColors = new ArrayList<>();
        for (var e : mergedByColor.entrySet()) {
            int col = e.getKey();
            int cnt = e.getValue();
            for (int u = 0; u < cnt; u++) {
                unitColors.add(col);
            }
        }
        ScreenChromeRenderer.drawSeamlessPointsBar(g, B.leftX, C.ptsBarY, B.leftW, C.ptsBarH,
                unitColors, barMaxPts, overCap);

        // 3) 左底：已装配筹码说明框（无冗余标题，仅显示当前点击的那一枚已装配筹码）
        ScreenChromeRenderer.drawBox(g, B.leftX, C.eqDescY, B.leftW, C.eqDescH, ScreenChromeRenderer.LOBBY_BOX, ScreenChromeRenderer.INK, 2);
        ScreenChromeRenderer.drawBorder(g, B.leftX + 2, C.eqDescY + 2, B.leftW - 4, C.eqDescH - 4, ScreenChromeRenderer.LOBBY_LINE, 1);
        ChipDef eqDef = selEquippedDetail == null ? null : ChipDefs.byId(selEquippedDetail);
        if (eqDef != null) {
            int tx = B.leftX + 6;
            int ty = C.eqDescY + 5;
            String eqName = ChipText.resolve(eqDef.label());
            String system = ChipText.systemName(eqDef.system());
            // drawCostMeter 的体系名后有 6px 间隔，每段 14px、段间 2px。
            int meterW = font.width(system) + 6 + Math.max(1, eqDef.cost()) * 16 - 2;
            int nameW = B.leftW - 16 - meterW;
            drawFitted(g, trimToWidthScaled(eqName, nameW, 0.8f), tx, ty, nameW, ScreenChromeRenderer.TEXT_GOLD, true);
            ScreenChromeRenderer.drawCostMeter(g, font, B.leftX + B.leftW - 6, ty + 4,
                    system, eqDef.system().color(), eqDef.cost(), true);
            Component desc = ChipText.parse(ChipText.colorSystems(ChipText.resolve(eqDef.desc())));
            int maxLines = Math.max(1, (C.eqDescH - 19) / 10);
            ScreenChromeRenderer.drawWrapped(g, font, desc, tx, ty + 12, B.leftW - 12,
                    ScreenChromeRenderer.TEXT_SOFT, 10, maxLines);
        } else {
            ScreenChromeRenderer.drawWrapped(g, font, I18n.get("gui.dice_game.assembly.chip.equipped_hint"),
                    B.leftX + 6, C.eqDescY + 7, B.leftW - 12, ScreenChromeRenderer.TEXT_MUTED, 10, 2);
        }

        // 4) 右上：筹码详情（无「背包预览」小标签，头部以体系名 + 分段像素胶囊点数条显示）
        ScreenChromeRenderer.drawBox(g, B.rightX, C.detailY, B.rightW, C.detailH, ScreenChromeRenderer.LOBBY_BOX, ScreenChromeRenderer.INK, 2);
        ScreenChromeRenderer.drawBorder(g, B.rightX + 2, C.detailY + 2, B.rightW - 4, C.detailH - 4, ScreenChromeRenderer.LOBBY_LINE, 1);
        int dx = B.rightX + 8;
        int dy = C.detailY + 6;
        g.drawString(font, I18n.get("gui.dice_game.assembly.chip.details"), dx, dy, ScreenChromeRenderer.TEXT_WHITE, true);

        ChipDef selDef = selChip == null ? null : ChipDefs.byId(selChip);
        if (selDef != null) {
            int headY = dy + 13;
            ItemStack st = chipStack(selDef.id());
            ScreenChromeRenderer.drawBox(g, dx, headY, 24, 24, ScreenChromeRenderer.SLOT_BG, ScreenChromeRenderer.INK, 1);
            if (!st.isEmpty()) {
                drawItemFit(g, st, dx + 2, headY + 2, 20);
                float selCdFrac = ChipCooldownClient.progress(selDef.id());
                if (selCdFrac > 0.001f) {
                    int cTop = headY + 2 + Mth.floor(20f * (1f - selCdFrac));
                    g.pose().pushPose();
                    g.pose().translate(0f, 0f, 210f);
                    g.fill(dx + 2, cTop, dx + 22, headY + 22, 0x82FFFFFF);
                    g.pose().popPose();
                }
            }
            String nm = ChipText.resolve(selDef.label());
            drawFitted(g, nm, dx + 28, headY + 2, B.rightW - 44, ScreenChromeRenderer.TEXT_GOLD, true);
            ScreenChromeRenderer.drawCostMeter(g, font, dx + 28, headY + 18,
                    ChipText.systemName(selDef.system()), selDef.system().color(), selDef.cost(), false);
            int cd = ChipCooldownClient.remainSeconds(selDef.id());
            if (cd > 0) {
                String cdTxt = I18n.get("gui.dice_game.assembly.chip.cooldown", cd);
                g.drawString(font, cdTxt, B.rightX + B.rightW - 8 - font.width(cdTxt), dy,
                        ScreenChromeRenderer.TEXT_BAD, false);
            }

            int descTop = headY + 29;
            int descBot = C.detailY + C.detailH - 6;
            int descH = Math.max(18, descBot - descTop);
            Component desc = ChipText.parse(ChipText.colorSystems(ChipText.resolve(selDef.desc())));
            String warn = null;
            int warnCol = ScreenChromeRenderer.TEXT_GOLD;
            if (!selEquipped) {
                if (ChipClientState.isOverCapacity()) {
                    warn = I18n.get("gui.dice_game.assembly.chip.over_capacity", ChipClientState.pointsFree());
                    warnCol = ScreenChromeRenderer.TEXT_BAD;
                } else {
                    String sysFull = systemFullReason(selDef);
                    if (sysFull != null) {
                        warn = sysFull;
                        warnCol = ScreenChromeRenderer.TEXT_BAD;
                    } else if (ChipClientState.pointsFree() < selDef.cost()) {
                        warn = I18n.get("gui.dice_game.assembly.chip.insufficient_points");
                        warnCol = ScreenChromeRenderer.TEXT_GOLD;
                    }
                }
            }
            int wrapW = B.rightW - 20;
            int contentH = measureWrappedHeight(desc, wrapW, 10)
                    + (warn != null ? measureWrappedHeight(warn, wrapW, 10) + 4 : 0);
            detailMaxScrollY = Math.max(0.0, contentH - descH);
            detailScrollY = Mth.clamp(detailScrollY, 0.0, detailMaxScrollY);

            g.enableScissor(dx, descTop, B.rightX + B.rightW - 6, descBot);
            int curY = (int) Math.round(descTop - detailScrollY);
            curY = ScreenChromeRenderer.drawWrapped(g, font, desc, dx, curY, wrapW, ScreenChromeRenderer.TEXT_SOFT, 10, 0);
            if (warn != null) {
                ScreenChromeRenderer.drawWrapped(g, font, warn, dx, curY + 4, wrapW, warnCol, 10, 0);
            }
            g.disableScissor();
            if (detailMaxScrollY > 0.5) {
                ScreenChromeRenderer.drawScrollbarV(g, B.rightX + B.rightW - 6, descTop, 3, descH,
                        (float) detailScrollY, (float) detailMaxScrollY, (float) (descH / (double) contentH));
            }
        } else {
            ScreenChromeRenderer.drawWrapped(g, font, I18n.get("gui.dice_game.assembly.chip.select_hint"),
                    dx, dy + 16, B.rightW - 16, ScreenChromeRenderer.TEXT_MUTED, 10, 3);
        }

        // 5) 右下：放大横向可拖拽未装配背包条（删除冗余标签文字）
        List<BagChip> bag = collectBagChips();
        ScreenChromeRenderer.drawBox(g, C.bagX, C.bagY, C.bagW, C.bagH, ScreenChromeRenderer.LOBBY_BOX, ScreenChromeRenderer.INK, 2);
        ScreenChromeRenderer.drawBorder(g, C.bagX + 2, C.bagY + 2, C.bagW - 4, C.bagH - 4, ScreenChromeRenderer.LOBBY_LINE, 1);

        int stripX = C.bagX + 5;
        int stripW = C.bagW - 10;
        int stripY = C.bagY + (C.bagH - 5 - C.bagSlotSz) / 2;
        double bagContentW = bag.isEmpty() ? 0 : bag.size() * (double) (C.bagSlotSz + C.bagGap) - C.bagGap;
        double bagMaxSc = Math.max(0.0, bagContentW - stripW);
        bagScrollX = Mth.clamp(bagScrollX, 0.0, bagMaxSc);

        if (bag.isEmpty()) {
            String empty = I18n.get("gui.dice_game.assembly.chip.empty");
            ScreenChromeRenderer.drawScaledCentered(g, font, empty, C.bagX + C.bagW * 0.5f, C.bagY + C.bagH * 0.5f,
                    fitScale(empty, stripW, 1f), ScreenChromeRenderer.TEXT_MUTED, false);
        } else {
            g.enableScissor(C.bagX + 3, C.bagY + 3, C.bagX + C.bagW - 3, C.bagY + C.bagH - 3);
            for (int i = 0; i < bag.size(); i++) {
                BagChip bc = bag.get(i);
                int sx = (int) Math.round(stripX + i * (double) (C.bagSlotSz + C.bagGap) - bagScrollX);
                if (sx + C.bagSlotSz < C.bagX || sx > C.bagX + C.bagW) {
                    continue;
                }
                boolean sel = !selEquipped && bc.id().equals(selChip);
                boolean hov = !draggingBag && ScreenChromeRenderer.hit(mx, my, C.bagX, C.bagY, C.bagW, C.bagH)
                        && ScreenChromeRenderer.hit(mx, my, sx, stripY, C.bagSlotSz, C.bagSlotSz);
                int bg = sel ? ScreenChromeRenderer.SLOT_PICKED : (hov ? ScreenChromeRenderer.SLOT_HOVER : ScreenChromeRenderer.SLOT_BG);
                ScreenChromeRenderer.drawBox(g, sx, stripY, C.bagSlotSz, C.bagSlotSz, bg,
                        sel ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.INK, sel ? 2 : 1);
                if (!sel && hov) {
                    ScreenChromeRenderer.drawBorder(g, sx + 1, stripY + 1, C.bagSlotSz - 2, C.bagSlotSz - 2, ScreenChromeRenderer.LIME, 1);
                }
                int iconSide = Math.max(16, C.bagSlotSz - 6);
                int iconX = sx + (C.bagSlotSz - iconSide) / 2;
                int iconY = stripY + (C.bagSlotSz - iconSide) / 2;
                drawItemFit(g, bc.stack(), iconX, iconY, iconSide);
                float bagCdFrac = ChipCooldownClient.progress(bc.id());
                if (bagCdFrac > 0.001f) {
                    int cTop = stripY + 2 + Mth.floor((C.bagSlotSz - 4) * (1f - bagCdFrac));
                    g.pose().pushPose();
                    g.pose().translate(0f, 0f, 210f);
                    g.fill(sx + 2, cTop, sx + C.bagSlotSz - 2, stripY + C.bagSlotSz - 2, 0x82FFFFFF);
                    g.pose().popPose();
                }
                if (bc.count() > 1) {
                    String cnt = "×" + bc.count();
                    ScreenChromeRenderer.drawOutlinedString(g, font, cnt,
                            sx + C.bagSlotSz - font.width(cnt) - 2, stripY + C.bagSlotSz - 9,
                            ScreenChromeRenderer.TEXT_WHITE, ScreenChromeRenderer.INK);
                }
            }
            g.disableScissor();
            if (bagMaxSc > 0.5) {
                ScreenChromeRenderer.drawScrollbarH(g, C.bagX + 5, C.bagY + C.bagH - 5, C.bagW - 10, 3,
                        (float) bagScrollX, (float) bagMaxSc, (float) (stripW / bagContentW));
            }
        }

        // 6) 右下像素阶梯圆形操作钮（装配 / 卸下）
        boolean actionEnabled;
        String orbGlyph;
        String orbLabel;
        int orbBg;
        int orbFg;
        if (selDef != null && selEquipped) {
            actionEnabled = true;
            orbGlyph = "↓";
            orbLabel = I18n.get("gui.dice_game.assembly.chip.remove");
            orbBg = ScreenChromeRenderer.BLUE;
            orbFg = ScreenChromeRenderer.TEXT_WHITE;
        } else {
            actionEnabled = selDef != null && canEquipChip(selDef);
            orbGlyph = "↑";
            orbLabel = I18n.get("gui.dice_game.assembly.chip.equip");
            orbBg = ScreenChromeRenderer.PINK;
            orbFg = ScreenChromeRenderer.TEXT_WHITE;
        }
        ScreenChromeRenderer.drawStraightActionOrb(g, font, C.orbCx, C.orbCy, C.orbR,
                orbGlyph, orbLabel, orbBg, ScreenChromeRenderer.LIME, orbFg, ScreenChromeRenderer.LIME_TEXT,
                mx, my, actionEnabled);
    }

    // ==================================================================
    // 页签 2：角色属性
    // ==================================================================

    private void renderRolePage(GuiGraphics g, BaseLayout B, int mx, int my) {
        RoleLayout R = computeRoleLayout(B);
        List<OwnedRoleCard> ownedCards = roleCardPickerMode ? collectOwnedRoleCards() : List.of();
        if (roleCardPickerMode) {
            syncPickerSelection(ownedCards);
        }
        int roleId = displayId();
        boolean hasRole = roleId >= 1 && roleId <= RoleCards.count();
        int level = displayLevel();
        boolean broken = displayPotential() != 0;

        // 左栏统一无缝外框（顶部技能卡+信息、中间三围、底部技能描述紧邻合一，直达 GUI 底部）
        int leftTotalH = R.leftBottom - B.bodyTop;
        ScreenChromeRenderer.drawBox(g, B.leftX, B.bodyTop, B.leftW, leftTotalH,
                ScreenChromeRenderer.LOBBY_BOX, ScreenChromeRenderer.INK, 2);
        ScreenChromeRenderer.drawBorder(g, B.leftX + 2, B.bodyTop + 2, B.leftW - 4, leftTotalH - 4,
                ScreenChromeRenderer.LOBBY_LINE, 1);

        // 1) 左上：延长后的可点击技能卡槽（点击切换右侧升级页 / 技能卡页面）
        boolean cardHover = ScreenChromeRenderer.hit(mx, my, R.cardX, R.cardY, R.cardW, R.cardH);
        int cardBg = roleCardPickerMode ? ScreenChromeRenderer.SLOT_PICKED
                : (cardHover ? ScreenChromeRenderer.SLOT_HOVER : 0xFF191C30);
        g.fill(R.cardX, R.cardY, R.cardX + R.cardW, R.cardY + R.cardH, cardBg);
        if (roleCardPickerMode) {
            ScreenChromeRenderer.drawBorder(g, R.cardX, R.cardY, R.cardW, R.cardH, ScreenChromeRenderer.LIME, 2);
        } else if (cardHover) {
            ScreenChromeRenderer.drawBorder(g, R.cardX, R.cardY, R.cardW, R.cardH, ScreenChromeRenderer.YELLOW, 1);
        }
        // 技能卡槽与右侧角色信息之间以单道 2px 竖线分割
        g.fill(R.cardX + R.cardW, R.cardY, R.cardX + R.cardW + 2, R.statDivY, ScreenChromeRenderer.INK);
        if (hasRole) {
            var holder = DiceGameMod.ROLE_CARDS.get(RoleCards.id(roleId - 1));
            if (holder != null) {
                int iconSz = Math.min(R.cardW - 8, R.cardH - 12);
                drawItemFit(g, new ItemStack(holder.get()),
                        R.cardX + (R.cardW - iconSz) / 2, R.cardY + (R.cardH - iconSz) / 2, iconSz);
            }
        } else {
            g.drawCenteredString(font, I18n.get("gui.dice_game.assembly.role.slot_empty"), R.cardX + R.cardW / 2,
                    R.cardY + R.cardH / 2 - 4, ScreenChromeRenderer.TEXT_MUTED);
        }

        // 右侧角色信息：角色名 + 同字号等级同行内联（宽度不够自动换行），下方突破状态
        String rName = roleName(roleId);
        String lvStr = hasRole ? I18n.get("gui.dice_game.assembly.role.level", level) : "";
        int ix = R.infoX + 7;
        int iy = R.infoY + 6;
        int availTitleW = R.infoW - 12;
        float titleScale = fitScale(rName, availTitleW, 1.25f);
        int nameW = Math.round(font.width(rName) * titleScale);
        int lvW = Math.round(font.width(lvStr) * titleScale);
        int gapW = 6;
        int nextY;
        if (!lvStr.isEmpty() && nameW + gapW + lvW <= availTitleW) {
            ScreenChromeRenderer.drawScaledString(g, font, rName, ix, iy, titleScale, ScreenChromeRenderer.TEXT_WHITE, true);
            ScreenChromeRenderer.drawScaledString(g, font, lvStr, ix + nameW + gapW, iy, titleScale, ScreenChromeRenderer.TEXT_GOLD, true);
            nextY = iy + Math.round(10 * titleScale) + 4;
        } else {
            ScreenChromeRenderer.drawScaledString(g, font, rName, ix, iy, titleScale, ScreenChromeRenderer.TEXT_WHITE, true);
            nextY = iy + Math.round(10 * titleScale) + 2;
            if (!lvStr.isEmpty()) {
                ScreenChromeRenderer.drawScaledString(g, font, lvStr, ix, nextY, titleScale, ScreenChromeRenderer.TEXT_GOLD, true);
                nextY += Math.round(10 * titleScale) + 3;
            }
        }
        int tagW = 0;
        int tagY = nextY;
        if (hasRole) {
            String stateTag = I18n.get(broken ? "gui.dice_game.assembly.role.unlocked" : "gui.dice_game.assembly.role.locked");
            int tagBg = broken ? 0xFF1F3C1E : 0xFF23253E;
            int tagFg = broken ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.TEXT_MUTED;
            tagW = Math.min(availTitleW - 24, font.width(stateTag) + 10);
            tagY = Math.min(R.infoY + R.infoH - 16, nextY);
            ScreenChromeRenderer.drawBox(g, ix, tagY, tagW, 13, tagBg, ScreenChromeRenderer.INK, 1);
            drawFitted(g, stateTag, ix + 5, tagY + 3, tagW - 10, tagFg, false);
        }

        // 技能卡层数 / 印记：与快捷栏右侧同一套网格，画在技能卡槽右侧（角色信息块）的空位里。
        // 优先放在「突破标签」下方的空白；标签贴着信息块底边时，改放到标签右侧。
        int layLeft = ix;
        int layTop = tagY + 15;
        int layRight = R.infoX + R.infoW - 4;
        int layBottom = R.infoY + R.infoH - 3;
        if (layBottom - layTop < 10) {
            layLeft = ix + tagW + 6;
            layTop = R.infoY + 4;
        }
        g.enableScissor(R.infoX + 1, R.infoY + 1, R.infoX + R.infoW - 1, R.infoY + R.infoH - 1);
        LayerHud.drawLayerGridInRect(g, layLeft, layTop, layRight, layBottom);
        g.disableScissor();

        // 第一道分割横线（紧邻上方技能卡与信息区，消除重叠双边框）
        g.fill(B.leftX + 2, R.statDivY, B.leftX + B.leftW - 2, R.statDivY + 2, ScreenChromeRenderer.INK);

        // 2) 左中：完整命名三围（攻击 / 防御 / 生命）——优先显示服务端真实三围快照
        int pAtk = ChipClientState.hasServerStats ? ChipClientState.playerAtk
                : (LayerClientState.hasServerStats ? LayerClientState.playerAtk
                        : readPlayerAttr(Attributes.ATTACK_DAMAGE, 1));
        int pDef = ChipClientState.hasServerStats ? ChipClientState.playerDef
                : (LayerClientState.hasServerStats ? LayerClientState.playerDef
                        : readPlayerAttr(Attributes.ARMOR, 0));
        int pHp = ChipClientState.hasServerStats ? ChipClientState.playerHp
                : (LayerClientState.hasServerStats ? LayerClientState.playerHp
                        : readPlayerAttr(Attributes.MAX_HEALTH, 20));
        int colW = (B.leftW - 6) / 3;
        float statSc = B.leftW < 192 ? 0.86f : 1.0f;
        float statCy = R.statY + R.statH * 0.5f;
        drawStatCellScaled(g, B.leftX + 3, statCy, colW, I18n.get("gui.dice_game.assembly.stat.attack"),
                String.valueOf(pAtk), ScreenChromeRenderer.PINK_HI, statSc);
        drawStatCellScaled(g, B.leftX + 3 + colW, statCy, colW, I18n.get("gui.dice_game.assembly.stat.defense"),
                String.valueOf(pDef), ScreenChromeRenderer.BLUE_HI, statSc);
        drawStatCellScaled(g, B.leftX + 3 + colW * 2, statCy, colW, I18n.get("gui.dice_game.assembly.stat.health"),
                String.valueOf(pHp), ScreenChromeRenderer.LIME, statSc);

        // 第二道分割横线（紧邻上方三围栏，消除重叠双边框）
        g.fill(B.leftX + 2, R.skillDivY, B.leftX + B.leftW - 2, R.skillDivY + 2, ScreenChromeRenderer.INK);

        // 3) 左下：技能描述区紧邻三围并延伸至 GUI 底部（纵向可拖拽/滚轮，突破改写灰删线+亮绿新值）
        int skPad = 6;
        int skX = B.leftX + skPad;
        int skY = R.skillY + 5;
        int skW = B.leftW - skPad * 2 - 4;
        int skH = Math.max(24, R.skillH - 10);
        if (!hasRole) {
            ScreenChromeRenderer.drawWrapped(g, font, I18n.get("gui.dice_game.assembly.role.slot_hint"),
                    skX, skY, skW, ScreenChromeRenderer.TEXT_MUTED, 10, 4);
            skillMaxScrollY = 0;
        } else {
            List<RichBlock> blocks = SkillTextLayout.buildRoleSkillBlocks(roleId - 1, broken, ScreenChromeRenderer.TEXT_SOFT);
            int contentH = layoutRichBlocks(g, blocks, skX, skY, skW, false);
            skillMaxScrollY = Math.max(0.0, contentH - skH);
            skillScrollY = Mth.clamp(skillScrollY, 0.0, skillMaxScrollY);
            g.enableScissor(B.leftX + 3, R.skillY + 1, B.leftX + B.leftW - 3, R.leftBottom - 3);
            layoutRichBlocks(g, blocks, skX, (int) Math.round(skY - skillScrollY), skW, true);
            g.disableScissor();
            if (skillMaxScrollY > 0.5) {
                ScreenChromeRenderer.drawScrollbarV(g, B.leftX + B.leftW - 6, R.skillY + 3, 3, Math.max(16, R.skillH - 6),
                        (float) skillScrollY, (float) skillMaxScrollY, (float) (skH / (double) contentH));
            }
        }

        // 4) 右上：常规为全高 Lv.1–Lv.6+潜能突破列表；点击技能卡槽后切换为背包技能卡网格页（无顶栏）
        ScreenChromeRenderer.drawBox(g, B.rightX, R.trackY, B.rightW, R.trackH, ScreenChromeRenderer.LOBBY_BOX, ScreenChromeRenderer.INK, 2);
        ScreenChromeRenderer.drawBorder(g, B.rightX + 2, R.trackY + 2, B.rightW - 4, R.trackH - 4, ScreenChromeRenderer.LOBBY_LINE, 1);
        if (roleCardPickerMode) {
            renderRoleCardPickerGrid(g, B, R, ownedCards, mx, my);
        } else {
            int trPad = 5;
            int trX = B.rightX + trPad;
            int trY = R.trackY + trPad;
            int trW = B.rightW - trPad * 2 - 5;
            int trH = R.trackH - trPad * 2;
            if (!hasRole) {
                g.drawCenteredString(font, I18n.get("gui.dice_game.assembly.role.unselected"), B.rightX + B.rightW / 2, R.trackY + R.trackH / 2 - 4,
                        ScreenChromeRenderer.TEXT_MUTED);
                trackMaxScrollY = 0;
            } else {
                RoleUpgrades.Kind kind = RoleUpgrades.kindOf(roleId - 1);
                List<TrackRow> rows = buildTrackRows(roleId - 1, kind, level, broken);
                int totalH = 0;
                for (TrackRow tr : rows) {
                    totalH += rowHeight(tr, trW) + 3;
                }
                if (totalH > 0) {
                    totalH -= 3;
                }
                trackMaxScrollY = Math.max(0.0, totalH - trH);
                trackScrollY = Mth.clamp(trackScrollY, 0.0, trackMaxScrollY);

                g.enableScissor(B.rightX + 3, R.trackY + 3, B.rightX + B.rightW - 3, R.trackY + R.trackH - 3);
                int cy = (int) Math.round(trY - trackScrollY);
                for (TrackRow tr : rows) {
                    int rh = rowHeight(tr, trW);
                    if (cy + rh >= R.trackY && cy <= R.trackY + R.trackH) {
                        int rowBg = tr.unlocked() ? 0xCC19262A : 0xAA121324;
                        int rowBd = tr.unlocked() ? 0xFF3E6A58 : ScreenChromeRenderer.INK;
                        ScreenChromeRenderer.drawBox(g, trX, cy, trW, rh, rowBg, rowBd, 1);
                        if (!tr.unlocked()) {
                            g.setColor(0.55f, 0.55f, 0.62f, 0.85f);
                        }
                        g.blit(tr.icon(), trX + 3, cy + (rh - 14) / 2, 14, 14, 0, 0, 18, 18, 18, 18);
                        if (!tr.unlocked()) {
                            g.setColor(1f, 1f, 1f, 1f);
                        }
                        int txtCol = tr.isBreak()
                                ? (tr.unlocked() ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.TEXT_MUTED)
                                : (tr.unlocked() ? ScreenChromeRenderer.TEXT_SOFT : 0xFF8389A2);
                        ScreenChromeRenderer.drawWrapped(g, font, tr.text(), trX + 20, cy + 4, trW - 24, txtCol, 10, 0);
                    }
                    cy += rh + 3;
                }
                g.disableScissor();
                if (trackMaxScrollY > 0.5) {
                    ScreenChromeRenderer.drawScrollbarV(g, B.rightX + B.rightW - 6, R.trackY + 4, 3, R.trackH - 8,
                            (float) trackScrollY, (float) trackMaxScrollY, (float) (trH / (double) totalH));
                }
            }
        }

        // 5) 右下：MC 像素阶梯胶囊经验条不变；圆形操作钮常规为「升级/突破/已突破」，技能卡页为「出击」
        boolean showingEquipped = roleCardPickerMode ? (!pickerFromBag && ChipClientState.equipped()) : ChipClientState.equipped();
        boolean atCapForBreak = hasRole && !broken && level >= RoleCurve.MAX_LEVEL;
        int curExp = Math.max(0, ChipClientState.roleExp);
        int needExp = broken ? 0 : (atCapForBreak ? RoleCurve.BREAK_EXP
                : (showingEquipped ? Math.max(1, ChipClientState.needExp) : RoleCurve.expToNext(level)));
        int needCoins = broken ? 0 : (atCapForBreak ? RoleCurve.BREAK_COINS
                : (showingEquipped ? Math.max(0, ChipClientState.needCoins) : RoleCurve.coinsToNext(level)));
        float xpRatio = broken ? 1f : (needExp <= 0 ? 1f : Mth.clamp(curExp / (float) needExp, 0f, 1f));

        String xpLeftLabel = I18n.get(broken ? "gui.dice_game.assembly.xp.max"
                : (atCapForBreak ? "gui.dice_game.assembly.xp.breakthrough" : "gui.dice_game.assembly.xp.next"));
        String expNums = hasRole && !broken ? curExp + "/" + needExp : "";
        drawFitted(g, xpLeftLabel, B.rightX + 2, R.xpBarY - 12, R.xpW - 8 - font.width(expNums),
                broken ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.TEXT_SOFT, false);
        if (!expNums.isEmpty()) {
            g.drawString(font, expNums, B.rightX + R.xpW - 2 - font.width(expNums), R.xpBarY - 12,
                    curExp >= needExp ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.TEXT_GOLD, false);
        }

        int barCol = broken ? ScreenChromeRenderer.LIME : (atCapForBreak ? ScreenChromeRenderer.YELLOW : ScreenChromeRenderer.BLUE);
        ScreenChromeRenderer.drawPixelXpBar(g, B.rightX, R.xpBarY, R.xpW, R.xpBarH, xpRatio, barCol);

        boolean isQueen = ChipClientState.isQueen();
        boolean coinLit = Coins.isButtonLit(ChipClientState.coins, needCoins, isQueen);
        boolean coinPay = Coins.canPay(ChipClientState.coins, needCoins, isQueen);

        if (hasRole && !broken) {
            int costY = R.xpBarY + R.xpBarH + 4;
            String needLbl = I18n.get("gui.dice_game.assembly.role.coin_cost");
            int labelW = drawFitted(g, needLbl, B.rightX + 2, costY, R.xpW - 19 - font.width(String.valueOf(needCoins)),
                    ScreenChromeRenderer.TEXT_MUTED, false);
            int cxIcon = B.rightX + 4 + labelW;
            g.blit(CoinAmountRenderer.COIN_TEXTURE, cxIcon, costY - 1, 10, 10, 0, 0, 118, 120, 118, 120);
            int cCol = coinLit ? ScreenChromeRenderer.TEXT_GOLD
                    : (coinPay ? 0xFFFF9E44 : ScreenChromeRenderer.TEXT_BAD);
            g.drawString(font, String.valueOf(needCoins), cxIcon + 13, costY, cCol, true);
        }

        // 右下圆形操作钮：技能卡页点选已装备卡显示「收回」（卸下），点选背包卡显示「出击」（装备）
        if (roleCardPickerMode) {
            if (!pickerFromBag && ChipClientState.equipped() && pickerRoleId == ChipClientState.roleId) {
                ScreenChromeRenderer.drawStraightActionOrb(g, font, R.orbCx, R.orbCy, R.orbR,
                        "↓", I18n.get("gui.dice_game.assembly.role.recall"), ScreenChromeRenderer.BLUE, ScreenChromeRenderer.LIME,
                        ScreenChromeRenderer.TEXT_WHITE, ScreenChromeRenderer.LIME_TEXT,
                        mx, my, true);
            } else {
                boolean canDeploy = pickerFromBag && pickerRoleId >= 1 && pickerRoleId <= RoleCards.count();
                ScreenChromeRenderer.drawStraightActionOrb(g, font, R.orbCx, R.orbCy, R.orbR,
                        "▶", I18n.get("gui.dice_game.assembly.role.deploy"), ScreenChromeRenderer.YELLOW, ScreenChromeRenderer.LIME,
                        ScreenChromeRenderer.LIME_TEXT, ScreenChromeRenderer.LIME_TEXT,
                        mx, my, canDeploy);
            }
        } else {
            boolean canAction = hasRole && !broken && curExp >= needExp && coinLit;
            String orbGlyph = broken ? "✓" : (atCapForBreak ? "✦" : "↑");
            String orbLabel = I18n.get(broken ? "gui.dice_game.assembly.role.max"
                    : (atCapForBreak ? "gui.dice_game.assembly.role.breakthrough" : "gui.dice_game.assembly.role.level_up"));
            int orbFill = broken ? 0xFF213C24 : (atCapForBreak ? ScreenChromeRenderer.YELLOW : ScreenChromeRenderer.PINK);
            int orbText = broken ? ScreenChromeRenderer.LIME : (atCapForBreak ? ScreenChromeRenderer.LIME_TEXT : ScreenChromeRenderer.TEXT_WHITE);
            if (broken) {
                ScreenChromeRenderer.drawStraightActionOrb(g, font, R.orbCx, R.orbCy, R.orbR,
                        orbGlyph, orbLabel, orbFill, orbFill, orbText, orbText,
                        -9999, -9999, true);
            } else {
                ScreenChromeRenderer.drawStraightActionOrb(g, font, R.orbCx, R.orbCy, R.orbR,
                        orbGlyph, orbLabel, orbFill, ScreenChromeRenderer.LIME, orbText, ScreenChromeRenderer.LIME_TEXT,
                        mx, my, canAction);
            }
        }
    }

    /** 右侧背包技能卡网格页（参考角色选择页右侧，无顶部筛选/详情栏）。 */
    private void renderRoleCardPickerGrid(GuiGraphics g, BaseLayout B, RoleLayout R,
                                          List<OwnedRoleCard> cards, int mx, int my) {
        int pad = 5;
        int gridX = B.rightX + pad;
        int gridY = R.trackY + pad;
        int gridW = B.rightW - pad * 2 - 5;
        int gridH = R.trackH - pad * 2;
        if (cards.isEmpty()) {
            g.drawCenteredString(font, I18n.get("gui.dice_game.assembly.role.empty"), B.rightX + B.rightW / 2, R.trackY + R.trackH / 2 - 4,
                    ScreenChromeRenderer.TEXT_MUTED);
            cardPickerMaxScrollY = 0;
            return;
        }
        int cols = 3;
        int gap = 5;
        int tileW = Math.max(36, (gridW - gap * (cols - 1)) / cols);
        int tileH = Math.round(tileW * 1.18f);
        int rows = (cards.size() + cols - 1) / cols;
        int totalH = rows * tileH + Math.max(0, rows - 1) * gap;
        cardPickerMaxScrollY = Math.max(0.0, totalH - gridH);
        cardPickerScrollY = Mth.clamp(cardPickerScrollY, 0.0, cardPickerMaxScrollY);

        g.enableScissor(B.rightX + 3, R.trackY + 3, B.rightX + B.rightW - 3, R.trackY + R.trackH - 3);
        for (int i = 0; i < cards.size(); i++) {
            OwnedRoleCard c = cards.get(i);
            int row = i / cols;
            int col = i % cols;
            int tx = gridX + col * (tileW + gap);
            int ty = (int) Math.round(gridY + row * (tileH + gap) - cardPickerScrollY);
            if (ty + tileH < R.trackY || ty > R.trackY + R.trackH) {
                continue;
            }
            boolean sel = (c.roleId() == pickerRoleId && (!c.equipped() == pickerFromBag));
            boolean hov = !draggingCardPicker
                    && ScreenChromeRenderer.hit(mx, my, B.rightX, R.trackY, B.rightW, R.trackH)
                    && ScreenChromeRenderer.hit(mx, my, tx, ty, tileW, tileH);
            int bg = sel ? ScreenChromeRenderer.SLOT_PICKED : (hov ? ScreenChromeRenderer.SLOT_HOVER : ScreenChromeRenderer.SLOT_BG);
            ScreenChromeRenderer.drawBox(g, tx, ty, tileW, tileH, bg,
                    sel ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.INK, sel ? 2 : 1);
            if (!sel && hov) {
                ScreenChromeRenderer.drawBorder(g, tx + 1, ty + 1, tileW - 2, tileH - 2, ScreenChromeRenderer.LIME, 1);
            }

            // 卡面图标
            int nameBarH = 12;
            int iconBoxH = Math.max(18, tileH - nameBarH - 6);
            int iconSz = Math.min(tileW - 10, iconBoxH - 4);
            if (!c.stack().isEmpty()) {
                drawItemFit(g, c.stack(), tx + (tileW - iconSz) / 2, ty + 4 + (iconBoxH - iconSz) / 2, iconSz);
            }

            // 左上角 Lv.X 轻描边标签（z=200 确保位于物品图标之上）
            String lvTag = I18n.get("gui.dice_game.assembly.role.level", c.level()) + (c.potential() ? "✦" : "");
            g.pose().pushPose();
            g.pose().translate(tx + 3, ty + 3, 200f);
            g.pose().scale(0.72f, 0.72f, 1f);
            ScreenChromeRenderer.drawOutlinedString(g, font, lvTag, 0, 0,
                    c.potential() ? ScreenChromeRenderer.TEXT_GOLD : ScreenChromeRenderer.TEXT_WHITE, ScreenChromeRenderer.INK);
            g.pose().popPose();

            // 当前出战卡右上角标「出战」
            if (c.equipped()) {
                String eqTag = I18n.get("gui.dice_game.assembly.role.active");
                float sc = fitScale(eqTag, tileW - 11 - Math.round(font.width(lvTag) * 0.72f), 0.68f);
                int bw = Math.round(font.width(eqTag) * sc) + 4;
                int bh = 9;
                int bx = tx + tileW - bw - 2;
                int by = ty + 2;
                g.pose().pushPose();
                g.pose().translate(0f, 0f, 200f);
                g.fill(bx, by, bx + bw, by + bh, ScreenChromeRenderer.BLUE);
                g.pose().translate(bx + 2, by + 2, 1f);
                g.pose().scale(sc, sc, 1f);
                g.drawString(font, eqTag, 0, 0, ScreenChromeRenderer.TEXT_WHITE, false);
                g.pose().popPose();
            } else if (c.count() > 1) {
                String cnt = "×" + c.count();
                float sc = 0.72f;
                g.pose().pushPose();
                g.pose().translate(tx + tileW - 3 - Math.round(font.width(cnt) * sc), ty + tileH - nameBarH - 8, 200f);
                g.pose().scale(sc, sc, 1f);
                ScreenChromeRenderer.drawOutlinedString(g, font, cnt, 0, 0,
                        ScreenChromeRenderer.TEXT_WHITE, ScreenChromeRenderer.INK);
                g.pose().popPose();
            }

            // 底部居中角色名
            int nameTop = ty + tileH - nameBarH - 1;
            g.fill(tx + 2, nameTop, tx + tileW - 2, ty + tileH - 2, 0xAA0E101E);
            float nameSc = 0.80f;
            String nm = trimToWidthScaled(RoleCards.name(c.roleId() - 1), tileW - 6, nameSc);
            ScreenChromeRenderer.drawScaledCentered(g, font, nm,
                    tx + tileW * 0.5f, nameTop + (nameBarH - 1) * 0.5f, nameSc,
                    sel ? ScreenChromeRenderer.LIME : ScreenChromeRenderer.TEXT_SOFT, false);
        }
        g.disableScissor();
        if (cardPickerMaxScrollY > 0.5) {
            ScreenChromeRenderer.drawScrollbarV(g, B.rightX + B.rightW - 6, R.trackY + 4, 3, R.trackH - 8,
                    (float) cardPickerScrollY, (float) cardPickerMaxScrollY, (float) (gridH / (double) totalH));
        }
    }

    private record TrackRow(ResourceLocation icon, String text, boolean unlocked, boolean isBreak) {
    }

    private List<TrackRow> buildTrackRows(int roleIdx, RoleUpgrades.Kind kind, int level, boolean broken) {
        List<TrackRow> out = new ArrayList<>(7);
        for (int lv = 1; lv <= RoleCurve.MAX_LEVEL; lv++) {
            String raw = RoleUpgrades.textAt(roleIdx, kind, lv);
            String txt = I18n.get("gui.dice_game.assembly.track.level", lv,
                    raw == null || raw.isBlank() ? I18n.get("gui.dice_game.assembly.track.base") : raw);
            out.add(new TrackRow(ChipUi.tex("dice_" + lv + ".png"), txt, level >= lv, false));
        }
        String pot = SkillTextLayout.resolvePotentialRaw(roleIdx);
        String potTxt = I18n.get("gui.dice_game.assembly.track.breakthrough",
                pot.isBlank() ? I18n.get("gui.dice_game.assembly.track.unlock") : pot);
        out.add(new TrackRow(ChipUi.tex("potential.png"), potTxt, broken, true));
        return out;
    }

    private int rowHeight(TrackRow tr, int trW) {
        int textH = measureWrappedHeight(tr.text(), Math.max(24, trW - 24), 10);
        return Math.max(20, textH + 7);
    }

    private void drawStatCellScaled(GuiGraphics g, int x, float cy, int w,
                                    String label, String val, int valCol, float scale) {
        int labelW = font.width(label) + font.width(" ");
        int rawTotal = labelW + font.width(val);
        scale = Math.min(scale, (w - 2f) / rawTotal);
        float totalW = rawTotal * scale;
        float sx = x + (w - totalW) * 0.5f;
        float sy = cy - 4f * scale;
        g.pose().pushPose();
        g.pose().translate(sx, sy, 0f);
        g.pose().scale(scale, scale, 1f);
        g.drawString(font, label, 0, 0, ScreenChromeRenderer.TEXT_MUTED, false);
        g.drawString(font, val, labelW, 0, valCol, true);
        g.pose().popPose();
    }

    private int readPlayerAttr(net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attr, int fallback) {
        if (viewer == null) {
            return fallback;
        }
        try {
            var inst = viewer.getAttribute(attr);
            return inst == null ? fallback : Math.max(0, (int) Math.round(inst.getValue()));
        } catch (Exception e) {
            return fallback;
        }
    }

    /**
     * 用字体的富文本折行保留英文单词边界、技能颜色和突破删除线。
     *
     * @return 总像素高度
     */
    private int layoutRichBlocks(GuiGraphics g, List<RichBlock> blocks, int x, int startY, int maxW, boolean draw) {
        int curY = startY;
        int lineH = 10;
        for (RichBlock blk : blocks) {
            var text = Component.literal(blk.prefix()).withStyle(Style.EMPTY.withColor(blk.prefixColor() & 0xFFFFFF));
            for (RichRun run : blk.runs()) {
                text.append(Component.literal(run.text()).withStyle(Style.EMPTY
                        .withColor(run.color() & 0xFFFFFF).withStrikethrough(run.strike())));
            }
            for (var line : font.split(text, maxW)) {
                if (draw) {
                    g.drawString(font, line, x, curY, ScreenChromeRenderer.TEXT_SOFT, false);
                }
                curY += lineH;
            }
            curY += 4;
        }
        return Math.max(lineH, curY - startY);
    }

    private int measureWrappedHeight(String text, int maxW, int lineH) {
        if (text == null || text.isEmpty() || maxW <= 8) {
            return 0;
        }
        return font.split(Component.literal(text), maxW).size() * lineH;
    }

    private int measureWrappedHeight(Component text, int maxW, int lineH) {
        return ScreenChromeRenderer.wrappedLines(font, text, maxW) * lineH;
    }

    private String trimToWidthScaled(String text, int maxW, float scale) {
        int rawMax = Math.max(8, Math.round(maxW / scale));
        if (font.width(text) <= rawMax) {
            return text;
        }
        return font.plainSubstrByWidth(text, Math.max(6, rawMax - font.width("…"))) + "…";
    }

    private void drawItemFit(GuiGraphics g, ItemStack stack, int x, int y, int size) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0f);
        float s = size / 16f;
        g.pose().scale(s, s, 1f);
        g.renderItem(stack, 0, 0);
        g.pose().popPose();
    }

    private void drawStackBadge(GuiGraphics g, String chipId, int x, int y, int size) {
        if (chipId == null || !ChipStackCount.isStackable(chipId)) {
            return;
        }
        int n = ChipStackClient.of(chipId);
        if (n <= 0) {
            return;
        }
        ChipDef def = ChipDefs.byId(chipId);
        int color = def == null ? 0xFFFFFFFF : ScreenChromeRenderer.opaque(def.system().color());
        String txt = n > 99 ? "99" : String.valueOf(n);
        float sc = Math.max(0.6f, size / 24f);
        g.pose().pushPose();
        g.pose().translate(x + size - 1, y + size - 1, 200f);
        g.pose().scale(sc, sc, 1f);
        g.pose().translate(-font.width(txt), -8f, 0f);
        ScreenChromeRenderer.drawOutlinedString(g, font, txt, 0, 0, color, ScreenChromeRenderer.INK);
        g.pose().popPose();
    }

    // ==================================================================
    // 输入处理
    // ==================================================================

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button != 0) {
            // 若玩家将能力配置打开键改绑到鼠标非左键（右键/中键/侧键等），再次按下直接关闭界面
            if (CombatKeys.matchesMouse(CombatKeys.CHIP_ASSEMBLY, button)) {
                this.onClose();
                return true;
            }
            return super.mouseClicked(mx, my, button);
        }
        BaseLayout B = computeBase();

        // 顶栏页签切换
        if (ScreenChromeRenderer.hit(mx, my, B.tab0X, B.tabY, B.tabW, B.tabH)) {
            if (roleMode || selectorMode) {
                UiSound.click();
                roleMode = false;
                selectorMode = false;
                roleCardPickerMode = false;
            }
            return true;
        }
        if (ScreenChromeRenderer.hit(mx, my, B.tab1X, B.tabY, B.tabW, B.tabH)) {
            if (!roleMode) {
                UiSound.click();
                roleMode = true;
                selectorMode = false;
                skillScrollY = 0;
                trackScrollY = 0;
            }
            return true;
        }
        if (ScreenChromeRenderer.hit(mx, my, B.tab2X, B.tabY, B.tabW, B.tabH)) {
            if (!selectorMode) {
                UiSound.click();
                selectorMode = true;
                roleMode = false;
                roleCardPickerMode = false;
            }
            return true;
        }

        boolean handled;
        if (selectorMode) {
            handled = selectorPanel.mouseClicked(mx, my, button) || super.mouseClicked(mx, my, button);
        } else if (roleMode) {
            handled = clickRolePage(B, mx, my);
        } else {
            handled = clickChipPage(B, mx, my);
        }
        // 极端情况：若打开键被改绑到鼠标左键，仅在未点中任何界面控件时才关闭，避免阻断界面交互
        if (!handled && CombatKeys.matchesMouse(CombatKeys.CHIP_ASSEMBLY, button)) {
            this.onClose();
            return true;
        }
        return handled;
    }

    private boolean clickChipPage(BaseLayout B, double mx, double my) {
        ChipLayout C = computeChipLayout(B);

        // 翻页箭头
        if (page > 0 && ScreenChromeRenderer.hit(mx, my, C.arrowLX, C.arrowY, C.arrowW, C.arrowH)) {
            UiSound.click();
            page--;
            return true;
        }
        if (page < pages() - 1 && ScreenChromeRenderer.hit(mx, my, C.arrowRX, C.arrowY, C.arrowW, C.arrowH)) {
            UiSound.click();
            page++;
            return true;
        }

        // 3–4–3 已装配筹码圆槽
        for (int i = 0; i < POD_PAGE_SIZE; i++) {
            int cx = C.socketCenters[i][0];
            int cy = C.socketCenters[i][1];
            if (ScreenChromeRenderer.hitCircle(mx, my, cx, cy, C.socketR)) {
                String id = equippedIdAtPage(i);
                UiSound.click();
                if (id != null) {
                    selChip = id;
                    selEquipped = true;
                    selEquippedDetail = id;
                    detailScrollY = 0;
                } else {
                    selEquippedDetail = null;
                }
                return true;
            }
        }

        // 右下圆形操作钮（装配 / 卸下）
        if (ScreenChromeRenderer.hitCircle(mx, my, C.orbCx, C.orbCy, C.orbR)) {
            ChipDef def = selChip == null ? null : ChipDefs.byId(selChip);
            if (def != null) {
                if (selEquipped) {
                    UiSound.cancel();
                    PacketDistributor.sendToServer(new ChipActionPayload("unequip", selChip));
                    if (selChip.equals(selEquippedDetail)) {
                        selEquippedDetail = null;
                    }
                    selEquipped = false;
                } else if (canEquipChip(def)) {
                    UiSound.confirm();
                    PacketDistributor.sendToServer(new ChipActionPayload("equip", selChip));
                    selEquipped = true;
                    selEquippedDetail = selChip;
                }
            }
            return true;
        }

        // 横向可拖拽未装配背包条
        if (ScreenChromeRenderer.hit(mx, my, C.bagX, C.bagY, C.bagW, C.bagH)) {
            draggingBag = true;
            movedBagDrag = false;
            bagDragStartX = mx;
            bagDragStartScroll = bagScrollX;
            return true;
        }
        return false;
    }

    private boolean clickRolePage(BaseLayout B, double mx, double my) {
        RoleLayout R = computeRoleLayout(B);

        // 点击延长后的技能卡槽：切换右侧升级页 <-> 背包技能卡页面
        if (ScreenChromeRenderer.hit(mx, my, R.cardX, R.cardY, R.cardW, R.cardH)) {
            UiSound.click();
            roleCardPickerMode = !roleCardPickerMode;
            if (roleCardPickerMode) {
                cardPickerScrollY = 0;
                syncPickerSelection(collectOwnedRoleCards());
            }
            skillScrollY = 0;
            return true;
        }

        // 右下圆形操作钮：技能卡页为「收回 / 出击」；常规升级页为「升级 / 突破」
        if (ScreenChromeRenderer.hitCircle(mx, my, R.orbCx, R.orbCy, R.orbR)) {
            if (roleCardPickerMode) {
                if (!pickerFromBag && ChipClientState.equipped() && pickerRoleId == ChipClientState.roleId) {
                    UiSound.cancel();
                    PacketDistributor.sendToServer(new RoleCardUnequipPayload());
                    pickerRoleId = 0;
                    pickerFromBag = false;
                    skillScrollY = 0;
                    trackScrollY = 0;
                } else if (pickerFromBag && pickerRoleId >= 1 && pickerRoleId <= RoleCards.count()) {
                    UiSound.confirm();
                    PacketDistributor.sendToServer(new RoleCardEquipPayload(pickerRoleId));
                    roleCardPickerMode = false;
                    pickerRoleId = 0;
                    pickerFromBag = false;
                    skillScrollY = 0;
                    trackScrollY = 0;
                }
                return true;
            }
            int roleId = displayId();
            if (roleId >= 1 && displayPotential() == 0) {
                int lv = displayLevel();
                String targetArg = ChipClientState.equipped() ? "" : String.valueOf(pending);
                boolean isQueen = ChipClientState.isQueen();
                if (lv < RoleCurve.MAX_LEVEL) {
                    int needExp = ChipClientState.equipped() ? Math.max(1, ChipClientState.needExp) : RoleCurve.expToNext(lv);
                    int needCoins = ChipClientState.equipped() ? Math.max(0, ChipClientState.needCoins) : RoleCurve.coinsToNext(lv);
                    if (ChipClientState.roleExp >= needExp && Coins.canPay(ChipClientState.coins, needCoins, isQueen)) {
                        UiSound.confirm();
                        PacketDistributor.sendToServer(new ChipActionPayload("upgrade", targetArg));
                    } else {
                        UiSound.cancel();
                    }
                } else {
                    if (ChipClientState.roleExp >= RoleCurve.BREAK_EXP
                            && Coins.canPay(ChipClientState.coins, RoleCurve.BREAK_COINS, isQueen)) {
                        UiSound.confirm();
                        PacketDistributor.sendToServer(new ChipActionPayload("break", targetArg));
                    } else {
                        UiSound.cancel();
                    }
                }
            }
            return true;
        }

        // 左下技能框按住拖动滚动
        if (ScreenChromeRenderer.hit(mx, my, B.leftX, R.skillY, B.leftW, R.skillH)) {
            draggingSkill = true;
            skillDragStartY = my;
            skillDragStartScroll = skillScrollY;
            return true;
        }

        // 右上：技能卡网格页支持点击选卡与纵向拖动；升级页支持纵向拖动
        if (ScreenChromeRenderer.hit(mx, my, B.rightX, R.trackY, B.rightW, R.trackH)) {
            if (roleCardPickerMode) {
                draggingCardPicker = true;
                movedCardPickerDrag = false;
                cardPickerDragStartY = my;
                cardPickerDragStartScroll = cardPickerScrollY;
            } else {
                draggingTrack = true;
                trackDragStartY = my;
                trackDragStartScroll = trackScrollY;
            }
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (selectorMode) {
            if (selectorPanel.mouseDragged(mx, my)) {
                return true;
            }
            return super.mouseDragged(mx, my, button, dx, dy);
        }
        if (button == 0) {
            if (draggingBag) {
                double delta = mx - bagDragStartX;
                if (Math.abs(delta) > DRAG_THRESHOLD) {
                    movedBagDrag = true;
                }
                bagScrollX = bagDragStartScroll - delta;
                return true;
            }
            if (draggingSkill) {
                skillScrollY = Mth.clamp(skillDragStartScroll - (my - skillDragStartY), 0.0, skillMaxScrollY);
                return true;
            }
            if (draggingTrack) {
                trackScrollY = Mth.clamp(trackDragStartScroll - (my - trackDragStartY), 0.0, trackMaxScrollY);
                return true;
            }
            if (draggingCardPicker) {
                double delta = my - cardPickerDragStartY;
                if (Math.abs(delta) > DRAG_THRESHOLD) {
                    movedCardPickerDrag = true;
                }
                cardPickerScrollY = Mth.clamp(cardPickerDragStartScroll - delta, 0.0, cardPickerMaxScrollY);
                return true;
            }
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (selectorMode) {
            selectorPanel.mouseReleased();
            return super.mouseReleased(mx, my, button);
        }
        if (button == 0) {
            if (draggingBag) {
                boolean wasDrag = movedBagDrag;
                draggingBag = false;
                movedBagDrag = false;
                if (!wasDrag) {
                    BaseLayout B = computeBase();
                    ChipLayout C = computeChipLayout(B);
                    List<BagChip> bag = collectBagChips();
                    int stripX = C.bagX + 5;
                    int stripY = C.bagY + (C.bagH - 5 - C.bagSlotSz) / 2;
                    for (int i = 0; i < bag.size(); i++) {
                        int sx = (int) Math.round(stripX + i * (double) (C.bagSlotSz + C.bagGap) - bagScrollX);
                        if (ScreenChromeRenderer.hit(mx, my, sx, stripY, C.bagSlotSz, C.bagSlotSz)) {
                            UiSound.click();
                            selChip = bag.get(i).id();
                            selEquipped = false;
                            detailScrollY = 0;
                            break;
                        }
                    }
                }
                return true;
            }
            if (draggingCardPicker) {
                boolean wasDrag = movedCardPickerDrag;
                draggingCardPicker = false;
                movedCardPickerDrag = false;
                if (!wasDrag) {
                    BaseLayout B = computeBase();
                    RoleLayout R = computeRoleLayout(B);
                    if (ScreenChromeRenderer.hit(mx, my, B.rightX, R.trackY, B.rightW, R.trackH)) {
                        List<OwnedRoleCard> cards = collectOwnedRoleCards();
                        int pad = 5;
                        int gridX = B.rightX + pad;
                        int gridY = R.trackY + pad;
                        int gridW = B.rightW - pad * 2 - 5;
                        int cols = 3;
                        int gap = 5;
                        int tileW = Math.max(36, (gridW - gap * (cols - 1)) / cols);
                        int tileH = Math.round(tileW * 1.18f);
                        for (int i = 0; i < cards.size(); i++) {
                            int row = i / cols;
                            int col = i % cols;
                            int tx = gridX + col * (tileW + gap);
                            int ty = (int) Math.round(gridY + row * (tileH + gap) - cardPickerScrollY);
                            if (ScreenChromeRenderer.hit(mx, my, tx, ty, tileW, tileH)) {
                                UiSound.click();
                                selectPickerCard(cards.get(i));
                                skillScrollY = 0;
                                break;
                            }
                        }
                    }
                }
                return true;
            }
            draggingSkill = false;
            draggingTrack = false;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (selectorMode) {
            if (selectorPanel.mouseScrolled(mx, my, sy)) {
                return true;
            }
            return super.mouseScrolled(mx, my, sx, sy);
        }
        BaseLayout B = computeBase();
        if (!roleMode) {
            ChipLayout C = computeChipLayout(B);
            if (ScreenChromeRenderer.hit(mx, my, C.bagX, C.bagY, C.bagW, C.bagH)) {
                bagScrollX -= (sx != 0 ? sx : sy) * (C.bagSlotSz + C.bagGap) * 0.8;
                return true;
            }
            if (ScreenChromeRenderer.hit(mx, my, B.rightX, C.detailY, B.rightW, C.detailH) && detailMaxScrollY > 0.5) {
                detailScrollY = Mth.clamp(detailScrollY - sy * 14.0, 0.0, detailMaxScrollY);
                return true;
            }
        } else {
            RoleLayout R = computeRoleLayout(B);
            if (ScreenChromeRenderer.hit(mx, my, B.leftX, R.skillY, B.leftW, R.skillH) && skillMaxScrollY > 0.5) {
                skillScrollY = Mth.clamp(skillScrollY - sy * 14.0, 0.0, skillMaxScrollY);
                return true;
            }
            if (ScreenChromeRenderer.hit(mx, my, B.rightX, R.trackY, B.rightW, R.trackH)) {
                if (roleCardPickerMode && cardPickerMaxScrollY > 0.5) {
                    cardPickerScrollY = Mth.clamp(cardPickerScrollY - sy * 18.0, 0.0, cardPickerMaxScrollY);
                    return true;
                }
                if (!roleCardPickerMode && trackMaxScrollY > 0.5) {
                    trackScrollY = Mth.clamp(trackScrollY - sy * 16.0, 0.0, trackMaxScrollY);
                    return true;
                }
            }
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        // 小键盘 6：再按一次关闭（与「按 6 打开并定位到选择器栏」对称）。
        // 同一次按键可能既被按键事件拿去开界面、又落到这里的 keyPressed，所以刚打开的那一下不关。
        if (keyCode == GLFW.GLFW_KEY_KP_6) {
            if (System.currentTimeMillis() - selectorOpenedAt > 250L) {
                this.onClose();
            }
            return true;
        }
        if (this.roleMode && keyCode == GLFW.GLFW_KEY_U) {
            if (ChipClientState.equipped()) {
                UiSound.cancel();
                PacketDistributor.sendToServer(new RoleCardUnequipPayload());
            }
            return true;
        }
        // 能力配置打开键（默认 G，读取真实 KeyMapping 支持改绑）：再次按下直接关闭界面。
        if (CombatKeys.matchesKey(CombatKeys.CHIP_ASSEMBLY, keyCode, scanCode)) {
            this.onClose();
            return true;
        }
        if (this.minecraft != null && this.minecraft.options.keyInventory.matches(keyCode, scanCode)) {
            this.onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }
}
