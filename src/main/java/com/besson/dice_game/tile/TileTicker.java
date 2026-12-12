package com.besson.dice_game.tile;

import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import com.besson.dice_game.DiceGameMod;

/**
 * 地块系统的定时巡检（服务端）。
 *
 * <p>空闲时第一行就 return，符合《编码规范》一.1「每 tick 订阅必须自带快速返回」。</p>
 *
 * <p>职责：给 {@link TileApplyQueue} 与 {@link CrossroadSession} 的等待加超时兜底 ——
 * 客户端崩了、界面开着不回 ack、或者玩家干脆不选岔路时，链条都不会永久停住；
 * 顺带在玩家下线时清表，避免重进后旧队列还在。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class TileTicker {

    private TileTicker() {
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (!TileApplyQueue.hasPending() && !CrossroadSession.hasPending()
                && !TileApplyQueue.hasDeferred()) {
            return;
        }
        long now = event.getServer().overworld().getGameTime();   // ★ tick 口径
        TileApplyQueue.sweep(event.getServer(), now);
        // A12b：排队动作（岔路口/保障点）改由 tick 巡检推进，不再靠 TickTask 自我重排
        TileApplyQueue.sweepDeferred(event.getServer(), now);
        CrossroadSession.sweep(event.getServer(), now);
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof Player player) {
            TileApplyQueue.clear(player.getUUID());
            CrossroadSession.clear(player.getUUID());
            // G4：疾行连锁计数也一并清掉，重进后从 0 开始
            TileProgress.forgetHasteChain(player.getUUID());
        }
    }
}
