package com.besson.dice_game.client.chip;

import com.besson.dice_game.Config;
import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ChipCounters;
import com.besson.dice_game.chip.ChipSystem;
import com.besson.dice_game.chip.ChipSystemIcons;
import com.besson.dice_game.seal.SealDef;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

/**
 * 筹码层数 HUD + 印记 HUD + 方块值条（企划 §2 / §3 / §9）。
 *
 * <p><b>层数（疗愈 / 赏金 / 电量）与印记（「重置」…）</b>：贴在技能表盘右侧
 * （技能图标右缘再留 3 像素），图标 + 数字，<b>一列两个、往右排</b>
 * （超过两个就新起一列）；层数为 0 的条目不显示，所以没装对应筹码 / 没攒到印记时
 * 整块 HUD 不存在，不会和技能图标重复占位。</p>
 *
 * <p><b>2026-11-17 用户两条裁定</b>：</p>
 * <ul>
 *   <li>「所有印记也可以和体系一样排版」→ 印记与体系<b>共用同一套网格</b>
 *       （{@link #drawSeals} 接着体系的 index 往后排），排版规则完全一致；</li>
 *   <li>「底部和技能冷却环的底持平，顶部和技能冷却环顶部持平」→ 整个网格下移，
 *       使 2 行时上下都对齐环；精确计算见 {@link #SKILL_TOP}。</li>
 * </ul>
 *
 * {@link SealDef}，源尺寸随定义走（筹码 64×64 / 角色独立图标 32×32），目标一律 8×8。</p>
 *
 * <p><b>方块值条</b>：照 Artifacts「氦气火烈鸟」的做法 —— 贴在饥饿条正上方
 * （原版饥饿条 x = 屏宽/2+10 起、宽 81，顶部 y = 屏高-39），<b>满值时整条半透明（alpha 0.42）</b> ——
 * 企划 2026-11-12 起不再「满了就整条隐藏」，原 {@code block_bar_hide_when_full} 开关已于 2026-11-16 删除。
 * 若装了铁魔法（{@code irons_spellbooks}）这类自带魔力槽的模组，整条再上移
 * {@link #SPELLS_SHIFT} 像素避让（企划 §3「已有其他 HUD 则上移避遮挡」）。</p>
 *
 * <p>偏移量全部走 {@code config/dice_game-client.toml} 的 {@code chip_hud} 段（企划 §9），
 * 改完重进世界即可，不必重编译。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class LayerHud {

    /** 原版饥饿条：左缘 = 屏宽/2 + 10，宽 81，顶部 = 屏高 - 39 */
    private static final int HUNGER_LEFT = 10;
    private static final int HUNGER_WIDTH = 81;
    private static final int HUNGER_TOP = 39;

    /** 方块值条尺寸 */
    private static final int BAR_HEIGHT = 5;
    private static final int BAR_GAP = 2;

    /** 技能图标：边长 20、贴在快捷栏右侧空 4 像素（与 SkillHud 一致） */
    private static final int SKILL_RIGHT = 91 + 4 + 20;

    /**
     * 层数 / 印记网格的「底行基线」距屏幕底边的像素数。
     *
     * <h2>2026-11-17 用户要求：底部对齐技能环底、顶部对齐技能环顶</h2>
     *
     * <p>先把技能冷却环（{@code SkillHud}）的精确几何算清楚：</p>
     *
     * <pre>
     *   SkillHud: SIZE = 20, x = w/2 + 95, y = h - 21
     *   cx = x + SIZE/2  = w/2 + 105
     *   cy = y + SIZE/2  = h - 11
     *   outer = SIZE/2 - 0.5 = 9.5      ← 环的外半径（0.5 是为了让 20×20 的圆不出格）
     *   环顶 = cy - outer = h - 20.5
     *   环底 = cy + outer = h - 1.5
     *   环高 = 2 × outer   = 19
     * </pre>
     *
     * <p>再看本类的网格。{@code row = index % 2}，{@code y = baseY - row * ROW_STEP}，
     * 所以 <b>2 行</b>时：</p>
     *
     * <pre>
     *   第 1 行（row=0，下）顶部 = baseY
     *   第 2 行（row=1，上）顶部 = baseY - ROW_STEP
     *   第 2 行底部 = baseY - ROW_STEP + ICON
     *   2 行总高 = ROW_STEP + ICON = 11 + 8 = 19   ← 正好等于环高 19
     * </pre>
     *
     * <p><b>2 行总高 19 == 环高 19</b>，所以「顶部对齐 + 底部对齐」可以<b>同时</b>满足，
     * 只需把整个网格上下平移，让第 2 行顶部贴住环顶：</p>
     *
     * <pre>
     *   baseY - ROW_STEP = h - 20.5
     *   baseY            = h - 20.5 + 11 = h - 9.5
     * </pre>
     *
     * <p>{@code baseY} 是 {@code int}（{@code blit} 的坐标就是整数），取最近的
     * {@code h - 9}：</p>
     *
     * <pre>
     *   第 2 行顶部 = (h - 9) - 11 = h - 20     ← 环顶 h - 20.5，差 0.5
     *   第 1 行底部 = (h - 9) + 8  = h - 1      ← 环底 h - 1.5，差 0.5
     * </pre>
     *
     * <p>上下各差 0.5 像素 —— 这是「环半径 9.5 是半整数、而图标坐标只能是整数」的
     * 必然结果，视觉上完全看不出来（半像素）。所以本常量从原来的 {@code 21} 改成
     * {@code 9}，即 <b>整体下移 12 像素</b>。</p>
     *
     * <h2>1 行时怎么办（用户要求无法同时满足的场合）</h2>
     *
     * <p>只有 1 个条目时（例如只装了潮涌引擎、体系层数全 0、只有 1 个「重置」印记），
     * {@code row} 恒为 0，条目画在 {@code baseY}：</p>
     *
     * <pre>
     *   单个条目 = h - 9 ~ h - 1（高 ICON = 8）
     *   环       = h - 20.5 ~ h - 1.5（高 19）
     * </pre>
     *
     * <p>底部差 0.5（对齐 ✓），顶部差 11.5 —— <b>单个 8 像素图标在数学上不可能同时
     * 贴住 19 像素环的上下两端</b>。这里选<b>底部对齐</b>，理由：</p>
     *
     * <ul>
     *   <li>底部是「基线」，玩家的视觉参照是快捷栏 / 技能环的下缘，底部对齐更稳；</li>
     *   <li>{@code row=0} 天然就在底行，不需要任何额外分支 —— 一行代码都不用为 1 行
     *       的情况特判，2 行 / 1 行共用同一套公式；</li>
     *   <li>若改成「1 行时垂直居中」，条目会在 2 行 → 1 行的切换瞬间<b>跳一下</b>
     *       （比如用掉最后一个体系层数时），比「底部不动、上面少一行」更扎眼。</li>
     * </ul>
     *
     * <p>所以本常量只改一个值，2 行完美对齐、1 行底部对齐，两种情形都符合用户口径。</p>
     */
    private static final int SKILL_TOP = 9;

    private static final int LAYER_GAP = 3;

    /** 单条层数条目的尺寸 */
    private static final int ICON = 8;
    private static final int COL_STEP = 30;
    private static final int ROW_STEP = 11;

    /** 有铁魔法魔力槽时的额外上移量 */
    private static final int SPELLS_SHIFT = 12;

    private static boolean spellsLoaded;

    private LayerHud() {
    }

    @SubscribeEvent
    public static void onRender(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui) {
            return;
        }
        if (!spellsLoaded) {
            spellsLoaded = ModList.get().isLoaded("irons_spellbooks");
        }
        GuiGraphics g = event.getGuiGraphics();
        int w = mc.getWindow().getGuiScaledWidth();
        int h = mc.getWindow().getGuiScaledHeight();
        drawBlockBar(g, w, h);
        drawLayers(g, mc, w, h);
    }

    /* ---------------- 方块值条 ---------------- */

    /** 满格方块图标（9×9，两格一点） */
    private static final ResourceLocation BLOCK_PIP =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "textures/gui/chip/block_value.png");

    /** 半格方块图标（9×9，表示还剩 1 点） */
    private static final ResourceLocation BLOCK_PIP_HALF =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "textures/gui/chip/block_value_half.png");

    /** 反击层数图标（用户 2026-12-04 提供，文件真实尺寸 16×16）。 */
    private static final ResourceLocation COUNTER_ICON =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "textures/gui/chip/stat_counter.png");
    /** {@link #COUNTER_ICON} 的原始边长，必须与文件真实像素尺寸一致。 */
    private static final int COUNTER_ICON_SIZE = 16;

    /** 单格图标边长（素材原生 9×9） */
    private static final int PIP = 9;

    /** 相邻两格的步进：9 格图标留 1 像素重叠，10 格正好 81 像素 = 饥饿条宽度 */
    private static final int PIP_STEP = 8;

    /** 方块值上限 20 → 两格一点 → 最多 10 格 */
    private static final int PIPS_MAX = 10;

    /**
     * 抖动单次持续时长（毫秒）。
     * <p>用户 2026-11-16 要求「抖动持续 1 次相位切换」——即每次只<b>跳一下</b>、
     * 不是连续位移，所以取 1/10 秒（100ms）作为一次肉眼可辨的「跳动」，
     * 之后整段静止，直到下一个周期开头。
     */
    private static final long JITTER_PHASE_MS = 100L;

    /** 抖动周期（毫秒）：ratio ≤ 25% 时的最短周期 1 秒。 */
    private static final long JITTER_PERIOD_LOW_MS = 1000L;

    /** 抖动周期（毫秒）：25% < ratio ≤ 50% 时频率减半，周期 2 秒。 */
    private static final long JITTER_PERIOD_HIGH_MS = 2000L;

    /** 抖动周期分界（占上限的比例）：≤ 此值用 1 秒周期，否则用 2 秒周期。 */
    private static final float JITTER_RATIO_FAST = 0.25f;

    /** 抖动触发上限（占上限的比例）：超过此值（> 50%）完全不抖动。 */
    private static final float JITTER_RATIO_MAX = 0.50f;

    private static void drawBlockBar(GuiGraphics g, int w, int h) {
        // 企划 2026-11-12：满值不再隐藏，改为降低透明度
        if (!LayerClientState.blockBarVisible(false)) {
            return;
        }
        int x = w / 2 + HUNGER_LEFT + intVal(Config.BLOCK_BAR_DX, 0);
        // 贴在饥饿条正上方一格（原版饥饿条顶边 = 屏高 - 39）
        int y = h - HUNGER_TOP - PIP + 1 + intVal(Config.BLOCK_BAR_DY, 0);
        if (spellsLoaded && bool(Config.HUD_AVOID_SPELLS, true)) {
            y -= SPELLS_SHIFT;
        }
        int cap = Math.max(0, LayerClientState.blockCap);
        int value = Math.max(0, Math.min(LayerClientState.displayedBlock(), cap));
        // 上限 4 → 2 格；上限 9 → 5 格（半格也算一格位置）
        int pips = Math.min(PIPS_MAX, (cap + 1) / 2);
        boolean full = cap > 0 && value >= cap;
        // 低方块值抖动：间歇式「垂直」跳动（用户 2026-11-16 定）。
        //   规则：ratio ≤ 25%       → 周期 1s（最短）
        //         25% < ratio ≤ 50% → 周期 2s（频率降至一半）
        //         ratio > 50%       → 不抖动
        //   每次只在周期开头的 JITTER_PHASE_MS 内偏移，即「跳一下」而非连续抖动。
        //   方向由 X 轴改为 Y 轴（用户：「抖动方向改为上下抖动」）；
        //   幅度去掉极低值 ×2 的加倍，统一 ±1 像素（用户：「抖动幅度变小」）。
        int jitterY = 0;
        float ratio = cap <= 0 ? 0f : (float) value / cap;
        if (cap > 0 && ratio <= JITTER_RATIO_MAX) {
            long period = (ratio <= JITTER_RATIO_FAST) ? JITTER_PERIOD_LOW_MS : JITTER_PERIOD_HIGH_MS;
            long phase = System.currentTimeMillis() % period;
            if (phase < JITTER_PHASE_MS) {
                // 前半段向上、后半段向下，让「跳一下」有方向感
                jitterY = ((phase / (JITTER_PHASE_MS / 2)) % 2 == 0) ? -1 : 1;
            }
        }
        // 满值时整体半透明：GUI 的 blit 不吃 setColor 的 alpha 做混合，
        // 必须显式打开混合并设置颜色渲染器的 alpha。
        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
        if (full) {
            g.setColor(1f, 1f, 1f, 0.42f);
        }
        // ★ 右对齐（2026-11-16 需求）：整条贴住固定右边界，上限增长时新格子往左长。
        //   右边界取「满上限（PIPS_MAX 格）」时的最右一格右缘，所以上限 3（2 格）只占
        //   最右 2 格、上限 5（3 格）占最右 3 格 —— 向左扩展。
        //   基准点必须是固定的，不能用当前 cap 算，否则整条会跟着上限跑，等于没对齐。
        //   PIPS_MAX 格恰好铺满 81 像素，所以右边界与原版饥饿条右缘重合。
        final int rightEdge = x + (PIPS_MAX - 1) * PIP_STEP + PIP;
        final int startX = rightEdge - PIP;
        for (int i = 0; i < pips; i++) {
            // i = 0 是最右一格（扣到最右的点先消失，与饥饿条一致），i 递增往左
            // 抖动只作用在 Y 轴（垂直跳动），X 轴保持右对齐基准不变
            int px = startX - i * PIP_STEP;
            int py = y + jitterY;
            int left = value - i * 2;
            if (left >= 2) {
                g.blit(BLOCK_PIP, px, py, PIP, PIP, 0f, 0f, PIP, PIP, PIP, PIP);
            } else if (left == 1) {
                g.blit(BLOCK_PIP_HALF, px, py, PIP, PIP, 0f, 0f, PIP, PIP, PIP, PIP);
            }
        }
        if (full) {
            g.setColor(1f, 1f, 1f, 1f);
        }
        com.mojang.blaze3d.systems.RenderSystem.disableBlend();
    }

    /* ---------------- 层数 ---------------- */

    private static void drawLayers(GuiGraphics g, Minecraft mc, int w, int h) {
        int dx = intVal(Config.CHIP_HUD_DX, 0);
        int dy = intVal(Config.CHIP_HUD_DY, 0);
        // 有技能表盘就贴在技能图标右边；没有就退回快捷栏右缘，免得留一段空档
        int left = com.besson.dice_game.client.skill.SkillClientState.visible()
                ? SKILL_RIGHT
                : 91;
        int baseX = w / 2 + left + LAYER_GAP + dx;
        int baseY = h - SKILL_TOP + dy;

        // 体系层数与印记<b>共用同一个网格序列</b>（用户 2026-11-17：「所有印记也可以和
        // 体系一样排版」）。index 一路往下传：体系占了 0..N-1，印记接着排 N..。
        // 于是「往右排、一列两个、超过两个新起一列」对两者是同一套规则，
        // 4 个条目时总高仍是 19（2 行），与技能环的对齐关系不因谁出现而变化。
        drawGrid(g, mc, baseX, baseY);
    }

    /**
     * 画印记：按 {@link SealDef#ALL} 的顺序，图标取「触发该印记的物品」，接着体系的
     * index 往后排（用户 2026-11-17：「所有印记都使用触发该印记的物品」）。
     *
     * <p>层数为 0 的印记不占位 —— 与体系条目同一规则，所以没攒到印记时整块 HUD 不存在。</p>
     *
     * <p><b>图标源尺寸</b>必须用 {@link SealDef#iconSize()}：筹码图标 64×64、
     * 角色独立图标 32×32、体系图标 128×128，三者不同，而目标一律缩放到
     * {@link #ICON}（8×8）。</p>
     */
    private static int drawSeals(GuiGraphics g, Minecraft mc, int index, int baseX, int baseY) {
        for (SealDef def : SealDef.ALL) {
            int value = LayerClientState.seal(def.key());
            if (value <= 0) {
                continue;
            }
            // 数字配色（2026-11-17 用户裁定）：临时叠层 / 被动印记白色；
            // 永久加成 / 潜能印记取当前装备角色的职业体系色。
            int color = switch (def.textColor()) {
                case WHITE -> 0xFFFFFFFF;
                case JOB_KIND -> jobKindColor();
            };
            ItemStack chipIconStack = resolveChipSealStack(def);
            if (!chipIconStack.isEmpty()) {
                drawItemIconEntry(g, mc, chipIconStack, formatSealValue(value), index, baseX, baseY, color);
            } else {
                drawIconEntry(g, mc, def.icon(), def.iconSize(), value, index, baseX, baseY, color);
            }
            index++;
        }
        return index;
    }

    /** 画一整套「体系层数 + 印记」网格（快捷栏右侧与角色属性页共用同一套规则）。 */
    private static void drawGrid(GuiGraphics g, Minecraft mc, int baseX, int baseY) {
        int index = 0;
        index = drawEntry(g, mc, ChipSystem.HEAL, LayerClientState.heal, index, baseX, baseY);
        index = drawEntry(g, mc, ChipSystem.BOUNTY, LayerClientState.bounty, index, baseX, baseY);
        // 压力板单列骰点进度，已兑换部分已计入上面的赏金总层数。
        if (LayerClientState.plateProgress >= 0) {
            drawItemIconEntry(g, mc, chipStack(ChipCounters.PLATE_ID),
                    LayerClientState.plateProgress + "/" + ChipCounters.PLATE_STEP, index++, baseX, baseY, 0xFFFFFFFF);
        }
        index = drawEntry(g, mc, ChipSystem.TECH, LayerClientState.charge, index, baseX, baseY);
        index = drawCounterEntry(g, mc, index, baseX, baseY);
        index = drawSeals(g, mc, index, baseX, baseY);
        drawHurryEntry(g, index, baseX, baseY);
    }

    private static final ResourceLocation HURRY_BG_TEX =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "textures/item/card/layer/attr_utility.png");
    private static final ResourceLocation HURRY_ICON_TEX =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "textures/item/card/icon/extra_dice.png");

    /** 追加「疾行」图标条目（功能卡蓝色底 + 额外骰子物品图标，不使用整卡，不显示数字）。 */
    private static int drawHurryEntry(GuiGraphics g, int index, int baseX, int baseY) {
        if (!LayerClientState.hurry) {
            return index;
        }
        int col = index / 2;
        int row = index % 2;
        int x = baseX + col * COL_STEP;
        int y = baseY - row * ROW_STEP;
        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
        g.blit(HURRY_BG_TEX, x, y, ICON, ICON, 0f, 0f, 18, 18, 18, 18);
        g.blit(HURRY_ICON_TEX, x, y, ICON, ICON, 0f, 0f, 53, 53, 53, 53);
        com.mojang.blaze3d.systems.RenderSystem.disableBlend();
        return index + 1;
    }

    /** 压力板装备时即使进度为 0/8 也占一格，普通层数为 0 时不占位。 */
    private static int countGridEntries() {
        int n = 0;
        if (LayerClientState.heal > 0) {
            n++;
        }
        if (LayerClientState.bounty > 0) {
            n++;
        }
        if (LayerClientState.plateProgress >= 0) {
            n++;
        }
        if (LayerClientState.charge > 0) {
            n++;
        }
        if (LayerClientState.counter > 0) {
            n++;
        }
        for (SealDef def : SealDef.ALL) {
            if (LayerClientState.seal(def.key()) > 0) {
                n++;
            }
        }
        if (LayerClientState.hurry) {
            n++;
        }
        return n;
    }

    /**
     * 公开入口：在给定矩形内画与快捷栏右侧<b>同一套</b>「体系层数 + 印记」网格
     * （供「能力提升 → 角色属性」页的技能卡槽右侧空位复用）。
     *
     * <p>网格规则与快捷栏一致：一列两个、超过两个往右新起一列（{@link #COL_STEP} /
     * {@link #ROW_STEP}）。这里做<b>右对齐 + 底对齐</b>：先数出条目数，再把整块贴到矩形
     * 右下角，保证不越出调用方给的范围（调用方通常还会再套一层 scissor 兜底）。</p>
     *
     * @param left   矩形左边界
     * @param top    矩形上边界（网格最高一行不允许高于它）
     * @param right  矩形右边界
     * @param bottom 矩形下边界（网格最低一行贴住它）
     */
    public static void drawLayerGridInRect(GuiGraphics g, int left, int top, int right, int bottom) {
        int n = countGridEntries();
        if (n <= 0) {
            return;
        }
        int cols = (n + 1) / 2;
        // 每格内容宽度 ≈ 图标 8 + 1 + 数字（0.75 倍，最多 4 字 ≈ 18）
        int gridW = cols * COL_STEP;
        int baseX = Math.max(left, right - gridW + (COL_STEP - ICON - 18));
        int baseY = Math.max(top + ROW_STEP, bottom - ICON - 1);
        drawGrid(g, Minecraft.getInstance(), baseX, baseY);
    }

    /**
     * 当前装备角色的职业体系色（供 {@link SealDef.SealTextColor#JOB_KIND} 的印记数字用）。
     *
     * <p>客户端唯一能知道「玩家当前装备的是哪张卡」的镜像就是
     * {@link ChipClientState#roleId}（由 {@code ChipStatePayload} 下发，1 起算）；
     * 体系名走 {@link com.besson.dice_game.config.Skills#kindOf(int)}，
     * 它返回 {@code "DPS"/"SUB"/"MONEY"/"UTIL"}（见 {@code Skills} 常量）。</p>
     *
     * <p>四体系色（用户指定「洋红 / 靛蓝 / 深绿 / 金黄」，具体色值由实装定）：</p>
     * <ul>
     *   <li>主输出 DPS → 洋红 {@code 0xFFFF00FF}</li>
     *   <li>副输出 SUB → 靛蓝 {@code 0xFF4B0082}</li>
     *   <li>钱辅 MONEY → 金黄 {@code 0xFFFFD700}</li>
     *   <li>功能辅 UTIL → 深绿 {@code 0xFF1B5E20}</li>
     * </ul>
     * <p>取不到角色（roleId &lt; 1）时退回白色。</p>
     */
    private static int jobKindColor() {
        int roleId = ChipClientState.roleId;
        if (roleId < 1) {
            return 0xFFFFFFFF;
        }
        String kind = com.besson.dice_game.config.Skills.kindOf(roleId);
        return switch (kind) {
            case com.besson.dice_game.config.Skills.DPS -> 0xFFFF00FF;    // 洋红（主输出）
            case com.besson.dice_game.config.Skills.SUB -> 0xFF4B0082;    // 靛蓝（副输出）
            case com.besson.dice_game.config.Skills.MONEY -> 0xFFFFD700;  // 金黄（钱辅）
            case com.besson.dice_game.config.Skills.UTIL -> 0xFF1B5E20;   // 深绿（功能辅）
            default -> 0xFFFFFFFF;
        };
    }

    /** 画一条（体系图标 + 数字），返回下一个可用序号；层数为 0 时不占位 */
    private static int drawEntry(GuiGraphics g, Minecraft mc, ChipSystem system, int value,
                                 int index, int baseX, int baseY) {
        if (value <= 0) {
            return index;
        }
        ResourceLocation tex = ChipSystemIcons.of(system);
        if (tex != null) {
            drawIconEntry(g, mc, tex, ChipSystemIcons.RAW_SIZE, value, index, baseX, baseY, 0xFFFFFFFF);
        }
        return index + 1;
    }

    /**
     * 画一条（反击图标 + 数字），返回下一个可用序号；层数为 0 时不占位。
     *
     * <p>图标是用户 2026-12-04 提供的 {@code textures/gui/chip/stat_counter.png}（16×16），
     * 排在体系层数之后、印记之前，规则与其它条目完全一致。</p>
     */
    private static int drawCounterEntry(GuiGraphics g, Minecraft mc, int index, int baseX, int baseY) {
        int value = LayerClientState.counter;
        if (value <= 0) {
            return index;
        }
        drawIconEntry(g, mc, COUNTER_ICON, COUNTER_ICON_SIZE, value, index, baseX, baseY, 0xFFFFFFFF);
        return index + 1;
    }

    /**
     * 网格里画一个「图标 + 数字」格子。
     *
     * <p>网格规则（用户 2026-11-17：「hud 是往右排的，一列两个，超过两个就往右新起一列」）：</p>
     *
     * <pre>
     *   col = index / 2;  x = baseX + col * COL_STEP   → 每 2 个往右挪一列
     *   row = index % 2;  y = baseY - row * ROW_STEP   → 一列内第 2 个往上挪一行
     * </pre>
     *
     * <p>所以 index 0 在「第 1 列·下」、1 在「第 1 列·上」、2 在「第 2 列·下」，
     * 依此类推。2 行总高 {@code ROW_STEP + ICON = 19} 正好等于技能环高，
     * 对齐计算见 {@link #SKILL_TOP}。</p>
     *
     * @param tex      图标贴图
     * @param srcSize  贴图的<b>原始边长</b>（正方形）；必须与文件真实像素尺寸一致
     * @param value    显示的层数（调用方保证 &gt; 0）
     * @param textColor 数字颜色（ARGB）。体系条目固定白色；印记按 {@link SealDef.SealTextColor} 取
     */
    /** 解析筹码类印记（如「重置」= tech_surge 合成器）对应的实时筹码物品栈，使 HUD 图标与 BEWLR 新材质同步。 */
    private static ItemStack resolveChipSealStack(SealDef def) {
        if (def.store() != SealDef.SealStore.CHIP || def.icon() == null) {
            return ItemStack.EMPTY;
        }
        String path = def.icon().getPath();
        String prefix = "textures/item/chip/";
        if (!path.startsWith(prefix) || !path.endsWith(".png")) {
            return ItemStack.EMPTY;
        }
        return chipStack(path.substring(prefix.length(), path.length() - 4));
    }

    private static ItemStack chipStack(String chipId) {
        var holder = DiceGameMod.CHIPS.get(chipId);
        return holder == null ? ItemStack.EMPTY : new ItemStack(holder.get());
    }

    /** 以真实物品模型渲染 8×8 图标 + 右侧数字（与 {@link #drawIconEntry} 网格坐标严格对齐）。 */
    private static void drawItemIconEntry(GuiGraphics g, Minecraft mc, ItemStack stack,
                                          String text, int index, int baseX, int baseY, int textColor) {
        int col = index / 2;
        int row = index % 2;
        int x = baseX + col * COL_STEP;
        int y = baseY - row * ROW_STEP;
        float sc = ICON / 16f;
        g.pose().pushPose();
        g.pose().translate(x, y, 0f);
        g.pose().scale(sc, sc, 1f);
        g.renderItem(stack, 0, 0);
        g.pose().popPose();

        g.pose().pushPose();
        g.pose().translate(x + ICON + 1, y + 1, 0f);
        g.pose().scale(0.75f, 0.75f, 1f);
        com.besson.dice_game.client.render.ScreenChromeRenderer.drawOutlinedString(
                g, mc.font, text, 0, 0, textColor, com.besson.dice_game.client.render.ScreenChromeRenderer.INK);
        g.pose().popPose();
    }

    private static void drawIconEntry(GuiGraphics g, Minecraft mc, ResourceLocation tex,
                                      int srcSize, int value, int index, int baseX, int baseY, int textColor) {
        int col = index / 2;
        int row = index % 2;
        int x = baseX + col * COL_STEP;
        int y = baseY - row * ROW_STEP;
        if (tex != null && srcSize > 0) {
            g.blit(tex, x, y, ICON, ICON, 0f, 0f, srcSize, srcSize, srcSize, srcSize);
        }
        String text = formatSealValue(value);
        g.pose().pushPose();
        g.pose().translate(x + ICON + 1, y + 1, 0f);
        g.pose().scale(0.75f, 0.75f, 1f);
        com.besson.dice_game.client.render.ScreenChromeRenderer.drawOutlinedString(
                g, mc.font, text, 0, 0, textColor, com.besson.dice_game.client.render.ScreenChromeRenderer.INK);
        g.pose().popPose();
    }

    /**
     * 印记/层数数字的显示格式（用户 2026-11-19）：超过 1000 用「千/万/亿」简写以省空间，
     * 保留 1 位小数（向下取整到 0.1，避免 1320→1.4千 这类四舍五入虚高，1320 应显示 1.3千）。
     * <ul>
     *   <li>&lt; 1000 → 原样整数（如 999）</li>
     *   <li>≥ 1000 → x.x千（如 1320 → 1.3千）</li>
     *   <li>≥ 1万 → x.x万（如 16582 → 1.6万）</li>
     *   <li>≥ 1亿 → x.x亿</li>
     * </ul>
     * 采用「一位小数、向下取整」，故 1320/1000=1.32 → 1.3；16582/10000=1.6582 → 1.6。
     */
    private static String formatSealValue(int value) {
        if (value < 1000) {
            return Integer.toString(value);
        }
        long v = value;
        // 选单位：亿(1e8) / 万(1e4) / 千(1e3)
        long unit;
        String suffix;
        if (v >= 100_000_000L) {
            unit = 100_000_000L; suffix = "亿";
        } else if (v >= 10_000L) {
            unit = 10_000L; suffix = "万";
        } else {
            unit = 1000L; suffix = "千";
        }
        // 一位小数、向下取整（v/unit 的 10 倍整数部分再除以10）
        long tenths = v * 10L / unit;   // 1320 → 1320*10/1000 = 13 → 1.3
        long whole = tenths / 10L;
        long frac = tenths % 10L;
        return whole + "." + frac + suffix;
    }

    /** 退出世界时清缓存，避免下次进服先闪一帧旧层数 */
    @SubscribeEvent
    public static void onLevelUnload(net.neoforged.neoforge.event.level.LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            LayerClientState.onLevelUnload();
            ChipCooldownClient.clear();
        }
    }

    /* ---------------- 配置兜底 ---------------- */
    private static int intVal(net.neoforged.neoforge.common.ModConfigSpec.IntValue v, int def) {
        try {
            return v.get();
        } catch (Exception e) {
            return def;
        }
    }

    private static boolean bool(net.neoforged.neoforge.common.ModConfigSpec.BooleanValue v, boolean def) {
        try {
            return v.get();
        } catch (Exception e) {
            return def;
        }
    }
}
