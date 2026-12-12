package com.besson.dice_game.client.compat.geckolib;

import java.util.concurrent.atomic.AtomicBoolean;

import javax.annotation.Nullable;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.client.arena.ArenaCaCinematics;
import com.besson.dice_game.combat.KongfuTrigger;
import com.besson.dice_game.compat.geckolib.GeckoLibCompat;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import org.joml.Quaternionf;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.LivingEntity;
/**
 * 星斗场 GeckoLib 4 渲染器的客户端安全门面（严格软依赖隔离）。
 *
 * <h2>零 {@code NoClassDefFoundError} 隔离机制（参照 {@code CreateCrankClient} 范式）</h2>
 * <p>本外层类<b>绝不 import 或引用任何 {@code software.bernie.geckolib.*} 类型</b>，
 * 也不在字段或方法签名中出现 {@code ArenaFighterGeoRenderer} 等实现类。
 * 所有 GeckoLib 类型仅存在于嵌套静态类 {@link Impl} 内部；JVM 规范保证只在首次主动执行
 * {@code Impl} 的方法时才加载并校验 {@code Impl}。</p>
 *
 * <p>外层每个入口方法先检查 {@link GeckoLibCompat#isLoaded()}，未安装 GeckoLib 4 时直接返回
 * {@code false} / 兜底值，永远不会触碰 {@link Impl}，彻底杜绝 {@code NoClassDefFoundError}。</p>
 */
public final class ArenaGeckoBridge {

    /** 锦鲤「CA 月牙醉崩」完整双人电影级大招标识（10.86s / 19 镜头 + S01 双层 3D 飘带）。 */
    public static final String ANIM_CA = "animation.dice_game.ca";

    /** 锦鲤「爆回」（Bakkai）动画名（默认正式招式，3.10s）。 */
    public static final String ANIM_BAKKAI = "animation.dice_game.bakkai";

    /** 兜底静立动画名（与 arena_kongfu.animation.json 约定一致）。 */
    public static final String ANIM_IDLE = "animation.dice_game.idle";

    /** CA 默认完整播放时长（秒）。 */
    public static final float DEFAULT_CA_WINDOW_SEC = 10.86f;

    /** 爆回默认完整播放时长（秒）。 */
    public static final float DEFAULT_BAKKAI_WINDOW_SEC = 3.10f;


    /** 攻方槽位 ID（用于隔离攻防双方的 GeckoLib 骨骼快照）。 */
    public static final long SLOT_ATTACKER = 1L;

    /** 守方槽位 ID（预留，用于后续守方受击/反击大招动画）。 */
    public static final long SLOT_DEFENDER = 2L;

    private static final AtomicBoolean WARN_LOGGED = new AtomicBoolean(false);
    private static final AtomicBoolean DISABLED_BY_LINKAGE = new AtomicBoolean(false);

    private ArenaGeckoBridge() {
    }

    /** 当前客户端是否具备调用 GeckoLib 4 渲染的能力。 */
    public static boolean isAvailable() {
        return GeckoLibCompat.isLoaded() && !DISABLED_BY_LINKAGE.get();
    }

    /** 判断指定动画 ID 是否为「CA 月牙醉崩」双人电影级演出。 */
    public static boolean isCaAnim(@Nullable String animName) {
        return ANIM_CA.equals(animName);
    }

    /**
     * 查询 CA 全套客户端资源（分镜 JSON + 双人 13 骨动画 + S01 独立飘带）是否已就绪。
     */
    public static boolean isCaReady() {
        if (!isAvailable()) {
            return false;
        }
        try {
            return Impl.isCaReady();
        } catch (LinkageError err) {
            DISABLED_BY_LINKAGE.set(true);
            warnOnce("GeckoLib 4 CA 资源就绪检测链接异常，已自动回退原版渲染", err);
            return false;
        } catch (Throwable t) {
            warnOnce("GeckoLib 4 CA 资源就绪检测异常", t);
            return false;
        }
    }

    /**
     * 查询指定动画是否已在 GeckoLib 缓存中就绪；未装 GeckoLib 或发生异常返回 {@code false}。
     */
    public static boolean hasAnimation(String animName) {
        if (!isAvailable() || animName == null || animName.isEmpty()) {
            return false;
        }
        if (isCaAnim(animName)) {
            return isCaReady();
        }
        try {
            return Impl.hasAnimation(animName);
        } catch (LinkageError err) {
            DISABLED_BY_LINKAGE.set(true);
            warnOnce("GeckoLib 4 动画存在性检查链接异常，已自动回退原版渲染", err);
            return false;
        } catch (Throwable t) {
            warnOnce("GeckoLib 4 动画存在性检查异常", t);
            return false;
        }
    }

