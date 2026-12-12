package com.besson.dice_game.client.arena;

import javax.annotation.Nullable;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge;
import com.besson.dice_game.client.target.TargetAvatarRenderer;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL13;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;

/**
 * 星斗场「CA 月牙醉崩」全屏黑白后处理滤镜（零 GeckoLib 依赖，基于 MC 1.21.1 原版 {@link PostChain}）。
 *
 * <p>复用原版内置 {@code color_convolve} + {@code blit} 着色器管线，无需自定义 GLSL，
 * 在原版与光影/优化模组环境下均可稳定运行；通过 {@link RegisterClientReloadListenersEvent}
 * 主动响应资源热重载（F3+T / 切换资源包）与窗口尺寸变更，并在退出界面时释放临时帧缓冲防止显存泄漏。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ArenaCaPostFx {

    private static final ResourceLocation SHADER_BW = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "shaders/post/ca_bw.json");
    private static final ResourceLocation SHADER_BW_PEAK = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "shaders/post/ca_bw_peak.json");

    @Nullable
    private static ResourceManager cachedRm;
    @Nullable
    private static RenderTarget cachedTarget;

    @Nullable
    private static PostChain bwChain;
    private static int bwWidth = -1;
    private static int bwHeight = -1;
    private static boolean bwFailed;

    @Nullable
    private static PostChain bwPeakChain;
    private static int bwPeakWidth = -1;
    private static int bwPeakHeight = -1;
    private static boolean bwPeakFailed;

    private ArenaCaPostFx() {
    }

    /**
     * 对当前主帧缓冲执行全屏黑白后处理。
     * 调用前需由上层完成 {@code GuiGraphics#flush()}；本方法在 {@code finally} 中严格恢复主帧缓冲绑定、
     * 视口与 2D GUI 混合状态。
     *
     * @param partialTick  帧插值增量
     * @param highContrast {@code true} 时切入 S15 终爆高反差浓墨黑白，{@code false} 为常规电影水墨黑白
     * @return 是否成功执行了后处理
     */
    public static boolean applyMonochrome(float partialTick, boolean highContrast) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return false;
        }
        RenderTarget mainTarget = mc.getMainRenderTarget();
        ResourceManager rm = mc.getResourceManager();
        if (mainTarget == null || rm == null || mainTarget.width <= 0 || mainTarget.height <= 0) {
            return false;
        }

        if (cachedRm != rm || cachedTarget != mainTarget) {
            closeOnRenderThread();
            cachedRm = rm;
            cachedTarget = mainTarget;
            bwFailed = false;
            bwPeakFailed = false;
        }

        boolean usingPeak = highContrast;
        PostChain chain = highContrast
                ? getOrCreatePeak(mc, rm, mainTarget)
                : getOrCreateStandard(mc, rm, mainTarget);
        if (chain == null && highContrast) {
            // 若高反差管线异常，平滑降级到标准黑白管线
            usingPeak = false;
            chain = getOrCreateStandard(mc, rm, mainTarget);
        }
        if (chain == null) {
            return false;
        }

        RenderSystem.disableBlend();
        RenderSystem.disableDepthTest();
        RenderSystem.resetTextureMatrix();
        try {
            chain.process(partialTick);
            return true;
        } catch (Throwable t) {
            DiceGameMod.LOGGER.warn("[星斗场] 执行 CA 黑白后处理失败，自动停用等待重载", t);
            if (usingPeak) {
                bwPeakFailed = true;
                closeQuietly(bwPeakChain);
                bwPeakChain = null;
                bwPeakWidth = -1;
                bwPeakHeight = -1;
            } else {
                bwFailed = true;
                closeQuietly(bwChain);
                bwChain = null;
                bwWidth = -1;
                bwHeight = -1;
            }
            return false;
        } finally {
            mainTarget.bindWrite(true);
            RenderSystem.activeTexture(GL13.GL_TEXTURE0);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableDepthTest();
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        }
    }

    /** 释放所有已分配的 {@link PostChain} 与临时帧缓冲显存（自动保证在渲染线程执行）。 */
    public static void close() {
        if (RenderSystem.isOnRenderThread()) {
            closeOnRenderThread();
        } else {
            RenderSystem.recordRenderCall(ArenaCaPostFx::closeOnRenderThread);
        }
    }

    /** 响应 F3+T / 资源包切换重载：在渲染线程释放旧管线并复位失败标志与缓存引用。 */
    public static void onResourceReload() {
        if (RenderSystem.isOnRenderThread()) {
            resetOnRenderThread();
        } else {
            RenderSystem.recordRenderCall(ArenaCaPostFx::resetOnRenderThread);
        }
    }

    @SubscribeEvent
    public static void onRegisterClientReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) manager -> {
            Runnable task = () -> {
                ArenaCaCinematics.invalidate();
                resetOnRenderThread();
                ArenaPlatform.clearCache();
                ArenaWorldFloorRenderer.clearCache();
                TargetAvatarRenderer.clearCache();
                if (ArenaGeckoBridge.isAvailable()) {
                    try {
                        GeckoStageReloadHook.clearCache();
                    } catch (LinkageError | RuntimeException ignored) {
                    }
                }
            };
            if (RenderSystem.isOnRenderThread()) {
                task.run();
            } else {
                RenderSystem.recordRenderCall(task::run);
            }
        });
    }

    private static void resetOnRenderThread() {
        closeOnRenderThread();
        bwFailed = false;
        bwPeakFailed = false;
    }

    private static void closeOnRenderThread() {
        closeQuietly(bwChain);
        bwChain = null;
        bwWidth = -1;
        bwHeight = -1;

        closeQuietly(bwPeakChain);
        bwPeakChain = null;
        bwPeakWidth = -1;
        bwPeakHeight = -1;

        cachedRm = null;
        cachedTarget = null;
    }

    @Nullable
    private static PostChain getOrCreateStandard(Minecraft mc, ResourceManager rm, RenderTarget target) {
        if (bwFailed) {
            return null;
        }
        if (bwChain == null) {
            bwChain = loadChain(mc, rm, target, SHADER_BW);
            if (bwChain == null) {
                bwFailed = true;
                return null;
            }
            bwWidth = target.width;
            bwHeight = target.height;
        } else if (bwWidth != target.width || bwHeight != target.height) {
            bwChain.resize(target.width, target.height);
            bwWidth = target.width;
            bwHeight = target.height;
        }
        return bwChain;
    }

    @Nullable
    private static PostChain getOrCreatePeak(Minecraft mc, ResourceManager rm, RenderTarget target) {
        if (bwPeakFailed) {
            return null;
        }
        if (bwPeakChain == null) {
            bwPeakChain = loadChain(mc, rm, target, SHADER_BW_PEAK);
            if (bwPeakChain == null) {
                bwPeakFailed = true;
                return null;
            }
            bwPeakWidth = target.width;
            bwPeakHeight = target.height;
        } else if (bwPeakWidth != target.width || bwPeakHeight != target.height) {
            bwPeakChain.resize(target.width, target.height);
            bwPeakWidth = target.width;
            bwPeakHeight = target.height;
        }
        return bwPeakChain;
    }

    @Nullable
    private static PostChain loadChain(Minecraft mc, ResourceManager rm, RenderTarget target, ResourceLocation loc) {
        try {
            PostChain chain = new PostChain(mc.getTextureManager(), rm, target, loc);
            chain.resize(target.width, target.height);
            return chain;
        } catch (Throwable t) {
            DiceGameMod.LOGGER.warn("[星斗场] 加载 CA 黑白后处理管线 {} 失败", loc, t);
            return null;
        }
    }

    private static void closeQuietly(@Nullable PostChain chain) {
        if (chain != null) {
            try {
                chain.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 延迟加载代理：仅在 GeckoLib 已安装时才加载 {@code ArenaCaStageRenderer}，保持严格软依赖隔离。 */
    private static final class GeckoStageReloadHook {
        private GeckoStageReloadHook() {
        }

        static void clearCache() {
            com.besson.dice_game.client.compat.geckolib.ArenaCaStageRenderer.clearCache();
        }
    }
}
