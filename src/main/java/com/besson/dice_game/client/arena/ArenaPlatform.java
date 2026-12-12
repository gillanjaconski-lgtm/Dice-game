package com.besson.dice_game.client.arena;

import com.besson.dice_game.battle.BattleState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.util.HashMap;
import java.util.Map;

/**
 * 星斗场「脚下平台」：纯 2D 直贴原版方块贴图。
 *
 * <p>取脚下方块状态 → 找它的侧面贴图（没有就退回同名贴图）→ 用 GUI 四边形一行行贴上去。
 * 这样用的是原版材质，但没有 3D 模型在界面里旋转，观感是横版 2D 地台。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class ArenaPlatform {

    /** 平台横向格数：两侧各 13 格，中间会自然接上 */
    private static final int COLS = 9;
    /** 竖向 4 行：表层 + 两层中间 + 深层 */
    private static final int ROWS = 4;

    /** 方块 → 贴图路径缓存（含兜底结果） */
    private static final Map<Block, ResourceLocation> TEX = new HashMap<>();
    private static final ResourceLocation MISSING =
            ResourceLocation.withDefaultNamespace("textures/block/stone.png");

    private ArenaPlatform() {
    }

    /** 响应 F3+T / 资源包切换重载：清空方块贴图路径缓存。 */
    public static void clearCache() {
        TEX.clear();
    }

    /**
     * 画「双方共用」的一整条平台：横贯整个界面，位置只跟布局基线走，不跟实体移动。
     *
     * @param feetY 平台第一行的顶边（像素）
     * @param tile  单格边长（像素）
     * @param width 界面宽度（像素）
     */
    public static void drawField(GuiGraphics g, BattleState S, float feetY, float tile, int width) {
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        if (level == null || tile < 2f || width <= 0) {
            return;
        }
        BlockPos origin;
        try {
            origin = S.atkEntity != null ? S.atkEntity.blockPosition() : BlockPos.containing(width / 2f, 0, 0);
        } catch (Exception e) {
            origin = BlockPos.containing(width / 2f, 0, 0);
        }
        float bright = ambientBrightness(level, origin);
        BlockState[] column = sampleColumn(level, origin);
        int cols = (int) Math.ceil(width / tile) + 2;
        float left = -(cols * tile - width) / 2f;
        int mid = cols / 2;
        com.mojang.blaze3d.systems.RenderSystem.setShaderColor(bright, bright, bright, 1f);
        try {
            for (int layer = ROWS - 1; layer >= 0; layer--) {
                BlockState base = column[Math.min(layer, column.length - 1)];
                if (base == null) {
                    continue;
                }
                for (int i = 0; i < cols; i++) {
                    BlockState cur = accent(level, base, origin, i - mid, layer);
                    drawCell(g, cur, left + i * tile, feetY + layer * tile, tile);
                }
            }
        } finally {
            com.mojang.blaze3d.systems.RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        }
    }

    /**
     * 取平台锚点处的环境亮度（0..1），用于给地面贴图做 tint，让地台随世界明暗变化。
     *
     * <p>用原版 {@code Level.getMaxLocalRawBrightness(BlockPos)}（0..15，考虑方块光与天空光），
     * 映射到 {@code [LOW, 1]}：世界越暗地面越暗，但保留一个亮度下限避免全黑看不见。
     * 拿不到坐标时退化为满亮（1.0），与旧行为一致。</p>
     */
    private static float ambientBrightness(Level level, BlockPos pos) {
        try {
            int raw = level.getMaxLocalRawBrightness(pos);   // 0..15
            float b = raw / 15.0f;
            // 亮度下限 0.45：夜晚/洞穴里地面仍有体感，不会全黑
            return Math.max(0.45f, Math.min(1.0f, b));
        } catch (Exception e) {
            return 1f;
        }
    }

    /**
     * 画一侧的 2D 平台。
     *
     * @param cx    平台中心 X（像素）
     * @param feetY 脚底 Y（像素，平台第一行的顶边）
     * @param tile  单格边长（像素）
     */
    public static void draw(GuiGraphics g, BattleState S, String who, float cx, float feetY, float tile) {
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        if (level == null || tile < 2f) {
            return;
        }
        BlockPos origin;
        try {
            origin = "atk".equals(who) && S.atkEntity != null ? S.atkEntity.blockPosition()
                    : S.defEntity != null ? S.defEntity.blockPosition() : BlockPos.containing(cx, 0, 0);
        } catch (Exception e) {
            origin = BlockPos.containing(cx, 0, 0);
        }
        BlockState[] column = sampleColumn(level, origin);
        float left = cx - COLS * tile / 2f;
        int half = COLS / 2;

        for (int layer = ROWS - 1; layer >= 0; layer--) {
            BlockState base = column[Math.min(layer, column.length - 1)];
            if (base == null) {
                continue;
            }
            for (int i = 0; i < COLS; i++) {
                BlockState cur = accent(level, base, origin, i - half, layer);
                drawCell(g, cur, left + i * tile, feetY + layer * tile, tile);
            }
        }
    }

    /** 单格：直接贴 16×16 的原版方块贴图 */
    private static void drawCell(GuiGraphics g, BlockState st, float x, float y, float size) {
        if (st == null) {
            return;
        }
        ResourceLocation tex = textureOf(st.getBlock());
        // 多画 1px：相邻格互相压边，消除取整留下的 1px 黑缝
        int cell = Math.round(size);
        g.blit(tex, Math.round(x), Math.round(y), cell + 1, cell + 1,
                0f, 0f, 16, 16, 16, 16);
    }

    /** xxx_side.png → xxx.png → stone.png */
    private static ResourceLocation textureOf(Block block) {
        ResourceLocation cached = TEX.get(block);
        if (cached != null) {
            return cached;
        }
        Minecraft mc = Minecraft.getInstance();
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        ResourceLocation found = null;
        if (id != null) {
            String ns = id.getNamespace();
            String path = id.getPath();
            for (String cand : new String[]{path + "_side", path, path + "_top"}) {
                ResourceLocation rl = ResourceLocation.fromNamespaceAndPath(ns, "textures/block/" + cand + ".png");
                try {
                    if (mc.getResourceManager().getResource(rl).isPresent()) {
                        found = rl;
                        break;
                    }
                } catch (Exception ignored) {
                }
            }
        }
        if (found == null) {
            found = MISSING;
        }
        TEX.put(block, found);
        return found;
    }

    /** 地狱顶层：屏幕顶端一排下界岩，模拟封闭洞顶 */
    public static void drawNetherCeiling(GuiGraphics g, int w, float tile) {
        Level level = Minecraft.getInstance().level;
        if (level == null || tile < 2f || level.dimension() != Level.NETHER) {
            return;
        }
        BlockState st = Blocks.NETHERRACK.defaultBlockState();
        int n = (int) Math.ceil(w / tile) + 1;
        for (int i = 0; i < n; i++) {
            drawCell(g, st, i * tile, -tile * 0.25f, tile);
        }
    }

    /**
     * 采样「真实方块」：自上而下取 4 格非空气、非流体；取不到时按维度兜底。
     *
     * @return 长度 4 的状态数组，[0] 为表层
     */
    private static BlockState[] sampleColumn(Level level, BlockPos feet) {
        BlockState[] out = new BlockState[4];
        for (int i = 0; i < 4; i++) {
            BlockPos p = feet.below(1 + i);
            BlockState st = null;
            try {
                if (level.isLoaded(p)) {
                    st = level.getBlockState(p);
                }
            } catch (Exception ignored) {
            }
            if (st != null && !st.isAir() && st.getFluidState().isEmpty()) {
                out[i] = st;
            }
        }
        BlockState surface = fallbackSurface(level);
        BlockState mid = fallbackMid(level);
        BlockState deep = fallbackDeep(level);
        for (int i = 0; i < 4; i++) {
            if (out[i] == null) {
                out[i] = switch (i) {
                    case 0 -> surface;
                    case 3 -> deep;
                    default -> mid;
                };
            }
        }
        return out;
    }

    private static BlockState fallbackSurface(Level level) {
        if (level.dimension() == Level.NETHER) {
            return Blocks.NETHERRACK.defaultBlockState();
        }
        if (level.dimension() == Level.END) {
            return Blocks.END_STONE.defaultBlockState();
        }
        return Blocks.GRASS_BLOCK.defaultBlockState();
    }

    private static BlockState fallbackMid(Level level) {
        if (level.dimension() == Level.NETHER) {
            return Blocks.NETHERRACK.defaultBlockState();
        }
        if (level.dimension() == Level.END) {
            return Blocks.END_STONE.defaultBlockState();
        }
        return Blocks.DIRT.defaultBlockState();
    }

    private static BlockState fallbackDeep(Level level) {
        if (level.dimension() == Level.NETHER) {
            return Blocks.NETHERRACK.defaultBlockState();
        }
        if (level.dimension() == Level.END) {
            return Blocks.END_STONE.defaultBlockState();
        }
        return Blocks.STONE.defaultBlockState();
    }

    /** 地狱第二层起掺一点石英矿 / 下界金矿 */
    private static BlockState accent(Level level, BlockState base, BlockPos origin, int dx, int layer) {
        if (layer == 0 || level.dimension() != Level.NETHER) {
            return base;
        }
        int hash = Math.abs((origin.getX() + dx) * 73856093 ^ origin.getZ() * 19349663 ^ layer * 83492791) % 11;
        if (hash == 0) {
            return Blocks.NETHER_QUARTZ_ORE.defaultBlockState();
        }
        if (hash == 1) {
            return Blocks.NETHER_GOLD_ORE.defaultBlockState();
        }
        return base;
    }
}