    /**
     * 在星斗场界面内渲染 CA 全屏 3D 透视电影舞台（3D 方块地台 + 双人角色 + S01 双层 3D 飘带）。
     *
     * @return 成功渲染后返回当前帧镜头采样 {@link ArenaCaCinematics.CameraSample}（供外层绘制 2D 电影后期）；
     *         未装 GeckoLib、资产未就绪或异常时返回 {@code null}，由调用方安全回退传统舞台。
     */
    @Nullable
    public static ArenaCaCinematics.CameraSample renderCaStage(GuiGraphics g, int width, int height,
                                                               AbstractClientPlayer attacker,
                                                               @Nullable LivingEntity defender,
                                                               float elapsedSec,
                                                               boolean defHurtFlash,
                                                               float shakePx) {
        if (!isAvailable() || g == null || attacker == null || width <= 0 || height <= 0) {
            return null;
        }
        try {
            return Impl.renderCaStage(g, width, height, attacker, defender, elapsedSec, defHurtFlash, shakePx);
        } catch (LinkageError err) {
            DISABLED_BY_LINKAGE.set(true);
            warnOnce("GeckoLib 4 CA 3D 舞台渲染链接异常，已自动回退原版星斗场渲染", err);
            return null;
        } catch (Throwable t) {
            warnOnce("GeckoLib 4 CA 3D 舞台渲染异常，本次回退原版星斗场渲染", t);
            return null;
        }
    }

    /**
     * 在世界渲染层（Iris 实体/阴影阶段）渲染 CA 3D 舞台的不透明主体（实心地台 + 双人角色），
     * 保持严格 GeckoLib 软依赖隔离，供 {@code client/compat/iris} 安全调用。
     */
    public static boolean renderCaWorldOpaque(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                              AbstractClientPlayer attacker, @Nullable LivingEntity defender,
                                              ArenaCaCinematics.CameraSample cam, float elapsedSec,
                                              boolean defHurtFlash, boolean drawFloor,
                                              int basePackedLight, boolean shadowPass) {
        if (!isAvailable() || stagePose == null || buf == null || attacker == null || cam == null) {
            return false;
        }
        try {
            return Impl.renderCaWorldOpaque(stagePose, buf, attacker, defender, cam, elapsedSec,
                    defHurtFlash, drawFloor, basePackedLight, shadowPass);
        } catch (LinkageError err) {
            DISABLED_BY_LINKAGE.set(true);
            warnOnce("GeckoLib 4 CA 世界舞台渲染链接异常，已自动回退原版渲染", err);
            return false;
        } catch (Throwable t) {
            warnOnce("GeckoLib 4 CA 世界舞台不透明渲染异常", t);
            return false;
        }
    }

    /**
     * 在世界渲染层（Iris 半透明/自发光阶段）渲染 CA 舞台渐隐裙边、S01 双层 3D 发光飘带与街霸6打击特效。
     */
    public static boolean renderCaWorldTranslucent(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                                   AbstractClientPlayer attacker,
                                                   ArenaCaCinematics.CameraSample cam, float elapsedSec,
                                                   boolean drawFloor, int basePackedLight,
                                                   Quaternionf camRotation) {
        if (!isAvailable() || stagePose == null || buf == null || attacker == null || cam == null) {
            return false;
        }
        try {
            return Impl.renderCaWorldTranslucent(stagePose, buf, attacker, cam, elapsedSec,
                    drawFloor, basePackedLight, camRotation);
        } catch (LinkageError err) {
            DISABLED_BY_LINKAGE.set(true);
            warnOnce("GeckoLib 4 CA 世界特效渲染链接异常，已自动回退原版渲染", err);
            return false;
        } catch (Throwable t) {
            warnOnce("GeckoLib 4 CA 世界特效渲染异常", t);
            return false;
        }
    }

