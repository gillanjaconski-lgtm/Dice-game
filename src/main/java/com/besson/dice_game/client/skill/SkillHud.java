package com.besson.dice_game.client.skill;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.client.ArenaSound;
import com.besson.dice_game.client.chip.ChipClientState;
import com.besson.dice_game.data.RoleCards;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

/**
 * 技能表盘（§135 起，§159 改成三环程序绘制）。
 *
 * <p>按用户 m16366 的裁定重做：</p>
 * <ul>
 *   <li><b>外圈白环</b>：主动技能冷却，黑幕扇形随冷却推进而<b>消退</b>；</li>
 *   <li><b>内圈黄圆</b>：本技能自身持续时间（如小狐狸追击 90s）——<b>黄圆本身扇形消退、
 *       没有黑幕</b>（用户 m16546）；</li>
 *   <li><b>内圈浅蓝圆</b>：副技能（潜能突破主动）冷却，实心圆 + 黑幕扇形，与黄圆互斥；</li>
 *   <li><b>不显示数字</b>（用户要求去掉秒数）；</li>
 *   <li>主动技能就绪时留<b>空白环</b>，并叠加<b>静态</b>边缘金色发光（无浮动、无脉动），
 *       环内正中再画当前装备技能卡的<b>物品图标</b>层
 *       （{@code textures/item/role/icon/<role_id>.png}，不叠卡面底图）；</li>
 * </ul>
 *
 * <p>全部用 `fill` 逐像素画，不依赖秒表贴图：贴图缩放会糊、还会被 F6 布局和
 * 不同 GUI 尺寸拉变形。20×20 的圆盘每帧只有几百次像素判断，开销可忽略。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class SkillHud {

    /** 和快捷栏格子一样大（原版快捷栏格子 20×20）。 */
    private static final int SIZE = 20;
    /** 快捷栏宽 182，贴在它右边空 4 像素。 */
    private static final int HOTBAR_HALF = 91;
    private static final int GAP = 4;

    /** 外环厚度（像素）。 */
    private static final int RING = 2;

    private static final int WHITE = 0xFFF2F6FA;
    /** 黄圆：自身持续时间 */
    private static final int YELLOW = 0xFFFFD75E;
    /** 浅蓝圆：副技能冷却 */
    private static final int LIGHT_BLUE = 0xFF7FD8FF;
    /** 黑幕：盖在「还在走」的那部分扇区上 */
    private static final int SHADE = 0xC0101418;
    /** 就绪时的边缘金色发光 */
    private static final int GOLD_GLOW = 0x66FFD75E;

    /**
     * 金色发光的固定透明度（0x00~0xFF）。
     * <p>2026-11-16 用户确认「发光也静态」——原脉动区间为 0x33~0x66，这里取上界 0x66，
     * 与 {@link #GOLD_GLOW} 自带的 alpha 位一致。若觉得太亮可降到 0x4D（区间中值）。
     */
    private static final int GLOW_ALPHA = 0x66;

    /**
     * 技能卡<b>图标/物品层</b>贴图（{@code textures/item/role/icon/<role_id>.png}）的原始边长：
     * 30 张全部 32×32（透明底，只画这一层，<b>不叠</b>卡面底图
     * {@code textures/item/role/base/<role_id>.png}）。
     */
    private static final int ROLE_ICON_TEX = 32;

    /** 图标层贴图缓存：下标 = {@link RoleCards} 的 0 起索引，按需生成。 */
    private static final ResourceLocation[] ROLE_ICONS = new ResourceLocation[RoleCards.count()];
    /** 贴图是否存在（0 = 未检查，1 = 有，-1 = 没有）——缺图时不画，免得出现紫黑「缺失贴图」。 */
    private static final byte[] ROLE_ICON_STATE = new byte[RoleCards.count()];

    /** 清空贴图和缺图缓存；资源热重载（F3+T）后会按新资源重新探测。 */
    public static void clearRoleIconCache() {
        java.util.Arrays.fill(ROLE_ICONS, null);
        java.util.Arrays.fill(ROLE_ICON_STATE, (byte) 0);
    }

    private SkillHud() {
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        SkillClientState.clear();
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (!SkillClientState.visible()) {
            return;
        }
        boolean becameReady = SkillClientState.takeReadyPending();
        if (SkillClientState.remain > 0) {
            SkillClientState.remain--;
            if (SkillClientState.remain == 0) {
                becameReady = true;
            }
        }
        if (SkillClientState.durRemain > 0) {
            SkillClientState.durRemain--;
        }
        if (SkillClientState.subRemain > 0) {
            SkillClientState.subRemain--;
        }
        if (becameReady) {
            playReady();
        }
    }

    private static void playReady() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            return;
        }
        mc.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                (SoundEvent) DiceGameMod.SND_SKILL_READY.get(), 1f,
                0.85f * ArenaSound.MASTER_VOLUME));
    }

    @SubscribeEvent
    public static void onRender(RenderGuiEvent.Post event) {
        if (!SkillClientState.visible()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui) {
            return;
        }
        GuiGraphics g = event.getGuiGraphics();
        int w = mc.getWindow().getGuiScaledWidth();
        int hgt = mc.getWindow().getGuiScaledHeight();

        // 2026-11-16 用户要求：就绪动画删去上下浮动，只留黄色发光。
        // 所以这里不再计算 bob，图标固定在原位。
        int x = w / 2 + HOTBAR_HALF + GAP;
        int y = hgt - 22 + 1;

        double cx = x + SIZE / 2.0;
        double cy = y + SIZE / 2.0;
        double outer = SIZE / 2.0 - 0.5;
        double inner = outer - RING;

        // 0) 外沿 1px 附着纯黑像素轮廓（提升亮场景边缘锐度）
        drawRing(g, cx, cy, outer, outer + 1.0, 0xE0090914);
        // 1) 外环：白环
        drawRing(g, cx, cy, inner, outer, WHITE);
        // 2) 就绪 → 静态金色发光（画在外黑边之外，不遮挡白环）
        if (SkillClientState.ready()) {
            drawRing(g, cx, cy, outer + 0.8, outer + 2.2, (GLOW_ALPHA << 24) | (GOLD_GLOW & 0xFFFFFF));
        }
        float cd = SkillClientState.progress();
        if (cd > 0f) {
            drawArc(g, cx, cy, inner, outer, cd, SHADE);
        }

        // 4) 内圈：黄（持续时间）或浅蓝（副技能冷却），互斥
        double discR = inner - 1.0;
        if (SkillClientState.durTotal > 0 && SkillClientState.durRemain > 0) {
            // 用户 m16546：黄圆表示「持续时间」，应当是黄圆本身扇形消退，
            // 不留黑幕——所以只画「剩余比例」那段实心扇形，不铺底、不压暗。
            drawArc(g, cx, cy, 0, discR, SkillClientState.durProgress(), YELLOW);
        } else if (SkillClientState.subTotal > 0 && SkillClientState.subRemain > 0
                && !SkillClientState.ready()) {
            // 主动转完就不再显示副技能（用户 m16366）；副技能是「冷却」，
            // 保持「实心圆 + 黑幕扇形消退」的旧表现。
            drawDisc(g, cx, cy, discR, LIGHT_BLUE);
            drawArc(g, cx, cy, 0, discR, SkillClientState.subProgress(), SHADE);
        }

        // 5) 就绪 → 环内正中画当前装备技能卡的物品图标层（不叠卡面底图）；
        //    冷却中、未装备技能卡都不画（冷却中的显示保持原样）。
        if (SkillClientState.ready()) {
            drawEquippedRoleIcon(g, mc, cx, cy, inner);
        }
    }

    /**
     * 在冷却环内部正中画当前装备技能卡的<b>物品图标</b>层：
     * {@code textures/item/role/icon/<role_id>.png}（32×32、透明底）。
     *
     * <p>只画图标层，<b>不画</b>卡面底图 {@code textures/item/role/base/<role_id>.png}。</p>
     *
     * <p>边长按「整个方形（连同透明留白）的四个角都落在白环内沿之内」来算：
     * 半对角线 = 边长 / √2 ≤ 内沿半径 {@code inner}，所以图标既压不到白环，
     * 更压不到就绪时画在最外圈之外的金色发光描边。</p>
     *
     * <p>未装备技能卡（{@link ChipClientState#equipped()} 为 false 或 roleId 越界）、
     * 贴图缺失时都不画。</p>
     */
    private static void drawEquippedRoleIcon(GuiGraphics g, Minecraft mc,
                                             double cx, double cy, double inner) {
        if (!ChipClientState.equipped()) {
            return;
        }
        int roleId = ChipClientState.roleId;   // 1 起算，0 = 没装备
        if (roleId < 1 || roleId > RoleCards.count()) {
            return;
        }
        ResourceLocation tex = roleIcon(mc, roleId - 1);
        if (tex == null) {
            return;
        }
        // 略微放大（贴近内环直径，抵消 32x32 图标自带留白，使图标至少一角贴着内环）
        int size = (int) Math.round(inner * 1.85);
        if (size <= 0) {
            return;
        }
        int ix = (int) Math.round(cx - size / 2.0);
        int iy = (int) Math.round(cy - size / 2.0);
        g.blit(tex, ix, iy, size, size, 0f, 0f,
                ROLE_ICON_TEX, ROLE_ICON_TEX, ROLE_ICON_TEX, ROLE_ICON_TEX);
    }

    /** 取技能卡图标层贴图（带缓存）；贴图不存在时返回 {@code null}。 */
    private static ResourceLocation roleIcon(Minecraft mc, int index) {
        ResourceLocation rl = ROLE_ICONS[index];
        if (rl == null) {
            rl = ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID,
                    "textures/item/role/icon/" + RoleCards.id(index) + ".png");
            ROLE_ICONS[index] = rl;
        }
        byte state = ROLE_ICON_STATE[index];
        if (state == 0) {
            state = mc.getResourceManager().getResource(rl).isPresent() ? (byte) 1 : (byte) -1;
            ROLE_ICON_STATE[index] = state;
        }
        return state > 0 ? rl : null;
    }

    /* ---------------- 绘制原语 ---------------- */

    private static void drawDisc(GuiGraphics g, double cx, double cy, double r, int color) {
        int x0 = (int) Math.floor(cx - r);
        int y0 = (int) Math.floor(cy - r);
        int x1 = (int) Math.ceil(cx + r);
        int y1 = (int) Math.ceil(cy + r);
        for (int py = y0; py < y1; py++) {
            for (int px = x0; px < x1; px++) {
                double dx = px + 0.5 - cx;
                double dy = py + 0.5 - cy;
                if (dx * dx + dy * dy <= r * r) {
                    g.fill(px, py, px + 1, py + 1, color);
                }
            }
        }
    }

    private static void drawRing(GuiGraphics g, double cx, double cy, double rIn, double rOut, int color) {
        int x0 = (int) Math.floor(cx - rOut);
        int y0 = (int) Math.floor(cy - rOut);
        int x1 = (int) Math.ceil(cx + rOut);
        int y1 = (int) Math.ceil(cy + rOut);
        for (int py = y0; py < y1; py++) {
            for (int px = x0; px < x1; px++) {
                double dx = px + 0.5 - cx;
                double dy = py + 0.5 - cy;
                double d2 = dx * dx + dy * dy;
                if (d2 <= rOut * rOut && d2 >= rIn * rIn) {
                    g.fill(px, py, px + 1, py + 1, color);
                }
            }
        }
    }

    /**
     * 从 12 点顺时针画一段扇环，覆盖「剩余比例」{@code fraction} 的那部分。
     *
     * @param fraction 1.0 = 整圈都盖（刚开始冷却）；0 = 不盖（冷却结束）
     */
    private static void drawArc(GuiGraphics g, double cx, double cy,
                                double rIn, double rOut, float fraction, int color) {
        if (fraction <= 0f) {
            return;
        }
        if (fraction >= 1f) {
            drawRing(g, cx, cy, rIn, rOut, color);
            return;
        }
        double limit = fraction * Math.PI * 2.0;
        int x0 = (int) Math.floor(cx - rOut);
        int y0 = (int) Math.floor(cy - rOut);
        int x1 = (int) Math.ceil(cx + rOut);
        int y1 = (int) Math.ceil(cy + rOut);
        for (int py = y0; py < y1; py++) {
            for (int px = x0; px < x1; px++) {
                double dx = px + 0.5 - cx;
                double dy = py + 0.5 - cy;
                double d2 = dx * dx + dy * dy;
                if (d2 > rOut * rOut || d2 < rIn * rIn) {
                    continue;
                }
                double ang = Math.atan2(dx, -dy);   // 0 = 12 点，顺时针为正
                if (ang < 0) {
                    ang += Math.PI * 2;
                }
                if (ang <= limit) {
                    g.fill(px, py, px + 1, py + 1, color);
                }
            }
        }
    }
}
