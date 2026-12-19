package com.besson.dice_game.client.shop;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.client.ClientClock;
import com.besson.dice_game.client.UiSound;
import com.besson.dice_game.client.render.ScreenChromeRenderer;
/**
 * 商店倒计时：与星斗场 / 岔路同一套观感（底部细条 + 星标 + 最后 5 秒提示音）。
 *
 * <p>服务端 {@code ShopManager} / {@code ChipShopManager} 的会话为 75 秒，
 * 这里只负责“让玩家看见还剩多久”。到点由界面自己 {@code onClose()}，
 * 服务端再挡一次（过期会话的购买包直接忽略），两边不互相依赖。</p>
 */
public final class ShopCountdown {

    /** 与服务端非星斗场临时会话统一口径：75 秒 = 1500 tick */
    public static final long TIME_LIMIT_TICKS = 1500L;
    private static final float TIME_LIMIT = TIME_LIMIT_TICKS / 20f;   // 75 秒，供进度条比例用
    private static final ResourceLocation STAR = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "textures/gui/arena2/star.png");

    private long expiresAt = ClientClock.now() + TIME_LIMIT_TICKS;
    private boolean warned;

    /** 重新开始计时（每次新开界面调一次） */
    public void reset() {
        expiresAt = ClientClock.now() + TIME_LIMIT_TICKS;
        warned = false;
    }

    /** 同一截止时刻的状态更新不会重复播放提示音。 */
    void syncDeadline(long serverDeadline) {
        if (expiresAt != serverDeadline) {
            expiresAt = serverDeadline;
            warned = false;
        }
    }

    /** 剩余秒数；<= 0 表示已到期 */
    float remain() {
        long left = expiresAt - ClientClock.now();
        return left / 20f;   // tick → 秒
    }

    /**
     * 画在屏幕最底部的统一倒计时像素条（位于面板之外，给界面按钮腾出下对齐空间）。
     *
     * @return false = 已到期，调用方应当关闭界面
     */
    public boolean render(GuiGraphics g, int width, int height) {
        return render(g, Math.round(width * 0.14f), Math.round(width * 0.86f), height - 8);
    }
    /**
     * 画在指定区间里（筹码商店用：条贴面板底部，别压住按钮）。
     *
     * @param barX0 起点 x
     * @param barX1 终点 x
     * @param barY  条的 y
     * @return false = 已到期，调用方应当关闭界面
     */
    public boolean render(GuiGraphics g, int barX0, int barX1, int barY) {
        float remain = remain();
        if (remain <= 0f) {
            return false;
        }
        if (remain <= 5f && !warned) {
            warned = true;
            UiSound.play(DiceGameMod.SND_UI_TIME_WARNING);
        }
        int w = Math.max(8, barX1 - barX0);
        float k = Math.max(0f, Math.min(1f, remain / TIME_LIMIT));
        ScreenChromeRenderer.drawPixelXpBar(g, barX0, barY - 2, w, 8, k, ScreenChromeRenderer.TEXT_CYAN);
        float sz = Math.max(8f, Math.min(14f, w * 0.024f));
        float sx = barX0 + w * k;
        g.blit(STAR, Math.round(sx - sz / 2), Math.round(barY - sz / 2 + 2),
                0f, 0f, Math.round(sz), Math.round(sz), Math.round(sz), Math.round(sz));
        return true;
    }
}