    /**
     * 在 Iris 世界渲染层或阴影阶段渲染爆回 / 自定义招式攻方 13 骨模型（保持 GeckoLib 严格软依赖隔离）。
     */
    public static boolean renderCustomFighterInWorld(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                                     AbstractClientPlayer player, String animName,
                                                     float elapsedSec, long slotId, int packedLight) {
        if (!isAvailable() || stagePose == null || buf == null || player == null
                || animName == null || animName.isEmpty()) {
            return false;
        }
        try {
            return Impl.renderCustomFighterInWorld(stagePose, buf, player, animName, elapsedSec, slotId, packedLight);
        } catch (LinkageError err) {
            DISABLED_BY_LINKAGE.set(true);
            warnOnce("GeckoLib 4 世界招式模型渲染链接异常，已自动回退原版渲染", err);
            return false;
        } catch (Throwable t) {
            warnOnce("GeckoLib 4 世界招式模型渲染异常", t);
            return false;
        }
    }
    /**
     * 在星斗场 GUI 中使用 GeckoLib 4 渲染玩家招式动画（支持任意 {@code animName}）。
     *
     * @param g          GUI 绘制上下文
     * @param player     提供皮肤与 Wide/Slim 体型的玩家实体
     * @param x          脚底屏幕 X 坐标
     * @param y          脚底屏幕 Y 坐标（已含脚底贴地补偿）
     * @param scale      与原版实体相同的 GUI 缩放系数
     * @param yawDeg     朝向偏航角（度；攻方 -56°，守方 +56°）
     * @param elapsedSec 动画已播放时间（秒，连续浮点）
     * @param animName   Bedrock 动画名（如 {@link #ANIM_BAKKAI}）
     * @param slotId     角色槽位 ID（如 {@link #SLOT_ATTACKER}）
     * @return {@code true} = 已完成渲染；{@code false} = 未装 GeckoLib、资产未就绪或发生异常（调用方应无缝回退原版渲染）
     */
    public static boolean renderPlayerAttack(GuiGraphics g, AbstractClientPlayer player,
                                             float x, float y, float scale, float yawDeg,
                                             float elapsedSec, String animName, long slotId) {
        return renderPlayerAttack(g, player, x, y, scale, yawDeg, elapsedSec, animName, slotId, false);
    }

    /**
     * 同上，外加 {@code mirrorX}（守方反击爆回用：把动画在屏幕 X 方向镜像成「从右往左」）。
     */
    public static boolean renderPlayerAttack(GuiGraphics g, AbstractClientPlayer player,
                                             float x, float y, float scale, float yawDeg,
                                             float elapsedSec, String animName, long slotId,
                                             boolean mirrorX) {
        if (!isAvailable() || g == null || player == null || animName == null || animName.isEmpty()) {
            return false;
        }
        try {
            return Impl.renderPlayerAttack(g, player, x, y, scale, yawDeg, elapsedSec, animName, slotId, mirrorX);
        } catch (LinkageError err) {
            DISABLED_BY_LINKAGE.set(true);
            warnOnce("GeckoLib 4 运行期链接异常，已自动回退原版星斗场渲染", err);
            return false;
        } catch (Throwable t) {
            warnOnce("GeckoLib 4 GUI 渲染异常，本次回退原版星斗场渲染", t);
            return false;
        }
    }

    /**
     * 查询指定招式的实际动画总时长（秒）；未装 GeckoLib 或资源未加载时返回 {@code fallbackSec}。
     */
    public static float getAnimationDurationSec(String animName, float fallbackSec) {
        if (!isAvailable() || animName == null || animName.isEmpty()) {
            return fallbackSec;
        }
        try {
            return Impl.getAnimationDurationSec(animName, fallbackSec);
        } catch (LinkageError err) {
            DISABLED_BY_LINKAGE.set(true);
            warnOnce("GeckoLib 4 动画时长查询链接异常，已回退默认时长", err);
            return fallbackSec;
        } catch (Throwable t) {
            warnOnce("GeckoLib 4 动画时长查询异常，已回退默认时长", t);
            return fallbackSec;
        }
    }

    /**
     * 解析指定招式的完整播放总时长（秒）：优先读 GeckoLib 烘焙动画时长，并与
     * {@link KongfuTrigger.AttackAnimSpec#totalSeconds()} 兜底对齐（确保至少播满规格总时长，不截断）。
     */
    public static float resolveTotalDurationSec(String animName) {
        KongfuTrigger.AttackAnimSpec spec = KongfuTrigger.byId(animName);
        float fallback = spec != null ? spec.totalSeconds() : DEFAULT_BAKKAI_WINDOW_SEC;
        float baked = getAnimationDurationSec(animName, fallback);
        return spec != null ? Math.max(baked, spec.totalSeconds()) : baked;
    }

    /** Release one render-only pursuit actor without touching either participant slot. */
    public static void releaseSlot(long slotId) {
        if (slotId < 1024L || !isAvailable()) return;
        try { Impl.RENDERER.releaseSlot(slotId); } catch (LinkageError ignored) { }
    }

    /** Scoped pursuit rendering never inherits the main actor's golden aura. */
    public static boolean renderPursuitGui(GuiGraphics g, AbstractClientPlayer player,
            float x, float y, float scale, float elapsed, String anim, long slot, boolean mirror) {
        if (!isAvailable()) return false;
        boolean previous = ArenaFighterGeoRenderer.goldenAuraActive;
        try {
            ArenaFighterGeoRenderer.goldenAuraActive = false;
            return renderPlayerAttack(g, player, x, y, scale, 0f, elapsed, anim, slot, mirror);
        } finally { ArenaFighterGeoRenderer.goldenAuraActive = previous; }
    }

