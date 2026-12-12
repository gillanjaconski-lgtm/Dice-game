package com.besson.dice_game.util;

import com.besson.dice_game.DiceGameMod;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * 会话表的统一清扫器：每 20 tick 扫一次过期项，玩家下线时清掉该玩家的全部会话。
 *
 * <p>放在一处的理由：过期清理这种「不做也不会立刻报错」的逻辑，分散在各子系统里
 * 必然有人忘。集中之后，新增一张会话表只需要 {@code new Sessions<>(...)}，清扫自动生效。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class SessionSweeper {

    /** 20 tick（约 1 秒）扫一次：过期判定用的是游戏 tick（{@code getGameTime()}），粒度一秒足够 */
    private static final int PERIOD_TICKS = 20;

    /**
     * 空闲自停闸门：没有任何会话时连 tick 回调都直接 return。
     *
     * <p>叫醒点：{@link Sessions#put}（任何会话被创建）、登录（补一次离线期间的清理）。
     * 睡过去的条件是连续 3 次周期扫描都发现「没有任何会话」。</p>
     */
    private static final com.besson.dice_game.util.TickGate GATE =
            new com.besson.dice_game.util.TickGate("session-sweeper");

    private static int counter;

    private SessionSweeper() {
    }

    /** 有新会话/新活动：把清扫器叫醒（{@link Sessions#put} 会自动调） */
    public static void arm() {
        GATE.arm();
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (GATE.asleep()) {
            return;
        }
        if (++counter < PERIOD_TICKS) {
            return;
        }
        counter = 0;
        boolean busy = Sessions.anyNonEmpty();
        net.minecraft.server.MinecraftServer server = event.getServer();
        // ★ 2026-11-18：全项目只剩一种钟（game tick），原「按时间基拆两路」的机制已删除。
        //   now 必须取 overworld 的 getGameTime() —— 与各表存值时用的口径一致。
        Sessions.sweepAll(server == null ? 0L : server.overworld().getGameTime());
        // 狂暴 / 王之力：每份的独立到期时间（§66，不加 tick，搭这趟车）
        com.besson.dice_game.mobeffect.BuffStacks.sweepAll(server);
        if (com.besson.dice_game.mobeffect.BuffStacks.anyActive(server)) {
            busy = true;
        }
        GATE.finish(busy);
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer sp) {
            // 登录先校一次：上次退出时没走完的过期清理，这里补上
            com.besson.dice_game.mobeffect.BuffStacks.sweep(sp);
            com.besson.dice_game.mobeffect.BuffStacks.reconcile(sp);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        java.util.UUID id = event.getEntity().getUUID();
        Sessions.clearKeyAll(id);
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer sp) {
            com.besson.dice_game.mobeffect.BuffStacks.clearAll(sp);
        }
        // 这两张表不是 Sessions（元素带 deadline/stepId），要显式清
        com.besson.dice_game.tile.TileApplyQueue.clear(id);
        com.besson.dice_game.tile.CrossroadSession.clear(id);
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        // 关服：把所有会话直接丢弃。A12c 起这里必须用 discardAll 而不是
        // sweepAll(Long.MAX_VALUE) —— 后者会把每个待触发项当成「刚刚过期」，
        // 在世界正在停的时候去跑 onExpire（改地块、发包），既没意义也危险。
        Sessions.discardAll();
        // 静态表跨存档残留会让新世界的第一次投骰沿用旧状态，这里一并清干净
        com.besson.dice_game.tile.TileApplyQueue.clearAll();
        com.besson.dice_game.tile.CrossroadSession.clearAll();
        com.besson.dice_game.combat.CombatCooldowns.clearAll();
    }
}
