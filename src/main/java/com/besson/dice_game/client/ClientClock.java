package com.besson.dice_game.client;

import net.minecraft.client.Minecraft;

/**
 * 客户端游戏时钟（对应服务端 {@code util.GameClock}）。
 *
 * <p><b>2026-11-18</b>：界面上所有「倒计时」都以本类为准，不再用墙钟。
 * {@code ClientLevel} 的 gameTime 由服务端同步，所以它天然跟随
 * {@code /tick rate}、{@code /tick sprint}、{@code /tick freeze}，
 * 玩家改本机系统时间也影响不到倒计时。</p>
 */
public final class ClientClock {

    private ClientClock() {
    }

    /** 当前客户端游戏 tick；尚未进入世界时返回 0。 */
    public static long now() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return 0L;
        }
        return mc.level.getGameTime();
    }
}