    public static boolean renderPursuitWorld(PoseStack pose, MultiBufferSource.BufferSource buf,
            AbstractClientPlayer player, String anim, float elapsed, long slot, int light) {
        if (!isAvailable()) return false;
        boolean previous = ArenaFighterGeoRenderer.goldenAuraActive;
        try {
            ArenaFighterGeoRenderer.goldenAuraActive = false;
            return renderCustomFighterInWorld(pose, buf, player, anim, elapsed, slot, light);
        } finally { ArenaFighterGeoRenderer.goldenAuraActive = previous; }
    }

    /** 重置全部槽位的动画播放状态（新回合或退出星斗场时调用）。 */
    public static void resetSession() {
        if (!isAvailable()) {
            return;
        }
        try {
            Impl.resetSession();
        } catch (LinkageError err) {
            DISABLED_BY_LINKAGE.set(true);
            warnOnce("GeckoLib 4 会话重置链接异常", err);
        } catch (Throwable t) {
            warnOnce("GeckoLib 4 会话重置异常", t);
        }
    }

    private static void warnOnce(String msg, Throwable t) {
        if (WARN_LOGGED.compareAndSet(false, true)) {
            DiceGameMod.LOGGER.warn("[星斗场] {}", msg, t);
        }
    }

    /**
     * 延迟加载代理类：仅在 {@link GeckoLibCompat#isLoaded()} 为 true 后首次调用时由 JVM 加载。
     */
    private static final class Impl {

        private static final ArenaFighterGeoRenderer RENDERER = new ArenaFighterGeoRenderer();
        private static final ArenaCaVfxGeoRenderer VFX_RENDERER = new ArenaCaVfxGeoRenderer();
        private static final ArenaCaStageRenderer CA_STAGE = new ArenaCaStageRenderer(RENDERER, VFX_RENDERER);

        private Impl() {
        }

        static boolean isCaReady() {
            return CA_STAGE.isReady();
        }

        static boolean hasAnimation(String animName) {
            return RENDERER.hasAnimation(animName);
        }

        @Nullable
        static ArenaCaCinematics.CameraSample renderCaStage(GuiGraphics g, int width, int height,
                                                            AbstractClientPlayer attacker,
                                                            @Nullable LivingEntity defender,
                                                            float elapsedSec,
                                                            boolean defHurtFlash,
                                                            float shakePx) {
            return CA_STAGE.renderStage(g, width, height, attacker, defender, elapsedSec, defHurtFlash, shakePx);
        }

        static boolean renderCaWorldOpaque(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                           AbstractClientPlayer attacker, @Nullable LivingEntity defender,
                                           ArenaCaCinematics.CameraSample cam, float elapsedSec,
                                           boolean defHurtFlash, boolean drawFloor,
                                           int basePackedLight, boolean shadowPass) {
            return CA_STAGE.renderWorldOpaque(stagePose, buf, attacker, defender, cam, elapsedSec,
                    defHurtFlash, drawFloor, basePackedLight, shadowPass);
        }

        static boolean renderCaWorldTranslucent(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                                AbstractClientPlayer attacker,
                                                ArenaCaCinematics.CameraSample cam, float elapsedSec,
                                                boolean drawFloor, int basePackedLight,
                                                Quaternionf camRotation) {
            return CA_STAGE.renderWorldTranslucent(stagePose, buf, attacker, cam, elapsedSec,
                    drawFloor, basePackedLight, camRotation);
        }

        static boolean renderCustomFighterInWorld(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                                  AbstractClientPlayer player, String animName,
                                                  float elapsedSec, long slotId, int packedLight) {
            return CA_STAGE.renderCustomFighterInWorld(stagePose, buf, player, animName, elapsedSec, slotId, packedLight);
        }

        static boolean renderPlayerAttack(GuiGraphics g, AbstractClientPlayer player,
                                          float x, float y, float scale, float yawDeg,
                                          float elapsedSec, String animName, long slotId,
                                          boolean mirrorX) {
            return RENDERER.renderInGui(g, player, x, y, scale, yawDeg, elapsedSec, animName, slotId, mirrorX);
        }

        static float getAnimationDurationSec(String animName, float fallbackSec) {
            String queryName = ANIM_CA.equals(animName) ? ArenaFighterAnimatable.ANIM_CA_ATK : animName;
            return RENDERER.getAnimationDurationSec(queryName, fallbackSec);
        }

        static void resetSession() {
            RENDERER.resetSession();
            CA_STAGE.resetSession();
        }
    }
}
