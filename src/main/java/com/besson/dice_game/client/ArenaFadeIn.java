package com.besson.dice_game.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

import com.besson.dice_game.DiceGameMod;

/**
 * 退出星斗场后的渐显过渡：在黑幕上逐渐露出世界，避免"突然切回 MC"。
 *
 * <p>时长与渐隐被砍掉的部分相同（约 0.22 秒）。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class ArenaFadeIn {

    private static final float DURATION = 0.22f;
    private static long start;
    private static boolean active;

    private ArenaFadeIn() {
    }

    /** 渐隐结束、界面关闭时调用 */
    public static void begin() {
        start = System.nanoTime();
        active = true;
    }

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        if (!active) {
            return;
        }
        float t = (System.nanoTime() - start) / 1_000_000_000f;
        if (t >= DURATION) {
            active = false;
            return;
        }
        GuiGraphics g = event.getGuiGraphics();
        int w = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        int h = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        int alpha = (int) (255 * (1f - t / DURATION));
        g.fill(0, 0, w, h, (alpha << 24));
    }
}
