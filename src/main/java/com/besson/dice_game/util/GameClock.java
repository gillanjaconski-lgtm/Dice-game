package com.besson.dice_game.util;

import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

/**
 * 统一的游戏时钟。
 *
 * <p><b>2026-11-18</b>：模组内一切「冷却 / 倒计时 / 超时」一律以本类为准，不再用
 * {@code System.currentTimeMillis()}。理由：墙钟不受游戏时钟控制，
 * {@code /tick rate}、{@code /tick sprint}、{@code /tick freeze} 或服务器掉帧时，
 * 冷却会和世界脱节 —— 加速时冷却慢半拍、冻结时冷却照常流逝。</p>
 *
 * <p>取 {@code overworld().getGameTime()} 而不是某个维度的 gameTime，
 * 保证全模组只有一个权威时钟（各维度的 gameTime 在正常情况下同步，但入口统一才不会跑偏）。</p>
 *
 * <p>线程约定：只在服务端主线程调用；服务端尚未就绪时返回 {@code 0}，调用方按「已过期」处理即可。</p>
 */
public final class GameClock {

    private GameClock() {
    }

    /** 当前游戏 tick（服务端未就绪时返回 0）。 */
    public static long now() {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        return server == null ? 0L : server.overworld().getGameTime();
    }
}