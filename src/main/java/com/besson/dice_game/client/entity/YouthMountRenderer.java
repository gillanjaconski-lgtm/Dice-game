package com.besson.dice_game.client.entity;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.compat.ModIds;
import com.besson.dice_game.entity.YouthMountEntity;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;

import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;

/**
 * role_17 青春少女坐骑的渲染器：<b>星光摩托</b>。
 *
 * <h2>2026-11-18 替换原版矿车模型</h2>
 * <p>旧实现直接引用 {@code minecraft:minecart} 的模型与贴图。现在改用 Blockbench 做的星光摩托
 * （{@link StarBikeModel}，盒式 UV，贴图 {@code textures/entity/star_bike.png} 128×128），
 * 模型口径已转成原版「Y 向下、脚底 y=24」。</p>
 *
 * <h2>变换</h2>
 * <ol>
 *   <li>{@code mulPose(YP, 180 - yaw)}：朝向（模型车头朝 +Z，与原版载具同口径）；</li>
 *   <li>{@code mulPose(ZP, lean)}：转向倾斜（{@link YouthMountEntity#getLean(float)}）；</li>
 *   <li>{@code translate(0, 1.5, 0)}：把模型里 24px 的脚底对齐到实体脚下；</li>
 *   <li>{@code scale(-1, -1, 1)}：原版模型是 Y 向下口径，必须翻转。</li>
 * </ol>
 *
 * <h2>2026-11-20 排气管「尾焰」：管口 3D 立方体（不再用粒子承载贴图）</h2>
 * <p>用户口径：<i>「粒子用原版的粒子，飞车的这个漂移的红蓝贴图的意思是放到摩托排气管这里，
 * 以原版火焰的交叉分布形式当作尾焰跟随排气管坐标，原版粒子是逸散到世界的」</i>。
 * 于是视觉被拆成两层：</p>
 * <ul>
 *   <li><b>逸散到世界的火星</b> → 原版 {@code ParticleTypes.FLAME} / {@code SOUL_FIRE_FLAME}，
 *       由 {@code entity/YouthMountParticles#spawnExhaustParticles} 生成；</li>
 *   <li><b>管口贴图尾焰</b> → 本类 {@link #renderExhaustFlame} 手绘的一个细长 3D 立方体，
 *       贴 Automobility（MIT）的 4 帧火焰贴图，<b>跟随车体坐标</b>（随车移动 / 转向 / 倾斜）。</li>
 * </ul>
 *
 * <p>做法参照 Automobility 的真实实现（{@code automobile_exhaust_fumes/main.json}：一个
 * 2×14×2 px 的细长立方体承载火焰贴图，渲染时按 {@code time % 帧数} 换帧），
 * 而不是「交叉 quad」——立方体有体积，从任何角度都不会变成一条薄片。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public class YouthMountRenderer extends EntityRenderer<YouthMountEntity> {

    /** 星光摩托贴图（128×128，盒式 UV）。 */
    private static final ResourceLocation BIKE_TEXTURE = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "textures/entity/star_bike.png");

    /** 自发光层：只含尾灯（红）与车头灯（白）的像素，其余透明。 */
    private static final ResourceLocation BIKE_GLOW = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "textures/entity/star_bike_glow.png");

    // ───────────────────── 排气管尾焰立方体（可调常量） ─────────────────────
    //
    // ★ 坐标推导（务必按这个来调，别凭直觉改符号）
    //   本方法里传给 addVertex 的坐标要经过当前 pose 的完整矩阵：
    //       world = R_yaw · S(-1,-1,1) · v
    //   其中 R_yaw 是 mulPose(YP, -entityYaw)。代入可得：
    //       v = (+X, -Y, -Z)  ⇔  世界「右 EXHAUST_RIGHT_OFFSET / 上 EXHAUST_Y_OFFSET / 后 EXHAUST_BACK_OFFSET」
    //   逐项验算（rad = yaw）：
    //     · v=(0.35,0,0) → S → (-0.35,0,0) → R → x'=-0.35cos, z'=-0.35sin
    //       而「右」在粒子侧定义为 right=(-cos,-sin)，故恰为 +0.35 右 ✓
    //     · v=(0,-0.55,0) → S → (0,+0.55,0) → R 不动 Y → 世界向上 0.55 ✓（pose 已 Y 翻转，故取负）
    //     · v=(0,0,-0.95) → S 不动 Z → R 把模型 +Z 映射到车头 → 故 -0.95 = 向后 0.95 ✓
    //   结论：三个分量分别 = +RIGHT_OFFSET / -(Y_OFFSET+0.05) / -BACK_OFFSET。

    /**
     * 管口锚点：<b>局部 X</b>（格）= +{@link YouthMountEntity#EXHAUST_RIGHT_OFFSET}，即排气管所在那一侧。
     *
     * <p>符号推导见下面「坐标推导」注释块：局部 +X 经 {@code scale(-1,-1,1)} 后变成世界 -X，
     * 与粒子侧 {@code right=(-cos,-sin)} 定义完全一致，所以这里取<b>正</b>值。</p>
     */
    private static final float FLAME_X = (float) YouthMountEntity.EXHAUST_RIGHT_OFFSET;

    /**
     * 管口锚点：<b>局部 Y</b>（格）。此处 pose 已 {@code scale(-1,-1,1)}（Y 翻转），
     * 所以「世界向上」= 局部 -Y → 取 {@code -EXHAUST_Y_OFFSET}。
     *
     * <p><b>2026-11-20 修复「粒子比尾焰低」</b>：这里原本是 {@code -(EXHAUST_Y_OFFSET + 0.05)}，
     * 那 {@code +0.05} 是给粒子侧固定补偿配套用的历史遗留。现在粒子侧的 {@code +0.05} 已删
     * （见 {@code YouthMountParticles#spawnExhaustParticles}），所以这里也同步去掉，
     * 让尾焰与粒子的世界高度都恰好等于 {@link YouthMountEntity#EXHAUST_Y_OFFSET}（0.50 格），
     * 配合 {@link #FLAME_DY} = 0 → <b>两者完全同高</b>。</p>
     */
    private static final float FLAME_Y = -(float) YouthMountEntity.EXHAUST_Y_OFFSET;

    /**
     * 管口锚点：<b>局部 Z</b>（格）。模型车头朝 +Z、车尾朝 -Z，所以「向后」= 局部 -Z → 取
     * {@code -EXHAUST_BACK_OFFSET}。与粒子喷口同源。
     */
    private static final float FLAME_Z = -(float) YouthMountEntity.EXHAUST_BACK_OFFSET;

    // ── 逐轴微调（默认值按模型真实排气管口几何算出来，想调就只改这三个） ──

    /**
     * 左右微调（格，正 = 世界右）。<b>2026-11-20 二次校正：改为 0</b>。
     *
     * <p>{@link YouthMountEntity#EXHAUST_RIGHT_OFFSET} 已按模型实测改为出气口<b>中心</b>
     * （3.5px = 0.21875 格），所以这里不再需要任何额外偏移——加任何值都会把火苗推离管口。
     * 原先的 {@code -0.10} 是在常量还是 0.35（偏外）时的补偿，现已无意义。</p>
     */
    private static final float FLAME_DX = 0.0F;

    /**
     * 高度微调（格，正 = 世界向上）。<b>2026-11-20 用户明确要求设为 0</b>，保持不变。
     *
     * <p>高度全部由 {@link #FLAME_Y}（= {@code -EXHAUST_Y_OFFSET} = -0.6875）承载，
     * 于是尾焰世界高度 = <b>entity.getY() + 0.6875</b>，与模型出气口中心
     * （{@code addBox(3,-12,-19,2,2,1)} 的 y 中心 -11px = -0.6875 格）以及粒子 {@code py} 完全一致。</p>
     */
    private static final float FLAME_DY = 0.0F;

    /**
     * 后向微调（格，正 = 更靠车后）。
     *
     * <p><b>2026-11-20 二次校正：0.24 → 0.2375（精确值）</b>。
     * 模型出气口外面在局部 z = -19px = <b>-1.1875 格</b>，而 {@link #FLAME_Z} = -0.95，
     * 故 {@code FLAME_BACK_EXTRA = 1.1875 - 0.95 = 0.2375}，火苗根部严格贴在管口外端面上。</p>
     */
    private static final float FLAME_BACK_EXTRA = 0.2375F;

    /**
     * 尾焰沿车后方向（局部 -Z）伸出的长度（格）。
     *
     * <p><b>2026-11-20 二次校正：0.50 → 0.375</b>。用户反馈「火苗往车后长长一条，粒子就显得靠前」。
     * 缩短到 0.375 格（6px）后，火苗更紧凑，配合粒子改到<b>体部中点</b>
     * （{@link YouthMountEntity#EXHAUST_BACK_EXTRA_PARTICLE} = 1.1875 + 0.375/2 - 0.95 = 0.425），
     * 粒子从火苗中段冒出，两者视觉重合。</p>
     */
    private static final float FLAME_LENGTH = 0.375F;

    /** 尾焰立方体的半宽（局部 X 方向，格）。0.0625 格 = 1 px。 */
    private static final float FLAME_HALF_W = 0.0625F;

    /** 尾焰立方体的半高（局部 Y 方向，格）。0.0625 格 = 1 px。 */
    private static final float FLAME_HALF_H = 0.0625F;

    /** 尖端（远离管口那端）的顶点 alpha：渐隐成火苗，而不是一根实心光棒。 */
    private static final int FLAME_TIP_ALPHA = 150;

    /** 根部（贴管口那端）的顶点 alpha。 */
    private static final int FLAME_ROOT_ALPHA = 255;

    /** 帧轮播间隔（tick/帧）：2 tick 一帧 = 10 fps。 */
    private static final int FRAME_TICKS = 2;

    /**
     * 尾焰/粒子对齐调试日志开关：加 JVM 参数 {@code -Ddice_game.debugExhaust=true} 打开，
     * 每 20 tick 在日志里打一行「尾焰中心 vs 粒子」的右/上/后 三个世界分量与绝对 Y。
     * <b>默认关闭</b>，不影响正常游玩；对齐确认无误后无需再开。
     */
    private static final boolean DEBUG_EXHAUST = Boolean.getBoolean("dice_game.debugExhaust");

    /** 帧数，与贴图 exhaust_flame_0..3 的数量一致（蓝火复用同一套，不再有独立蓝贴图）。 */
    private static final int FRAMES = 4;

    /**
     * 火焰图案在 16×16 贴图里占的区域：<b>x∈[0,8)、y∈[9,16)</b>（v=0 在图顶）。
     *
     * <p><b>★ 2026-11-20 二次修复「尾焰贴图看着像旧的/糊」——这是 UV 采样错误，不是贴图没换。</b></p>
     *
     * <p>实测这 4 张 PNG（与 Automobility 原版逐字节一致，sha256 已核对）：火焰美术只占
     * x 0..7、y 9..15 这块 <b>8×7</b> 像素，而且横向是 <b>4 条各 2px 宽的独立火苗竖条</b>
     * （对应立方体的 4 个侧面，Automobility 的 {@code 2×14×2} 盒式 UV 就是这么排的）：</p>
     * <pre>
     * 列0 x0..1  列1 x2..3  列2 x4..5  列3 x6..7
     * </pre>
     * <p>旧代码给<b>每个面</b>都采样整块 {@code u∈[0, 0.5]}（8px 全宽），等于把 4 条火苗
     * 横向压扁 4 倍糊在同一个面上 —— 所以看上去「像自绘的旧橙图」。正确做法是
     * <b>每个侧面各取自己那一列</b>（2px 宽），火苗才是清晰的单条。</p>
     */
    private static final float FLAME_U0 = 0.0F;
    /** 单条火苗在 u 方向的宽度：2px / 16px = 0.125。 */
    private static final float FLAME_COL_W = 2.0F / 16.0F;
    /** 火焰根部（贴图最底部，最亮的白黄）。 */
    private static final float FLAME_V_ROOT = 1.0F;
    /** 火苗尖（贴图 y=9，最暗的暗红）。 */
    private static final float FLAME_V_TIP = 9.0F / 16.0F;

    /**
     * 橙（常规）4 帧贴图 = Automobility 原版那 4 张，jar 里只有这一套。
     * <b>蓝火不再有独立贴图</b>（见 {@link #ensureBlueFrames()}）。
     */
    private static final ResourceLocation[] FLAME_ORANGE = flameFrames();

    private static ResourceLocation[] flameFrames() {
        ResourceLocation[] out = new ResourceLocation[FRAMES];
        for (int i = 0; i < FRAMES; i++) {
            out[i] = ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID,
                    "textures/particle/exhaust_flame_" + i + ".png");
        }
        return out;
    }

    // ─────────────── 蓝火 tint（顶点色，乘算在贴图上） ───────────────
    //
    // ★ 实测结论（2026-11-20）：**只靠 setColor 染色不可能把橙焰染成蓝**。
    //   1.21.1 的 rendertype_entity_translucent_emissive.fsh 里是 `color *= vertexColor`
    //   （见 assets/minecraft/shaders/core/），而 Automobility 的橙焰贴图主体像素是
    //   (255,71,0)/(255,106,0)/(255,141,0) 这类 —— **蓝通道恒为 0**。
    //   0 × 任何数 = 0，所以无论 tint 的 B 取多大，结果 B 都是 0，只会得到暗红/土黄，
    //   永远出不来蓝。想让 B 非 0，必须先让贴图本身有蓝通道。
    //   故：蓝帧在**运行时**由橙帧做 R/B 通道互换生成（等价于原先那 4 张派生蓝 PNG 的像素，
    //   但不再进 jar），再叠一层冷蓝 tint 微调色相。

    /** 橙火顶点色 tint：原色不动。 */
    private static final int TINT_ORANGE_R = 255;
    private static final int TINT_ORANGE_G = 255;
    private static final int TINT_ORANGE_B = 255;

    /**
     * 蓝火顶点色 tint：乘在「R/B 互换后的蓝帧」上。
     * 取 (170,215,255) 让最亮的白芯偏冷蓝白、主体压在青蓝上，不发紫也不发灰。
     */
    private static final int TINT_BLUE_R = 170;
    private static final int TINT_BLUE_G = 215;
    private static final int TINT_BLUE_B = 255;

    /** 运行时生成的蓝帧（首次蓝火时填充）；生成失败则回退橙帧。 */
    private static final ResourceLocation[] FLAME_BLUE_RUNTIME = new ResourceLocation[FRAMES];
    private static final DynamicTexture[] FLAME_BLUE_DYNAMIC_TEX = new DynamicTexture[FRAMES];
    private static boolean blueFramesReady;
    private static boolean blueFramesFailed;

    // ─────────────── 高速后轮竖直蓝色能量光墙拖尾 ───────────────

    /** 蓝色光墙拖尾最大轨迹点数（48 点配合 14ms 采样窗口，高帧率下也可完整撑满 680ms 尾迹）。 */
    private static final int TRAIL_MAX_POINTS = 48;
    /** 单个轨迹点最大寿命（纳秒）：680ms 流畅长尾迹，减速后自然收短淡出。 */
    private static final long TRAIL_MAX_AGE_NANOS = 680_000_000L;
    /** 实体轨迹过期清理阈值（纳秒）：> 1500ms 无更新自动清理防内存泄漏。 */
    private static final long TRAIL_STALE_ENTITY_NANOS = 1_500_000_000L;
    /** 常规采样最小位移平方（0.08 格），防止原地静止或低速抖动塞满轨迹点。 */
    private static final double TRAIL_MIN_DIST_SQ = 0.08D * 0.08D;
    /** 常规采样最小时间间隔（14ms ≈ 70Hz），避免 144Hz/240Hz 高帧率提前顶掉尾部缩短轨迹。 */
    private static final long TRAIL_MIN_INTERVAL_NANOS = 14_000_000L;
    /** 极高速冲刺强制采样位移平方（0.65 格），防止单帧位移过大导致急转折角。 */
    private static final double TRAIL_FORCE_DIST_SQ = 0.65D * 0.65D;
    /** 相邻采样点超过 8.0 格视为传送/切维，清空重记防跨图拉丝。 */
    private static final double TRAIL_TELEPORT_DIST_SQ = 8.0D * 8.0D;

    /** 光墙发射点：后轮中心（模型局部 X = 0，Z = -15/16 = -0.9375 格，居中贴合后轮而非排气管）。 */
    private static final double TRAIL_REAR_WHEEL_BACK_OFFSET = 15.0D / 16.0D;
    /** 光墙下边缘相对地面高度（格）：贴近后轮底缘并避开地面 Z-fighting。 */
    private static final float TRAIL_WALL_BOTTOM_Y = 0.08F;
    /** 光墙上边缘相对地面高度（格）：齐平后轮顶缘（墙高 0.94 格）。 */
    private static final float TRAIL_WALL_TOP_Y = 1.02F;
    /** 光墙垂直方向上下边缘浓密过渡区占比（各占墙高 24%，中段更通透）。 */
    private static final float TRAIL_WALL_EDGE_FRAC = 0.24F;
    /** 上下锐利青白核心光刃半厚（格，总厚 0.044 格）。 */
    private static final float TRAIL_BORDER_CORE_HALF_H = 0.022F;
    /** 上下柔光辉边向内衰减厚度（格）。 */
    private static final float TRAIL_BORDER_BLOOM_IN_H = 0.095F;
    /** 上下柔光辉边向外溢光厚度（格）。 */
    private static final float TRAIL_BORDER_BLOOM_OUT_H = 0.040F;

    /** 头部后轮后缘亮蓝光晕峰值弧长（格，对应后轮外半径 9/16 = 0.5625 格处）。 */
    private static final float TRAIL_HEAD_GLOW_PEAK_DIST = 0.56F;
    /** 头部后轮后缘亮蓝光晕平滑淡出终点弧长（格）。 */
    private static final float TRAIL_HEAD_GLOW_END_DIST = 1.45F;
    /** 减速脱离后轮时前端柔和收口弧长（格），防止硬切方块边。 */
    private static final float TRAIL_DETACH_SOFT_DIST = 0.35F;

    /** 主体冷蓝透光膜色彩与基础透明度（上下边缘更实偏亮青蓝，中段更通透电光蓝）。 */
    private static final int TRAIL_BODY_EDGE_R = 58;
    private static final int TRAIL_BODY_EDGE_G = 198;
    private static final int TRAIL_BODY_EDGE_B = 255;
    private static final float TRAIL_BODY_EDGE_ALPHA = 170.0F;
    private static final int TRAIL_BODY_MID_R = 22;
    private static final int TRAIL_BODY_MID_G = 138;
    private static final int TRAIL_BODY_MID_B = 255;
    private static final float TRAIL_BODY_MID_ALPHA = 86.0F;

    /** 主体加性发光膜强度（RenderType.eyes，双面叠加通透电光冷蓝自发光）。 */
    private static final float TRAIL_BODY_ADD_EDGE_STRENGTH = 0.48F;
    private static final float TRAIL_BODY_ADD_MID_STRENGTH = 0.20F;

    /** 上下高光边框柔光辉边（青蓝）与锐利核心光刃（极亮青白）。 */
    private static final int TRAIL_BLOOM_R = 75;
    private static final int TRAIL_BLOOM_G = 225;
    private static final int TRAIL_BLOOM_B = 255;
    private static final float TRAIL_BLOOM_STRENGTH = 0.85F;
    private static final int TRAIL_BORDER_CORE_R = 225;
    private static final int TRAIL_BORDER_CORE_G = 252;
    private static final int TRAIL_BORDER_CORE_B = 255;
    private static final float TRAIL_BORDER_CORE_STRENGTH = 1.00F;

    /** 头部后轮后缘柔和加性亮蓝光晕色彩与强度。 */
    private static final int TRAIL_HEAD_MID_R = 185;
    private static final int TRAIL_HEAD_MID_G = 242;
    private static final int TRAIL_HEAD_MID_B = 255;
    private static final float TRAIL_HEAD_MID_STRENGTH = 0.78F;
    private static final int TRAIL_HEAD_EDGE_R = 55;
    private static final int TRAIL_HEAD_EDGE_G = 190;
    private static final int TRAIL_HEAD_EDGE_B = 255;
    private static final float TRAIL_HEAD_EDGE_STRENGTH = 0.36F;

    /** 1×1 全白运行时贴图，用于纯净无杂纹的蓝色自发光光墙拖尾。 */
    private static ResourceLocation whiteTrailTexture;
    private static DynamicTexture whiteTrailDynamicTex;
    private static boolean whiteTrailReady;
    private static boolean whiteTrailFailed;

    /** 每辆摩托（按 维度 + UUID）的后轮中心世界坐标历史轨迹，防切维或同 ID 复用残留鬼影线。 */
    private static final Map<TrailKey, ArrayDeque<TrailPoint>> BLUE_TRAILS = new HashMap<>();
    private static long lastTrailPruneNanos;
    private static WeakReference<Level> lastTrailLevelRef = new WeakReference<>(null);
    private static ResourceKey<Level> lastTrailDimension;

    /** Iris 阴影通道探测缓存（零硬依赖反射）。 */
    private static boolean irisShadowProbeInit;
    private static Object irisApiInstance;
    private static Method irisIsShadowPassMethod;

    private record TrailKey(ResourceKey<Level> dimension, UUID entityUuid) {
    }

    private record TrailPoint(double x, double y, double z, long timeNanos) {
    }

    /**
     * 注册客户端资源重载监听（F3+T / 切换材质包）：
     * 释放并重置动态纹理以便按需重建，同时清空蓝光拖尾缓存与引擎循环音表。
     */
    @SubscribeEvent
    public static void onRegisterClientReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) manager -> {
            onResourceReload();
            YouthMountEngineSoundManager.onResourceReload();
        });
    }

    /** 资源重载回调：在渲染线程清空轨迹并释放旧动态纹理，下次渲染按新资源包懒重建。 */
    public static void onResourceReload() {
        Runnable task = () -> {
            clearAllTrails();
            releaseDynamicTextures();
        };
        if (RenderSystem.isOnRenderThread()) {
            task.run();
        } else {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null) {
                mc.execute(task);
            }
        }
    }

    /** 释放已注册的运行时 DynamicTexture 并重置标志位，防 F3+T 显存泄漏或白块。 */
    private static synchronized void releaseDynamicTextures() {
        Minecraft mc = Minecraft.getInstance();
        TextureManager tm = mc != null ? mc.getTextureManager() : null;

        if (whiteTrailTexture != null) {
            if (tm != null) {
                tm.release(whiteTrailTexture);
            } else if (whiteTrailDynamicTex != null) {
                whiteTrailDynamicTex.close();
            }
            whiteTrailTexture = null;
        }
        whiteTrailDynamicTex = null;
        whiteTrailReady = false;
        whiteTrailFailed = false;

        for (int i = 0; i < FRAMES; i++) {
            ResourceLocation loc = FLAME_BLUE_RUNTIME[i];
            if (loc != null) {
                if (tm != null) {
                    tm.release(loc);
                } else if (FLAME_BLUE_DYNAMIC_TEX[i] != null) {
                    FLAME_BLUE_DYNAMIC_TEX[i].close();
                }
                FLAME_BLUE_RUNTIME[i] = null;
            }
            FLAME_BLUE_DYNAMIC_TEX[i] = null;
        }
        blueFramesReady = false;
        blueFramesFailed = false;
    }

    /** 清空全部蓝光拖尾状态（登出 / 切换维度 / 资源重载时调用）。 */
    public static void clearAllTrails() {
        BLUE_TRAILS.clear();
        lastTrailPruneNanos = 0L;
        lastTrailLevelRef = new WeakReference<>(null);
        lastTrailDimension = null;
    }

    /**
     * 安全探测当前是否处于 Iris 光影阴影通道（Shadow Pass），零硬编译依赖。
     * 未装 Iris 或探测失败时恒返回 {@code false}。
     */
    private static boolean isIrisShadowPass() {
        if (!irisShadowProbeInit) {
            irisShadowProbeInit = true;
            if (ModIds.isLoaded("iris")) {
                try {
                    Class<?> apiClass = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                    Method getInstance = apiClass.getMethod("getInstance");
                    Object inst = getInstance.invoke(null);
                    if (inst != null) {
                        Method m = apiClass.getMethod("isRenderingShadowPass");
                        irisApiInstance = inst;
                        irisIsShadowPassMethod = m;
                    }
                } catch (Throwable t) {
                    DiceGameMod.LOGGER.debug("[骰子游戏] Iris Shadow Pass 探测不可用，按非阴影通道处理: {}", t.toString());
                }
            }
        }
        if (irisApiInstance == null || irisIsShadowPassMethod == null) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(irisIsShadowPassMethod.invoke(irisApiInstance));
        } catch (Throwable t) {
            irisApiInstance = null;
            irisIsShadowPassMethod = null;
            return false;
        }
    }

    /** 首次绘制蓝色流光时懒创建 1×1 纯白 DynamicTexture。 */
    private static synchronized void ensureWhiteTrailTexture() {
        if (whiteTrailReady || whiteTrailFailed) {
            return;
        }
        DynamicTexture dyn = null;
        try {
            NativeImage img = new NativeImage(1, 1, false);
            img.setPixelRGBA(0, 0, 0xFFFFFFFF);
            dyn = new DynamicTexture(img);
            dyn.setFilter(false, false);
            ResourceLocation loc = ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID,
                    "textures/particle/exhaust_blue_trail_white");
            Minecraft.getInstance().getTextureManager().register(loc, dyn);
            whiteTrailTexture = loc;
            whiteTrailDynamicTex = dyn;
            whiteTrailReady = true;
        } catch (Throwable t) {
            if (dyn != null) {
                dyn.close();
            }
            whiteTrailFailed = true;
            DiceGameMod.LOGGER.warn("[骰子游戏] 蓝色流光纯白贴图生成失败: {}", t.toString());
        }
    }

    /**
     * 运行时生成蓝火 4 帧：读 jar 内的橙帧 → R/B 通道互换 → 注册成 DynamicTexture。
     *
     * <p>这样 jar 里<b>只有一套橙贴图</b>（Automobility 原版），蓝火不占任何独立素材文件，
     * 但颜色是真的蓝（不是靠乘算硬染出来的暗红）。</p>
     *
     * <p>只在渲染线程首次需要蓝火时执行一次；任何异常都只记一条 warn 并回退橙帧，
     * 绝不因为配色问题影响渲染主流程。</p>
     */
    private static synchronized void ensureBlueFrames() {
        if (blueFramesReady || blueFramesFailed) {
            return;
        }
        TextureManager tm = Minecraft.getInstance().getTextureManager();
        ResourceLocation[] built = new ResourceLocation[FRAMES];
        DynamicTexture[] builtTex = new DynamicTexture[FRAMES];
        try {
            ResourceManager rm = Minecraft.getInstance().getResourceManager();
            for (int i = 0; i < FRAMES; i++) {
                ResourceLocation src = FLAME_ORANGE[i];
                Resource res = rm.getResource(src).orElse(null);
                if (res == null) {
                    throw new IOException("缺少橙帧贴图 " + src);
                }
                NativeImage img;
                try (InputStream in = res.open()) {
                    img = NativeImage.read(in);
                }
                // NativeImage 的 int 像素布局是 LSB=R、次 8 位=G、再次 8 位=B、最高 8 位=A
                // （Format.RGBA: redOffset=0 / greenOffset=8 / blueOffset=16 / alphaOffset=24）。
                // 互换 R 与 B 即可把橙 (255,71,0) 变成蓝 (0,71,255)。
                for (int y = 0; y < img.getHeight(); y++) {
                    for (int x = 0; x < img.getWidth(); x++) {
                        int p = img.getPixelRGBA(x, y);
                        int r = p & 0xFF;
                        int b = (p >> 16) & 0xFF;
                        img.setPixelRGBA(x, y, (p & 0xFF00FF00) | (r << 16) | b);
                    }
                }
                DynamicTexture dyn = new DynamicTexture(img);
                dyn.setFilter(false, false);
                ResourceLocation loc = ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID,
                        "textures/particle/exhaust_flame_runtime_blue_" + i);
                tm.register(loc, dyn);
                built[i] = loc;
                builtTex[i] = dyn;
            }
            System.arraycopy(built, 0, FLAME_BLUE_RUNTIME, 0, FRAMES);
            System.arraycopy(builtTex, 0, FLAME_BLUE_DYNAMIC_TEX, 0, FRAMES);
            blueFramesReady = true;
        } catch (Throwable t) {
            for (int i = 0; i < FRAMES; i++) {
                if (built[i] != null) {
                    tm.release(built[i]);
                } else if (builtTex[i] != null) {
                    builtTex[i].close();
                }
            }
            blueFramesFailed = true;
            DiceGameMod.LOGGER.warn("[骰子游戏] 蓝火运行时贴图生成失败，回退橙焰: {}", t.toString());
        }
    }

    private final StarBikeModel model;

    public YouthMountRenderer(EntityRendererProvider.Context ctx) {
        super(ctx);
        this.shadowRadius = 0.9F;
        this.model = new StarBikeModel(ctx.bakeLayer(StarBikeModel.LAYER));
    }

    @Override
    public ResourceLocation getTextureLocation(YouthMountEntity entity) {
        return BIKE_TEXTURE;
    }

    @Override
    public void render(YouthMountEntity entity, float entityYaw, float partialTick,
                       PoseStack pose, MultiBufferSource buffer, int packedLight) {
        pose.pushPose();

        // 朝向：模型车头朝 +Z（原版生物模型朝 -Z，所以这里不用 180-yaw）
        pose.mulPose(Axis.YP.rotationDegrees(-entityYaw));

        // 转向倾斜（左右压弯 Axis.ZP，非俯仰角）
        float lean = entity.getLean(partialTick);
        if (lean != 0.0F) {
            pose.mulPose(Axis.ZP.rotationDegrees(lean));
        }

        // 模型转换时把 root 骨骼放在原点，车轮底就在 y=0，所以这里只做 Y 翻转，不再额外抬高。
        pose.scale(-1.0F, -1.0F, 1.0F);

        this.model.setupAnim(entity, 0.0F, 0.0F, entity.tickCount + partialTick, 0.0F, 0.0F);
        this.model.renderToBuffer(pose,
                buffer.getBuffer(RenderType.entityCutoutNoCull(BIKE_TEXTURE)),
                packedLight, OverlayTexture.NO_OVERLAY, 0xFFFFFFFF);

        // 自发光层：同一模型再画一遍，但用发光贴图 + 全亮光照贴图，
        // 这样尾灯的红与车头灯的白不受场景亮度影响（夜晚也亮）。
        this.model.renderToBuffer(pose,
                buffer.getBuffer(RenderType.entityTranslucentEmissive(BIKE_GLOW)),
                LightTexture.FULL_BRIGHT,
                OverlayTexture.NO_OVERLAY, 0xFFFFFFFF);

        // 排气管尾焰：此刻 pose 仍在「车体坐标系」（已按车头 yaw 旋转 + lean 倾斜 + Y 翻转），
        // 所以画在这里的面片会天然跟随车体移动 / 转向 / 倾斜。
        this.renderExhaustFlame(entity, partialTick, pose, buffer);

        pose.popPose();

        // 高速蓝火阶段：在实体当前插值原点相对的世界坐标系中渲染连续蓝色流光拖尾，
        // 避免拖尾随车体偏转甩动，同时在减速后自然收短淡出。
        this.renderBlueStreamTrail(entity, partialTick, pose, buffer);

        super.render(entity, entityYaw, partialTick, pose, buffer, packedLight);
    }

    /**
     * 在排气管口画一个细长的<b>3D 尾焰立方体</b>（4 个侧面 + 1 个后端盖），
     * 贴 Automobility 的 4 帧火焰贴图，随车体坐标一起变换。
     *
     * <p><b>开关与配色判据</b>（读客户端同步字段 {@code DATA_SPEED}，经服务端 EMA 平滑，不会抖）：</p>
     * <ul>
     *   <li>{@code speed < EXHAUST_MIN_SPEED}(1.0) → 不画；</li>
     *   <li>{@code speed > EXHAUST_BLUE_SPEED}(1.2) → 蓝色 4 帧；</li>
     *   <li>其余 → 橙色 4 帧。</li>
     * </ul>
     *
     * <p>渲染用 {@code RenderType.entityTranslucentEmissive}（NO_CULL + 半透明 + 不受光照）配合
     * {@code LightTexture.FULL_BRIGHT}，夜晚也亮；半透明渲染类型会排在实体本体之后绘制。</p>
     */
    private void renderExhaustFlame(YouthMountEntity entity, float partialTick,
                                    PoseStack pose, MultiBufferSource buffer) {
        float speed = entity.getSpeed();
        if (speed < YouthMountEntity.EXHAUST_MIN_SPEED) {
            return;   // 慢于 1.0：既不画贴图尾焰，粒子那边也已停
        }
        boolean blue = speed > YouthMountEntity.EXHAUST_BLUE_SPEED;
        ResourceLocation[] frames = FLAME_ORANGE;
        int tintR = TINT_ORANGE_R;
        int tintG = TINT_ORANGE_G;
        int tintB = TINT_ORANGE_B;
        if (blue) {
            // 蓝火：贴图换成运行时生成的蓝帧（R/B 互换），再叠冷蓝 tint。
            // 若生成失败（极端情况）则继续用橙帧 + 冷 tint，至少颜色是冷色系。
            ensureBlueFrames();
            if (blueFramesReady) {
                frames = FLAME_BLUE_RUNTIME;
            }
            tintR = TINT_BLUE_R;
            tintG = TINT_BLUE_G;
            tintB = TINT_BLUE_B;
        }
        int frame = (int) ((entity.tickCount + partialTick) / FRAME_TICKS) % frames.length;

        VertexConsumer vc = buffer.getBuffer(RenderType.entityTranslucentEmissive(frames[frame]));
        PoseStack.Pose last = pose.last();

        // 立方体的 8 个角。注意微调量的符号换算（见上「坐标推导」）：
        //   世界右 = 局部 +X → 直接加
        //   世界上 = 局部 -Y → 取负
        //   世界后 = 局部 -Z → 取负
        float cx0 = FLAME_X + FLAME_DX;              // 局部 X（= 世界右）
        float cy0 = FLAME_Y - FLAME_DY;              // 局部 Y（= 世界上的反向）
        float cz0 = FLAME_Z - FLAME_BACK_EXTRA;      // 局部 Z（= 世界后的反向）
        float x0 = cx0 - FLAME_HALF_W;
        float x1 = cx0 + FLAME_HALF_W;
        float y0 = cy0 - FLAME_HALF_H;
        float y1 = cy0 + FLAME_HALF_H;
        float zRoot = cz0;
        float zTip = cz0 - FLAME_LENGTH;

        if (DEBUG_EXHAUST && (entity.tickCount % 20) == 0) {
            // 尾焰中心（局部）→ 世界：pose 为 scale(-1,-1,1) 后接 YP(-yaw)，
            // 故世界「右/上/后」= (cx0, -cy0, -zMid)。
            //
            // ★ 关键：车体渲染位置是原版插值 lerp(partialTick, xOld, getX())，
            //   而粒子侧现在取「本 tick 中点」lerp(0.5, xOld, getX())。
            //   所以这里必须用【同一套 partialTick 插值】算车体基准点，
            //   否则日志里的「差」不是用户真正看到的差（旧版误用 getX() 终点）。
            float zMid = (zRoot + zTip) * 0.5F;
            double yawRad = Math.toRadians(
                    net.minecraft.util.Mth.rotLerp(partialTick, entity.yRotO, entity.getYRot()));
            double cosY = Math.cos(yawRad), sinY = Math.sin(yawRad);
            // 右向单位 (-cos,-sin)、后向单位 (sin,-cos) —— 与粒子侧基一致
            double backX = sinY, backZ = -cosY;
            double rightX = -cosY, rightZ = -sinY;
            // 车体基准点 = 与渲染同口径的插值位置
            double baseX = net.minecraft.util.Mth.lerp(partialTick, entity.xOld, entity.getX());
            double baseY = net.minecraft.util.Mth.lerp(partialTick, entity.yOld, entity.getY());
            double baseZ = net.minecraft.util.Mth.lerp(partialTick, entity.zOld, entity.getZ());
            double flameRight = cx0, flameUp = -cy0, flameBack = -zMid;
            double flameWX = baseX + rightX * flameRight + backX * flameBack;
            double flameWZ = baseZ + rightZ * flameRight + backZ * flameBack;
            double flameWY = baseY + flameUp;
            // 粒子侧：本 tick 中点（与 YouthMountParticles 同口径）
            double pBaseX = net.minecraft.util.Mth.lerp(0.5D, entity.xOld, entity.getX());
            double pBaseY = net.minecraft.util.Mth.lerp(0.5D, entity.yOld, entity.getY());
            double pBaseZ = net.minecraft.util.Mth.lerp(0.5D, entity.zOld, entity.getZ());
            double pYaw = Math.toRadians(
                    net.minecraft.util.Mth.rotLerp(0.5F, entity.yRotO, entity.getYRot()));
            double pCosY = Math.cos(pYaw), pSinY = Math.sin(pYaw);
            double pBackX = pSinY, pBackZ = -pCosY;
            double pRightX = -pCosY, pRightZ = -pSinY;
            double partBack = YouthMountEntity.EXHAUST_BACK_OFFSET
                    + YouthMountEntity.EXHAUST_BACK_EXTRA_PARTICLE;
            double partRight = YouthMountEntity.EXHAUST_RIGHT_OFFSET;
            double partWX = pBaseX + pRightX * partRight + pBackX * partBack;
            double partWZ = pBaseZ + pRightZ * partRight + pBackZ * partBack;
            double partWY = pBaseY + YouthMountEntity.EXHAUST_Y_OFFSET;
            DiceGameMod.LOGGER.info(
                    "[尾焰对齐] yaw={} pt={} 尾焰中心世界=({},{},{}) 粒子世界=({},{},{}) 差=({},{},{}) 帧={}",
                    String.format("%.1f", entity.getYRot()),
                    String.format("%.2f", partialTick),
                    String.format("%.4f", flameWX), String.format("%.4f", flameWY), String.format("%.4f", flameWZ),
                    String.format("%.4f", partWX), String.format("%.4f", partWY), String.format("%.4f", partWZ),
                    String.format("%.4f", flameWX - partWX), String.format("%.4f", flameWY - partWY),
                    String.format("%.4f", flameWZ - partWZ),
                    frame);
        }

        // ── 4 个侧面（长轴 = 局部 -Z；UV 的 v 从「根部亮」过渡到「尖端暗」）──
        // ★ 每个侧面各取贴图里属于自己的那一列 2px 火苗（见 FLAME_U0 / FLAME_COL_W 注释）：
        //   +X 面 → 列0 (u 0.000~0.125)   -X 面 → 列1 (0.125~0.250)
        //   +Y 面 → 列2 (0.250~0.375)     -Y 面 → 列3 (0.375~0.500)
        final float uA = FLAME_U0;                    // 列0 起
        final float uB = uA + FLAME_COL_W;            // 列0 止
        final float uC = uA + FLAME_COL_W * 2.0F;     // 列1 止
        final float uD = uA + FLAME_COL_W * 3.0F;     // 列2 止
        final float uE = uA + FLAME_COL_W * 4.0F;     // 列3 止
        // +X 面（列0）
        addQuad(vc, last,
                x1, y0, zRoot, uA, FLAME_V_ROOT, FLAME_ROOT_ALPHA,
                x1, y1, zRoot, uB, FLAME_V_ROOT, FLAME_ROOT_ALPHA,
                x1, y1, zTip, uB, FLAME_V_TIP, FLAME_TIP_ALPHA,
                x1, y0, zTip, uA, FLAME_V_TIP, FLAME_TIP_ALPHA,
                1.0F, 0.0F, 0.0F,
                tintR, tintG, tintB);
        // -X 面（列1）
        addQuad(vc, last,
                x0, y0, zRoot, uB, FLAME_V_ROOT, FLAME_ROOT_ALPHA,
                x0, y0, zTip, uB, FLAME_V_TIP, FLAME_TIP_ALPHA,
                x0, y1, zTip, uC, FLAME_V_TIP, FLAME_TIP_ALPHA,
                x0, y1, zRoot, uC, FLAME_V_ROOT, FLAME_ROOT_ALPHA,
                -1.0F, 0.0F, 0.0F,
                tintR, tintG, tintB);
        // +Y 面（列2；局部 +Y = 世界「下」侧，因为 pose 已翻转 Y）
        addQuad(vc, last,
                x0, y1, zRoot, uC, FLAME_V_ROOT, FLAME_ROOT_ALPHA,
                x1, y1, zRoot, uD, FLAME_V_ROOT, FLAME_ROOT_ALPHA,
                x1, y1, zTip, uD, FLAME_V_TIP, FLAME_TIP_ALPHA,
                x0, y1, zTip, uC, FLAME_V_TIP, FLAME_TIP_ALPHA,
                0.0F, 1.0F, 0.0F,
                tintR, tintG, tintB);
        // -Y 面（列3；局部 -Y = 世界「上」侧）
        addQuad(vc, last,
                x0, y0, zRoot, uD, FLAME_V_ROOT, FLAME_ROOT_ALPHA,
                x0, y0, zTip, uD, FLAME_V_TIP, FLAME_TIP_ALPHA,
                x1, y0, zTip, uE, FLAME_V_TIP, FLAME_TIP_ALPHA,
                x1, y0, zRoot, uE, FLAME_V_ROOT, FLAME_ROOT_ALPHA,
                0.0F, -1.0F, 0.0F,
                tintR, tintG, tintB);

        // ── 后端盖（尖端）：只取贴图里最暗的那一小条，让火苗收口 ──
        float vCap = FLAME_V_TIP + (FLAME_V_ROOT - FLAME_V_TIP) * 0.25F;
        addQuad(vc, last,
                x0, y0, zTip, uA, FLAME_V_TIP, FLAME_TIP_ALPHA,
                x1, y0, zTip, uC, FLAME_V_TIP, FLAME_TIP_ALPHA,
                x1, y1, zTip, uC, vCap, FLAME_TIP_ALPHA,
                x0, y1, zTip, uA, vCap, FLAME_TIP_ALPHA,
                0.0F, 0.0F, -1.0F,
                tintR, tintG, tintB);
    }

    /**
     * 手写一个 quad（4 个顶点，逆时针）。
     *
     * <p>1.21.1 的 {@link VertexConsumer} 是 builder 链式 API：
     * {@code addVertex(pose, x, y, z) → setColor → setUv → setOverlay → setLight → setNormal}，
     * 没有 1.20 之前的 {@code vertex()/endVertex()}。坐标与法线都交给 pose 变换
     * （{@code addVertex(PoseStack.Pose, ...)} / {@code setNormal(PoseStack.Pose, ...)}），
     * 所以这里写的是<b>局部车体坐标</b>，Y 翻转 / 倾斜 / 朝向自动生效。</p>
     */
    private static void addQuad(VertexConsumer vc, PoseStack.Pose pose,
                                float ax, float ay, float az, float au, float av, int aa,
                                float bx, float by, float bz, float bu, float bv, int ba,
                                float cx, float cy, float cz, float cu, float cv, int ca,
                                float dx, float dy, float dz, float du, float dv, int da,
                                float nx, float ny, float nz,
                                int tintR, int tintG, int tintB) {
        vertex(vc, pose, ax, ay, az, au, av, aa, nx, ny, nz, tintR, tintG, tintB);
        vertex(vc, pose, bx, by, bz, bu, bv, ba, nx, ny, nz, tintR, tintG, tintB);
        vertex(vc, pose, cx, cy, cz, cu, cv, ca, nx, ny, nz, tintR, tintG, tintB);
        vertex(vc, pose, dx, dy, dz, du, dv, da, nx, ny, nz, tintR, tintG, tintB);
    }

    private static void vertex(VertexConsumer vc, PoseStack.Pose pose,
                               float x, float y, float z, float u, float v, int alpha,
                               float nx, float ny, float nz,
                               int tintR, int tintG, int tintB) {
        vc.addVertex(pose, x, y, z)
                .setColor(tintR, tintG, tintB, alpha)
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT)
                .setNormal(pose, nx, ny, nz);
    }

    /**
     * 高速蓝火阶段（{@code speed > EXHAUST_BLUE_SPEED}）在世界坐标系中渲染一道从后轮拉出的
     * <b>竖直蓝色发光能量光墙</b>（单垂直面带，双面渲染，360° 可见）：
     * <ul>
     *   <li>发射点位于后轮中心（局部 {@code X = 0, Z = -15/16 = -0.9375} 格），垂直方向恒为世界上轴
     *       {@code (0, 1, 0)}，跨度 {@code [0.08, 1.02]} 格覆盖整个后轮高度，拐弯不歪斜扭麻花；</li>
     *   <li>视觉三层叠加：
     *       <ol>
     *         <li>中间通透发光冷蓝色主体膜（上下边界更实偏亮青蓝、中心略透明，尾端平滑淡出至 0）；</li>
     *         <li>上下两条锐利明亮的青白色高光边框线 + 柔光外溢辉边（{@code RenderType.eyes} 加性自发光 +
     *             {@code LightTexture.FULL_BRIGHT}）；</li>
     *         <li>头部紧贴后轮后缘处的柔和加性亮蓝光晕，使光墙自然从后轮“拉出”而非硬切方块；</li>
     *       </ol>
     *   </li>
     *   <li>保持 48 点 / 680ms 流畅长轨迹，减速低于蓝火门槛时停止采样，已有光墙优雅收短淡出。</li>
     * </ul>
     */
    private void renderBlueStreamTrail(YouthMountEntity entity, float partialTick,
                                       PoseStack pose, MultiBufferSource buffer) {
        // Iris 阴影通道（Shadow Pass）期间跳过轨迹采样与半透明自发光光墙提交，
        // 避免单帧渲染两遍导致轨迹翻倍抖动或光墙产生异常实体阴影。
        if (isIrisShadowPass()) {
            return;
        }

        Level level = entity.level();
        ResourceKey<Level> dim = level.dimension();
        if (lastTrailLevelRef.get() != level || !dim.equals(lastTrailDimension)) {
            BLUE_TRAILS.clear();
            lastTrailPruneNanos = 0L;
            lastTrailLevelRef = new WeakReference<>(level);
            lastTrailDimension = dim;
        }

        long now = System.nanoTime();
        pruneStaleTrails(now);

        TrailKey trailKey = new TrailKey(dim, entity.getUUID());
        boolean active = entity.getSpeed() > YouthMountEntity.EXHAUST_BLUE_SPEED;
        ArrayDeque<TrailPoint> trail = BLUE_TRAILS.get(trailKey);
        if (!active && trail == null) {
            return;
        }

        // 计算后轮中心实时插值世界坐标（模型局部 X = 0, Z = -15/16 = -0.9375 格；Y 存脚底地面基准高度）
        double baseX = Mth.lerp(partialTick, entity.xOld, entity.getX());
        double baseY = Mth.lerp(partialTick, entity.yOld, entity.getY());
        double baseZ = Mth.lerp(partialTick, entity.zOld, entity.getZ());

        double yawRad = Math.toRadians(Mth.rotLerp(partialTick, entity.yRotO, entity.getYRot()));
        double cosY = Math.cos(yawRad);
        double sinY = Math.sin(yawRad);
        double backX = sinY;
        double backZ = -cosY;

        double rearX = baseX + backX * TRAIL_REAR_WHEEL_BACK_OFFSET;
        double rearY = baseY;
        double rearZ = baseZ + backZ * TRAIL_REAR_WHEEL_BACK_OFFSET;

        if (trail != null) {
            while (!trail.isEmpty() && now - trail.peekLast().timeNanos() > TRAIL_MAX_AGE_NANOS) {
                trail.removeLast();
            }
        }

        if (active) {
            if (trail == null) {
                trail = new ArrayDeque<>(TRAIL_MAX_POINTS + 1);
                BLUE_TRAILS.put(trailKey, trail);
            }
            TrailPoint head = trail.peekFirst();
            if (head == null) {
                trail.addFirst(new TrailPoint(rearX, rearY, rearZ, now));
            } else {
                double dx = rearX - head.x();
                double dy = rearY - head.y();
                double dz = rearZ - head.z();
                double distSq = dx * dx + dy * dy + dz * dz;
                if (distSq > TRAIL_TELEPORT_DIST_SQ) {
                    trail.clear();
                    trail.addFirst(new TrailPoint(rearX, rearY, rearZ, now));
                } else if ((distSq >= TRAIL_MIN_DIST_SQ && (now - head.timeNanos()) >= TRAIL_MIN_INTERVAL_NANOS)
                        || distSq >= TRAIL_FORCE_DIST_SQ) {
                    trail.addFirst(new TrailPoint(rearX, rearY, rearZ, now));
                    while (trail.size() > TRAIL_MAX_POINTS) {
                        trail.removeLast();
                    }
                }
            }
        } else if (trail.isEmpty()) {
            BLUE_TRAILS.remove(trailKey);
            return;
        }

        // 组装渲染点序列：高速激活时将实时后轮中心拼在头部，保证 0 滞后紧贴后轮
        List<TrailPoint> rawPoints = new ArrayList<>(trail.size() + 1);
        if (active) {
            TrailPoint head = trail.peekFirst();
            if (head != null) {
                double dx = rearX - head.x();
                double dy = rearY - head.y();
                double dz = rearZ - head.z();
                if (dx * dx + dy * dy + dz * dz > 1.0E-6D) {
                    rawPoints.add(new TrailPoint(rearX, rearY, rearZ, now));
                }
            }
        }
        rawPoints.addAll(trail);

        // 过滤重合点防退化
        List<TrailPoint> points = new ArrayList<>(rawPoints.size());
        for (TrailPoint pt : rawPoints) {
            if (points.isEmpty()) {
                points.add(pt);
            } else {
                TrailPoint prev = points.get(points.size() - 1);
                double dx = pt.x() - prev.x();
                double dy = pt.y() - prev.y();
                double dz = pt.z() - prev.z();
                double distSq = dx * dx + dy * dy + dz * dz;
                if (distSq > TRAIL_TELEPORT_DIST_SQ) {
                    break;
                }
                if (distSq >= 1.0E-8D) {
                    points.add(pt);
                }
            }
        }
        if (points.size() < 2) {
            return;
        }

        ensureWhiteTrailTexture();
        if (!whiteTrailReady || whiteTrailTexture == null) {
            return;
        }

        int count = points.size();
        float[] px = new float[count];
        float[] py = new float[count];
        float[] pz = new float[count];
        float[] arcDist = new float[count];
        float[] progress = new float[count];
        float[] bodyFade = new float[count];
        float[] borderFade = new float[count];
        float[] nx = new float[count];
        float[] nz = new float[count];

        for (int i = 0; i < count; i++) {
            TrailPoint pt = points.get(i);
            px[i] = (float) (pt.x() - baseX);
            py[i] = (float) (pt.y() - baseY);
            pz[i] = (float) (pt.z() - baseZ);
            if (i > 0) {
                float dx = px[i] - px[i - 1];
                float dy = py[i] - py[i - 1];
                float dz = pz[i] - pz[i - 1];
                arcDist[i] = arcDist[i - 1] + Mth.sqrt(dx * dx + dy * dy + dz * dz);
            }
            float ageRatio = Mth.clamp((float) (now - pt.timeNanos()) / (float) TRAIL_MAX_AGE_NANOS, 0.0F, 1.0F);
            float idxRatio = (float) i / (float) (count - 1);
            progress[i] = (i == count - 1) ? 1.0F : Math.max(ageRatio, idxRatio * 0.65F);
        }

        float totalLen = arcDist[count - 1];
        float detachSoftSpan = Math.min(TRAIL_DETACH_SOFT_DIST, Math.max(0.08F, totalLen * 0.35F));
        for (int i = 0; i < count; i++) {
            float headSoft = active ? 1.0F : Mth.clamp(arcDist[i] / detachSoftSpan, 0.0F, 1.0F);
            bodyFade[i] = trailFade(progress[i]) * headSoft;
            borderFade[i] = trailBorderFade(progress[i]) * headSoft;

            // 垂直方向恒为世界上轴 (0, 1, 0)，这里只求水平切线的正交侧法线 (nx, 0, nz)
            int iPrev = Math.max(0, i - 1);
            int iNext = Math.min(count - 1, i + 1);
            float tx = px[iPrev] - px[iNext];
            float tz = pz[iPrev] - pz[iNext];
            float hLen = Mth.sqrt(tx * tx + tz * tz);
            if (hLen < 1.0E-5F) {
                tx = (float) -backX;
                tz = (float) -backZ;
                hLen = Mth.sqrt(tx * tx + tz * tz);
            }
            if (hLen < 1.0E-5F) {
                nx[i] = 1.0F;
                nz[i] = 0.0F;
            } else {
                nx[i] = -tz / hLen;
                nz[i] = tx / hLen;
            }
        }

        float wallHeight = TRAIL_WALL_TOP_Y - TRAIL_WALL_BOTTOM_Y;
        float yBot = TRAIL_WALL_BOTTOM_Y;
        float yInnerBot = TRAIL_WALL_BOTTOM_Y + wallHeight * TRAIL_WALL_EDGE_FRAC;
        float yInnerTop = TRAIL_WALL_TOP_Y - wallHeight * TRAIL_WALL_EDGE_FRAC;
        float yTop = TRAIL_WALL_TOP_Y;
        float yMid = (TRAIL_WALL_BOTTOM_Y + TRAIL_WALL_TOP_Y) * 0.5F;

        PoseStack.Pose last = pose.last();

        // 1. 中间通透发光冷蓝色主体膜（entityTranslucentEmissive：NO_CULL 天然双面 + 不写深度）
        //    垂直拆分为 3 条无缝拼接子带，实现上下边界更实、中心略透明、头部更凝实、尾端归零的通透渐变
        VertexConsumer bodyVc = buffer.getBuffer(RenderType.entityTranslucentEmissive(whiteTrailTexture, false));
        renderVerticalWallBody(bodyVc, last, count, px, py, pz, arcDist, bodyFade, nx, nz,
                yBot, yInnerBot, yInnerTop, yTop);

        // 2. 加性自发光层（RenderType.eyes + LightTexture.FULL_BRIGHT，双面渲染 360° 可见）：
        //    主体加性冷蓝膜 + 上下柔光辉边 + 上下锐利青白高光边框线 + 头部后轮后缘亮蓝光晕
        VertexConsumer glowVc = buffer.getBuffer(RenderType.eyes(whiteTrailTexture));

        // 2a. 主体加性通透能量膜（增强夜晚及光影/Iris 下的自发光通透质感）
        renderVerticalWallAdditiveBody(glowVc, last, count, px, py, pz, bodyFade, nx, nz,
                yBot, yInnerBot, yInnerTop, yTop);

        // 2b. 上下柔光外溢辉边（从边框峰值向内、外双侧平滑衰减归零，无硬边锯齿）
        renderAdditiveVerticalStrip(glowVc, last, count, px, py, pz, borderFade, nx, nz,
                yTop - TRAIL_BORDER_BLOOM_IN_H, yTop,
                0, 0, 0, 0.0F,
                TRAIL_BLOOM_R, TRAIL_BLOOM_G, TRAIL_BLOOM_B, TRAIL_BLOOM_STRENGTH);
        renderAdditiveVerticalStrip(glowVc, last, count, px, py, pz, borderFade, nx, nz,
                yTop, yTop + TRAIL_BORDER_BLOOM_OUT_H,
                TRAIL_BLOOM_R, TRAIL_BLOOM_G, TRAIL_BLOOM_B, TRAIL_BLOOM_STRENGTH,
                0, 0, 0, 0.0F);
        renderAdditiveVerticalStrip(glowVc, last, count, px, py, pz, borderFade, nx, nz,
                yBot - TRAIL_BORDER_BLOOM_OUT_H, yBot,
                0, 0, 0, 0.0F,
                TRAIL_BLOOM_R, TRAIL_BLOOM_G, TRAIL_BLOOM_B, TRAIL_BLOOM_STRENGTH);
        renderAdditiveVerticalStrip(glowVc, last, count, px, py, pz, borderFade, nx, nz,
                yBot, yBot + TRAIL_BORDER_BLOOM_IN_H,
                TRAIL_BLOOM_R, TRAIL_BLOOM_G, TRAIL_BLOOM_B, TRAIL_BLOOM_STRENGTH,
                0, 0, 0, 0.0F);

        // 2c. 上下两条锐利明亮青白色核心高光边框线
        renderAdditiveVerticalStrip(glowVc, last, count, px, py, pz, borderFade, nx, nz,
                yTop - TRAIL_BORDER_CORE_HALF_H, yTop + TRAIL_BORDER_CORE_HALF_H,
                TRAIL_BORDER_CORE_R, TRAIL_BORDER_CORE_G, TRAIL_BORDER_CORE_B, TRAIL_BORDER_CORE_STRENGTH,
                TRAIL_BORDER_CORE_R, TRAIL_BORDER_CORE_G, TRAIL_BORDER_CORE_B, TRAIL_BORDER_CORE_STRENGTH);
        renderAdditiveVerticalStrip(glowVc, last, count, px, py, pz, borderFade, nx, nz,
                yBot - TRAIL_BORDER_CORE_HALF_H, yBot + TRAIL_BORDER_CORE_HALF_H,
                TRAIL_BORDER_CORE_R, TRAIL_BORDER_CORE_G, TRAIL_BORDER_CORE_B, TRAIL_BORDER_CORE_STRENGTH,
                TRAIL_BORDER_CORE_R, TRAIL_BORDER_CORE_G, TRAIL_BORDER_CORE_B, TRAIL_BORDER_CORE_STRENGTH);

        // 2d. 头部紧贴后轮后缘处的柔和加性亮蓝光晕（激活时让光墙自然从后轮“拉出”）
        if (active) {
            renderVerticalWallHeadHalo(glowVc, last, count, px, py, pz, arcDist, bodyFade, nx, nz,
                    yBot, yMid, yTop);
        }
    }

    /** 拖尾主体淡出曲线：前半段饱满维持亮度，后半段丝滑归零。 */
    private static float trailFade(float progress) {
        float inv = Mth.clamp(1.0F - progress, 0.0F, 1.0F);
        return inv * (0.45F + 0.55F * inv);
    }

    /** 上下光刃淡出曲线：略长于主体膜维持锐利边缘，尾端同样平滑归零。 */
    private static float trailBorderFade(float progress) {
        float inv = Mth.clamp(1.0F - progress, 0.0F, 1.0F);
        return Mth.clamp(inv * (0.65F + 0.45F * inv), 0.0F, 1.0F);
    }

    /** 头部后轮后缘光晕沿轨迹弧长的包络：在后轮后缘（约 0.56 格）最亮，向后平滑衰减至 0。 */
    private static float headHaloFactor(float dist) {
        if (dist >= TRAIL_HEAD_GLOW_END_DIST) {
            return 0.0F;
        }
        if (dist <= TRAIL_HEAD_GLOW_PEAK_DIST) {
            float t = Mth.clamp(dist / TRAIL_HEAD_GLOW_PEAK_DIST, 0.0F, 1.0F);
            return 0.52F + 0.48F * t;
        }
        float u = Mth.clamp((TRAIL_HEAD_GLOW_END_DIST - dist)
                / (TRAIL_HEAD_GLOW_END_DIST - TRAIL_HEAD_GLOW_PEAK_DIST), 0.0F, 1.0F);
        return u * u;
    }

    /** 绘制通透冷蓝色主体膜（3 条垂直无缝拼接子带：下过渡 + 中心通透 + 上过渡）。 */
    private static void renderVerticalWallBody(VertexConsumer vc, PoseStack.Pose pose, int count,
                                               float[] px, float[] py, float[] pz,
                                               float[] arcDist, float[] fade,
                                               float[] nx, float[] nz,
                                               float yBot, float yInnerBot, float yInnerTop, float yTop) {
        for (int i = 0; i < count - 1; i++) {
            float f0 = fade[i];
            float f1 = fade[i + 1];
            if (f0 <= 1.0E-4F && f1 <= 1.0E-4F) {
                continue;
            }
            // 靠近后轮头部略微更实，自然过渡到后段通透感
            float h0 = 1.0F + 0.20F * (float) Math.exp(-arcDist[i] / 1.5F);
            float h1 = 1.0F + 0.20F * (float) Math.exp(-arcDist[i + 1] / 1.5F);
            int ea0 = Mth.clamp(Math.round(TRAIL_BODY_EDGE_ALPHA * f0 * h0), 0, 235);
            int ea1 = Mth.clamp(Math.round(TRAIL_BODY_EDGE_ALPHA * f1 * h1), 0, 235);
            int ma0 = Mth.clamp(Math.round(TRAIL_BODY_MID_ALPHA * f0 * h0), 0, 200);
            int ma1 = Mth.clamp(Math.round(TRAIL_BODY_MID_ALPHA * f1 * h1), 0, 200);
            if (ea0 <= 0 && ea1 <= 0 && ma0 <= 0 && ma1 <= 0) {
                continue;
            }

            float x0 = px[i], z0 = pz[i], yBase0 = py[i];
            float x1 = px[i + 1], z1 = pz[i + 1], yBase1 = py[i + 1];
            float fnx = nx[i], fnz = nz[i];

            // 下过渡带：yBot（亮青蓝较实）→ yInnerBot（电光蓝通透）
            addGradientQuad(vc, pose,
                    x0, yBase0 + yBot, z0, 0.0F, 0.0F, TRAIL_BODY_EDGE_R, TRAIL_BODY_EDGE_G, TRAIL_BODY_EDGE_B, ea0,
                    x0, yBase0 + yInnerBot, z0, 0.0F, 1.0F, TRAIL_BODY_MID_R, TRAIL_BODY_MID_G, TRAIL_BODY_MID_B, ma0,
                    x1, yBase1 + yInnerBot, z1, 1.0F, 1.0F, TRAIL_BODY_MID_R, TRAIL_BODY_MID_G, TRAIL_BODY_MID_B, ma1,
                    x1, yBase1 + yBot, z1, 1.0F, 0.0F, TRAIL_BODY_EDGE_R, TRAIL_BODY_EDGE_G, TRAIL_BODY_EDGE_B, ea1,
                    fnx, 0.0F, fnz);
            // 中间主带：yInnerBot → yInnerTop（通透电光冷蓝）
            addGradientQuad(vc, pose,
                    x0, yBase0 + yInnerBot, z0, 0.0F, 0.0F, TRAIL_BODY_MID_R, TRAIL_BODY_MID_G, TRAIL_BODY_MID_B, ma0,
                    x0, yBase0 + yInnerTop, z0, 0.0F, 1.0F, TRAIL_BODY_MID_R, TRAIL_BODY_MID_G, TRAIL_BODY_MID_B, ma0,
                    x1, yBase1 + yInnerTop, z1, 1.0F, 1.0F, TRAIL_BODY_MID_R, TRAIL_BODY_MID_G, TRAIL_BODY_MID_B, ma1,
                    x1, yBase1 + yInnerBot, z1, 1.0F, 0.0F, TRAIL_BODY_MID_R, TRAIL_BODY_MID_G, TRAIL_BODY_MID_B, ma1,
                    fnx, 0.0F, fnz);
            // 上过渡带：yInnerTop（电光蓝通透）→ yTop（亮青蓝较实）
            addGradientQuad(vc, pose,
                    x0, yBase0 + yInnerTop, z0, 0.0F, 0.0F, TRAIL_BODY_MID_R, TRAIL_BODY_MID_G, TRAIL_BODY_MID_B, ma0,
                    x0, yBase0 + yTop, z0, 0.0F, 1.0F, TRAIL_BODY_EDGE_R, TRAIL_BODY_EDGE_G, TRAIL_BODY_EDGE_B, ea0,
                    x1, yBase1 + yTop, z1, 1.0F, 1.0F, TRAIL_BODY_EDGE_R, TRAIL_BODY_EDGE_G, TRAIL_BODY_EDGE_B, ea1,
                    x1, yBase1 + yInnerTop, z1, 1.0F, 0.0F, TRAIL_BODY_MID_R, TRAIL_BODY_MID_G, TRAIL_BODY_MID_B, ma1,
                    fnx, 0.0F, fnz);
        }
    }

    /** 绘制加性自发光冷蓝能量膜（3 条垂直子带，双面渲染）。 */
    private static void renderVerticalWallAdditiveBody(VertexConsumer vc, PoseStack.Pose pose, int count,
                                                       float[] px, float[] py, float[] pz,
                                                       float[] fade, float[] nx, float[] nz,
                                                       float yBot, float yInnerBot, float yInnerTop, float yTop) {
        renderAdditiveVerticalStrip(vc, pose, count, px, py, pz, fade, nx, nz,
                yBot, yInnerBot,
                TRAIL_BODY_EDGE_R, TRAIL_BODY_EDGE_G, TRAIL_BODY_EDGE_B, TRAIL_BODY_ADD_EDGE_STRENGTH,
                TRAIL_BODY_MID_R, TRAIL_BODY_MID_G, TRAIL_BODY_MID_B, TRAIL_BODY_ADD_MID_STRENGTH);
        renderAdditiveVerticalStrip(vc, pose, count, px, py, pz, fade, nx, nz,
                yInnerBot, yInnerTop,
                TRAIL_BODY_MID_R, TRAIL_BODY_MID_G, TRAIL_BODY_MID_B, TRAIL_BODY_ADD_MID_STRENGTH,
                TRAIL_BODY_MID_R, TRAIL_BODY_MID_G, TRAIL_BODY_MID_B, TRAIL_BODY_ADD_MID_STRENGTH);
        renderAdditiveVerticalStrip(vc, pose, count, px, py, pz, fade, nx, nz,
                yInnerTop, yTop,
                TRAIL_BODY_MID_R, TRAIL_BODY_MID_G, TRAIL_BODY_MID_B, TRAIL_BODY_ADD_MID_STRENGTH,
                TRAIL_BODY_EDGE_R, TRAIL_BODY_EDGE_G, TRAIL_BODY_EDGE_B, TRAIL_BODY_ADD_EDGE_STRENGTH);
    }

    /** 绘制单条竖直加性渐变光带（双面，配合 {@link RenderType#eyes(ResourceLocation)}）。 */
    private static void renderAdditiveVerticalStrip(VertexConsumer vc, PoseStack.Pose pose, int count,
                                                    float[] px, float[] py, float[] pz,
                                                    float[] fade, float[] nx, float[] nz,
                                                    float yLow, float yHigh,
                                                    int lowR, int lowG, int lowB, float lowStrength,
                                                    int highR, int highG, int highB, float highStrength) {
        for (int i = 0; i < count - 1; i++) {
            float f0 = fade[i];
            float f1 = fade[i + 1];
            if (f0 <= 1.0E-4F && f1 <= 1.0E-4F) {
                continue;
            }
            float ls0 = lowStrength * f0;
            float ls1 = lowStrength * f1;
            float hs0 = highStrength * f0;
            float hs1 = highStrength * f1;

            int lr0 = Mth.clamp(Math.round(lowR * ls0), 0, 255);
            int lg0 = Mth.clamp(Math.round(lowG * ls0), 0, 255);
            int lb0 = Mth.clamp(Math.round(lowB * ls0), 0, 255);
            int la0 = Mth.clamp(Math.round(255.0F * ls0), 0, 255);

            int lr1 = Mth.clamp(Math.round(lowR * ls1), 0, 255);
            int lg1 = Mth.clamp(Math.round(lowG * ls1), 0, 255);
            int lb1 = Mth.clamp(Math.round(lowB * ls1), 0, 255);
            int la1 = Mth.clamp(Math.round(255.0F * ls1), 0, 255);

            int hr0 = Mth.clamp(Math.round(highR * hs0), 0, 255);
            int hg0 = Mth.clamp(Math.round(highG * hs0), 0, 255);
            int hb0 = Mth.clamp(Math.round(highB * hs0), 0, 255);
            int ha0 = Mth.clamp(Math.round(255.0F * hs0), 0, 255);

            int hr1 = Mth.clamp(Math.round(highR * hs1), 0, 255);
            int hg1 = Mth.clamp(Math.round(highG * hs1), 0, 255);
            int hb1 = Mth.clamp(Math.round(highB * hs1), 0, 255);
            int ha1 = Mth.clamp(Math.round(255.0F * hs1), 0, 255);

            if (la0 <= 0 && la1 <= 0 && ha0 <= 0 && ha1 <= 0) {
                continue;
            }

            addDoubleSidedGradientQuad(vc, pose,
                    px[i], py[i] + yLow, pz[i], 0.0F, 0.0F, lr0, lg0, lb0, la0,
                    px[i], py[i] + yHigh, pz[i], 0.0F, 1.0F, hr0, hg0, hb0, ha0,
                    px[i + 1], py[i + 1] + yHigh, pz[i + 1], 1.0F, 1.0F, hr1, hg1, hb1, ha1,
                    px[i + 1], py[i + 1] + yLow, pz[i + 1], 1.0F, 0.0F, lr1, lg1, lb1, la1,
                    nx[i], 0.0F, nz[i]);
        }
    }

    /** 绘制头部紧贴后轮后缘的柔和加性亮蓝光晕，使光墙自然从后轮“拉出”。 */
    private static void renderVerticalWallHeadHalo(VertexConsumer vc, PoseStack.Pose pose, int count,
                                                   float[] px, float[] py, float[] pz,
                                                   float[] arcDist, float[] fade,
                                                   float[] nx, float[] nz,
                                                   float yBot, float yMid, float yTop) {
        for (int i = 0; i < count - 1; i++) {
            float h0 = headHaloFactor(arcDist[i]) * fade[i];
            float h1 = headHaloFactor(arcDist[i + 1]) * fade[i + 1];
            if (h0 <= 1.0E-4F && h1 <= 1.0E-4F) {
                if (arcDist[i] > TRAIL_HEAD_GLOW_END_DIST) {
                    break;
                }
                continue;
            }

            float ms0 = TRAIL_HEAD_MID_STRENGTH * h0;
            float ms1 = TRAIL_HEAD_MID_STRENGTH * h1;
            float es0 = TRAIL_HEAD_EDGE_STRENGTH * h0;
            float es1 = TRAIL_HEAD_EDGE_STRENGTH * h1;

            int mr0 = Mth.clamp(Math.round(TRAIL_HEAD_MID_R * ms0), 0, 255);
            int mg0 = Mth.clamp(Math.round(TRAIL_HEAD_MID_G * ms0), 0, 255);
            int mb0 = Mth.clamp(Math.round(TRAIL_HEAD_MID_B * ms0), 0, 255);
            int ma0 = Mth.clamp(Math.round(255.0F * ms0), 0, 255);

            int mr1 = Mth.clamp(Math.round(TRAIL_HEAD_MID_R * ms1), 0, 255);
            int mg1 = Mth.clamp(Math.round(TRAIL_HEAD_MID_G * ms1), 0, 255);
            int mb1 = Mth.clamp(Math.round(TRAIL_HEAD_MID_B * ms1), 0, 255);
            int ma1 = Mth.clamp(Math.round(255.0F * ms1), 0, 255);

            int er0 = Mth.clamp(Math.round(TRAIL_HEAD_EDGE_R * es0), 0, 255);
            int eg0 = Mth.clamp(Math.round(TRAIL_HEAD_EDGE_G * es0), 0, 255);
            int eb0 = Mth.clamp(Math.round(TRAIL_HEAD_EDGE_B * es0), 0, 255);
            int ea0 = Mth.clamp(Math.round(255.0F * es0), 0, 255);

            int er1 = Mth.clamp(Math.round(TRAIL_HEAD_EDGE_R * es1), 0, 255);
            int eg1 = Mth.clamp(Math.round(TRAIL_HEAD_EDGE_G * es1), 0, 255);
            int eb1 = Mth.clamp(Math.round(TRAIL_HEAD_EDGE_B * es1), 0, 255);
            int ea1 = Mth.clamp(Math.round(255.0F * es1), 0, 255);

            // 下半光晕：yBot → yMid（中心更亮偏青白）
            addDoubleSidedGradientQuad(vc, pose,
                    px[i], py[i] + yBot, pz[i], 0.0F, 0.0F, er0, eg0, eb0, ea0,
                    px[i], py[i] + yMid, pz[i], 0.0F, 1.0F, mr0, mg0, mb0, ma0,
                    px[i + 1], py[i + 1] + yMid, pz[i + 1], 1.0F, 1.0F, mr1, mg1, mb1, ma1,
                    px[i + 1], py[i + 1] + yBot, pz[i + 1], 1.0F, 0.0F, er1, eg1, eb1, ea1,
                    nx[i], 0.0F, nz[i]);
            // 上半光晕：yMid → yTop
            addDoubleSidedGradientQuad(vc, pose,
                    px[i], py[i] + yMid, pz[i], 0.0F, 0.0F, mr0, mg0, mb0, ma0,
                    px[i], py[i] + yTop, pz[i], 0.0F, 1.0F, er0, eg0, eb0, ea0,
                    px[i + 1], py[i + 1] + yTop, pz[i + 1], 1.0F, 1.0F, er1, eg1, eb1, ea1,
                    px[i + 1], py[i + 1] + yMid, pz[i + 1], 1.0F, 0.0F, mr1, mg1, mb1, ma1,
                    nx[i], 0.0F, nz[i]);
        }
    }

    /** 绘制单面渐变色 quad（用于 {@code entityTranslucentEmissive} 等天然 NO_CULL 双面管线）。 */
    private static void addGradientQuad(VertexConsumer vc, PoseStack.Pose pose,
                                        float ax, float ay, float az, float au, float av, int ar, int ag, int ab, int aa,
                                        float bx, float by, float bz, float bu, float bv, int br, int bg, int bb, int ba,
                                        float cx, float cy, float cz, float cu, float cv, int cr, int cg, int cb, int ca,
                                        float dx, float dy, float dz, float du, float dv, int dr, int dg, int db, int da,
                                        float nx, float ny, float nz) {
        vertex(vc, pose, ax, ay, az, au, av, aa, nx, ny, nz, ar, ag, ab);
        vertex(vc, pose, bx, by, bz, bu, bv, ba, nx, ny, nz, br, bg, bb);
        vertex(vc, pose, cx, cy, cz, cu, cv, ca, nx, ny, nz, cr, cg, cb);
        vertex(vc, pose, dx, dy, dz, du, dv, da, nx, ny, nz, dr, dg, db);
    }

    /** 绘制正反双面渐变色 quad（用于 {@code RenderType.eyes} 等启用背面剔除的加性发光管线）。 */
    private static void addDoubleSidedGradientQuad(VertexConsumer vc, PoseStack.Pose pose,
                                                   float ax, float ay, float az, float au, float av, int ar, int ag, int ab, int aa,
                                                   float bx, float by, float bz, float bu, float bv, int br, int bg, int bb, int ba,
                                                   float cx, float cy, float cz, float cu, float cv, int cr, int cg, int cb, int ca,
                                                   float dx, float dy, float dz, float du, float dv, int dr, int dg, int db, int da,
                                                   float nx, float ny, float nz) {
        vertex(vc, pose, ax, ay, az, au, av, aa, nx, ny, nz, ar, ag, ab);
        vertex(vc, pose, bx, by, bz, bu, bv, ba, nx, ny, nz, br, bg, bb);
        vertex(vc, pose, cx, cy, cz, cu, cv, ca, nx, ny, nz, cr, cg, cb);
        vertex(vc, pose, dx, dy, dz, du, dv, da, nx, ny, nz, dr, dg, db);

        vertex(vc, pose, dx, dy, dz, du, dv, da, -nx, -ny, -nz, dr, dg, db);
        vertex(vc, pose, cx, cy, cz, cu, cv, ca, -nx, -ny, -nz, cr, cg, cb);
        vertex(vc, pose, bx, by, bz, bu, bv, ba, -nx, -ny, -nz, br, bg, bb);
        vertex(vc, pose, ax, ay, az, au, av, aa, -nx, -ny, -nz, ar, ag, ab);
    }

    /** 定期清理超过 1500ms 无更新的实体轨迹，防止切世界或实体卸载造成内存泄漏。 */
    private static void pruneStaleTrails(long now) {
        if (BLUE_TRAILS.isEmpty() || now - lastTrailPruneNanos < TRAIL_STALE_ENTITY_NANOS) {
            return;
        }
        lastTrailPruneNanos = now;
        BLUE_TRAILS.entrySet().removeIf(entry -> {
            ArrayDeque<TrailPoint> q = entry.getValue();
            TrailPoint head = q.peekFirst();
            return head == null || (now - head.timeNanos()) > TRAIL_STALE_ENTITY_NANOS;
        });
    }

    @Override
    public net.minecraft.world.phys.Vec3 getRenderOffset(YouthMountEntity entity, float partialTick) {
        return net.minecraft.world.phys.Vec3.ZERO;
    }
}
