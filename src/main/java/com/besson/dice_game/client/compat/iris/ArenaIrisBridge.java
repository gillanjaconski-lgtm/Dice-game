package com.besson.dice_game.client.compat.iris;

import java.util.concurrent.atomic.AtomicBoolean;

import javax.annotation.Nullable;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.client.arena.ArenaCaCinematics;
import com.besson.dice_game.compat.ModIds;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * 星斗场全程 3D 世界光影舞台的 Iris 软依赖门面（零 {@code net.irisshaders.*} 泄漏）。
 *
 * <p>严格遵循延迟嵌套类隔离模式：外层类绝不引用任何 Iris 类型，仅在 {@code ModIds.isLoaded("iris")}
 * 为 true 时由 {@link Impl} 委托给 {@link ArenaIrisStageController}；未安装 Iris 或关闭光影包时自动返回
 * {@code false} / {@code null}，无缝回退原 GUI 舞台。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class ArenaIrisBridge {

    public static final String MOD_ID_IRIS = "iris";

    /**
     * 世界光影层完成本帧星斗场 3D 舞台渲染后交给 GUI 层（2D 交互界面 / 黑白滤镜 / 黑边 / HUD）的快照。
     *
     * @param caCinema     {@code true} = CA 19 镜头电影模式；{@code false} = 星斗场常规/爆回模式
     * @param caCam        CA 镜头采样（仅 {@code caCinema == true} 时非空）
     * @param elapsedSec   CA 连续秒数或爆回播放秒数
     * @param bakkaiActive 本帧是否正在播放带 3D 流光/7 击光点的爆回（供 GUI 跳过重复 2D 红图贴纸）
     */
    public record WorldFrameResult(
            boolean caCinema,
            @Nullable ArenaCaCinematics.CameraSample caCam,
            float elapsedSec,
            boolean bakkaiActive) {
    }

    private static final AtomicBoolean WARN_LOGGED = new AtomicBoolean(false);
    private static final AtomicBoolean DISABLED_BY_LINKAGE = new AtomicBoolean(false);

    private ArenaIrisBridge() {
    }

    /** 当前客户端是否已安装 Iris 且未发生链接异常。 */
    public static boolean isAvailable() {
        return !DISABLED_BY_LINKAGE.get() && ModIds.isLoaded(MOD_ID_IRIS);
    }

    /** 当前客户端 Iris 是否正在使用光影包。 */
    public static boolean isShaderPackInUse() {
        if (!isAvailable()) {
            return false;
        }
        try {
            return Impl.isShaderPackInUse();
        } catch (LinkageError err) {
            DISABLED_BY_LINKAGE.set(true);
            warnOnce("Iris 光影状态检测链接异常，已自动回退原版 GUI 舞台", err);
            return false;
        } catch (Throwable t) {
            warnOnce("Iris 光影状态检测异常", t);
            return false;
        }
    }

    /**
     * 读取并消费本帧由 Iris 世界光影渲染层已绘制完成的星斗场舞台快照。
     * 返回非空时，{@code ArenaBattleRenderer} 跳过背景模糊与假 2D 舞台，直接叠加对应 2D 后期与交互 UI。
     */
    @Nullable
    public static WorldFrameResult consumeWorldRenderedFrame() {
        if (!isAvailable()) {
            return null;
        }
        try {
            return Impl.consumeWorldRenderedFrame();
        } catch (LinkageError err) {
            DISABLED_BY_LINKAGE.set(true);
            warnOnce("Iris 世界舞台帧结果读取链接异常，已自动回退原版 GUI 舞台", err);
            return null;
        } catch (Throwable t) {
            warnOnce("Iris 世界舞台帧结果读取异常", t);
            return null;
        }
    }

    /** 重置世界光影舞台会话状态（退出星斗场或新回合开始时调用）。 */
    public static void resetSession() {
        if (!isAvailable()) {
            return;
        }
        try {
            Impl.resetSession();
        } catch (LinkageError err) {
            DISABLED_BY_LINKAGE.set(true);
            warnOnce("Iris 会话重置链接异常", err);
        } catch (Throwable t) {
            warnOnce("Iris 会话重置异常", t);
        }
    }

    private static void warnOnce(String msg, Throwable t) {
        if (WARN_LOGGED.compareAndSet(false, true)) {
            DiceGameMod.LOGGER.warn("[星斗场] {}", msg, t);
        }
    }

    /** 延迟加载代理：仅在 Iris 已安装时才会由 JVM 加载。 */
    private static final class Impl {

        private Impl() {
        }

        static boolean isShaderPackInUse() {
            return ArenaIrisStageController.isShaderPackInUse();
        }

        @Nullable
        static WorldFrameResult consumeWorldRenderedFrame() {
            return ArenaIrisStageController.consumeWorldRenderedFrame();
        }

        static void resetSession() {
            ArenaIrisStageController.resetSession();
        }
    }
}
