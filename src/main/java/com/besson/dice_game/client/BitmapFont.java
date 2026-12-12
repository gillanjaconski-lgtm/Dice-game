package com.besson.dice_game.client;

import java.util.HashMap;
import java.util.Map;

import com.besson.dice_game.DiceGameMod;
import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;

/**
 * 位图数字字体（经本地脚本 4x 超采样渲染；各字体许可见 {@code THIRD_PARTY_LICENSES.md}）。
 *
 * <ul>
 *   <li>{@link #HP}：荆南波波黑 Bold 1.710（SIL OFL 1.1，纯白遮罩，生命/能量/倒计时数字）</li>
 *   <li>{@link #DMG}：荆南波波黑 Bold 1.710（SIL OFL 1.1，纯白遮罩，伤害与追击伤害数字及负号）</li>
 *   <li>{@link #DICE} / {@link #DICE_W}：荆南波波黑 Bold 1.710（SIL OFL 1.1，攻防与头顶骰点数字：紧凑描边 / 纯白轮廓）</li>
 *   <li>{@link #DICE_KF}：Kenney Future（CC0，{@code tools/gen_kenney_future_dice.py} 渲染，72px 统一高度、
 *       金黄→橙红渐变 + 深色描边，用于地块骰的单骰 / 双骰骰面与总和）</li>
 * </ul>
 *
 * <p>用法：{@code BitmapFont.DICE.draw(g, "6", x, y, 高度, 颜色, 居中?)}</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class BitmapFont {

    public static final BitmapFont HP = new BitmapFont("hp");
    public static final BitmapFont DICE = new BitmapFont("dice");
    public static final BitmapFont DMG = new BitmapFont("dmg");
    /** 纯白字形（110×120 统一画布，骰 6 曝光/发光用） */
    public static final BitmapFont DICE_W = new BitmapFont("dicew");

    /**
     * 地块骰结果数字（0~9，Kenney Future，72px 统一高度、宽度按字形）。
     * 已烘焙渐变与描边，用白色绘制、不要再染色。
     */
    public static final BitmapFont DICE_KF = new BitmapFont("dice_kf");

    /** 是否是本字体支持的字符 */
    private static boolean isGlyph(char c) {
        return (c >= '0' && c <= '9') || c == '-';
    }

    private final String dir;
    private final Map<Character, ResourceLocation> tex = new HashMap<>();
    private final Map<Character, int[]> size = new HashMap<>();

    private BitmapFont(String dir) {
        this.dir = dir;
    }

    /** 清空本字体已缓存的字形原始尺寸（供 F3+T 资源重载后重新读取 PNG 尺寸）。 */
    public void clearCache() {
        size.clear();
    }

    /** 清空全部位图字体实例的尺寸缓存。 */
    public static void clearAllCaches() {
        HP.clearCache();
        DICE.clearCache();
        DMG.clearCache();
        DICE_W.clearCache();
        DICE_KF.clearCache();
    }

    @SubscribeEvent
    public static void onRegisterClientReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) manager -> clearAllCaches());
    }

    private ResourceLocation tex(char c) {
        return tex.computeIfAbsent(c, ch -> ResourceLocation.fromNamespaceAndPath(
                com.besson.dice_game.DiceGameMod.MOD_ID,
                "textures/font/" + dir + "/" + ch + ".png"));
    }


    /** 读 PNG 头取原始尺寸（缓存） */
    private int[] size(char c) {
        int[] s = size.get(c);
        if (s != null) {
            return s;
        }
        s = new int[]{28, 40};
        try {
            var mc = net.minecraft.client.Minecraft.getInstance();
            var opt = mc.getResourceManager().getResource(tex(c));
            if (opt.isPresent()) {
                try (var in = opt.get().open()) {
                    byte[] b = in.readNBytes(24);
                    if (b.length >= 24 && (b[0] & 0xFF) == 0x89) {
                        int w = ((b[16] & 0xFF) << 24) | ((b[17] & 0xFF) << 16) | ((b[18] & 0xFF) << 8) | (b[19] & 0xFF);
                        int h = ((b[20] & 0xFF) << 24) | ((b[21] & 0xFF) << 16) | ((b[22] & 0xFF) << 8) | (b[23] & 0xFF);
                        if (w > 0 && h > 0) {
                            s = new int[]{w, h};
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        size.put(c, s);
        return s;
    }

    /** 文本总宽（按目标高度缩放后） */
    public float width(String text, float height) {
        return width(text, height, 0.06f);
    }

    /** 文本总宽，track 为字间距（相对高度） */
    public float width(String text, float height, float track) {
        float w = 0;
        boolean hasGlyph = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!isGlyph(c)) {
                continue;
            }
            int[] s = size(c);
            // 只计入字形之间的间距，末尾空隙不参与测宽，否则居中绘制会向左偏。
            if (hasGlyph) {
                w += Math.max(1f, height * track);
            }
            w += s[0] * (height / s[1]);
            hasGlyph = true;
        }
        return w;
    }

    /**
     * 绘制数字串。
     *
     * @param y      文字顶部
     * @param height 目标高度（像素）
     * @param color  ARGB
     * @param center true = x 作为中心
     */
    public void draw(GuiGraphics g, String text, float x, float y, float height, int color, boolean center) {
        draw(g, text, x, y, height, color, center, 0.06f);
    }

    /** 带字间距的绘制（track 相对高度，0 = 紧贴） */
    public void draw(GuiGraphics g, String text, float x, float y, float height, int color, boolean center, float track) {
        if (text == null || text.isEmpty() || height <= 0) {
            return;
        }
        float total = width(text, height, track);
        float cx = center ? x - total / 2f : x;
        float a = ((color >>> 24) & 0xFF) / 255f;
        float r = ((color >> 16) & 0xFF) / 255f;
        float gg = ((color >> 8) & 0xFF) / 255f;
        float b = (color & 0xFF) / 255f;

        PoseStack pose = g.pose();
        pose.pushPose();

        float pen = cx;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!isGlyph(c)) {
                continue;
            }
            int[] s = size(c);
            float scale = height / s[1];
            float dw = s[0] * scale;
            int diw = Math.max(1, Math.round(dw));
            int dih = Math.max(1, Math.round(height));
            g.setColor(r, gg, b, a);
            // texW/texH 传目标尺寸 → UV 恰好 0~1，整张字形铺满
            g.blit(tex(c), Math.round(pen), Math.round(y), 0f, 0f, diw, dih, diw, dih);
            g.setColor(1f, 1f, 1f, 1f);
            pen += dw + Math.max(1f, height * track);
        }
        pose.popPose();
    }

    /** 白色便捷绘制 */
    public void draw(GuiGraphics g, String text, float x, float y, float height, boolean center) {
        draw(g, text, x, y, height, 0xFFFFFFFF, center);
    }

    /** 黑字白描边（8 方向偏移一遍白字，再画黑字） */
    public void drawOutlined(GuiGraphics g, String text, float x, float y, float height,
                             int fill, int outline, boolean center) {
        float o = Math.max(1f, height * 0.09f);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                if (dx == 0 && dy == 0) {
                    continue;
                }
                draw(g, text, x + dx * o, y + dy * o, height, outline, center);
            }
        }
        draw(g, text, x, y, height, fill, center);
    }
}
