package com.besson.dice_game.combat;

import java.util.UUID;

import net.minecraft.server.level.ServerPlayer;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.util.Sessions;

/**
 * 选项会话的「超时默认值」。
 *
 * <p>A12c：收敛到 {@code Sessions} 体系，由 {@code SessionSweeper} 统一清扫。</p>
 *
 * <p>以前这里单独一张表 + 自己的 {@code ServerTickEvent} 订阅，原因是 {@code Sessions}
 * 到点只删条目、不能让默认选项生效。{@code Sessions} 加了 {@code onExpire} 回调之后
 * 这个障碍消失，于是可以复用统一的 20 tick 清扫，本类不再挂任何 tick 订阅。</p>
 *
 * <p>精度从「每 tick」降到「每 20 tick」（最多延迟约 1 秒）。选项会话是秒级交互
 * （窗口 {@code TargetSessions.TIMEOUT_TICKS} = 1500 tick / 75 秒），这点延迟可接受；
 * 换来的是少一个每 tick 的订阅。</p>
 */
public final class TargetTimeouts {

    /**
     * 一条待执行的默认值。
     *
     * <p>{@code fire} 在 {@link #arm} 时就把「谁 + 执行哪个选项」闭包进去，这样过期回调
     * 只拿到 UUID 也能干活，不需要再去拿 {@code MinecraftServer}。</p>
     */
    private record Pending(long until, Runnable fire) {
    }

    /**
     * tick 基准（{@code Pending.until} 来自各调用方的 {@code getGameTime()}），
     * 与 {@code SessionSweeper} 的 {@code Sessions.sweepAll(...)} 一致。
     *
     * <p>到点执行 {@code fire}：把默认选项落地。注意 {@code Sessions} 会先删条目再回调，
     * 所以这里天然不会重复触发；玩家自己选了走的是 {@code disarm}（纯删，不回调）。</p>
     */
    private static final Sessions<UUID, Pending> ARMED = new Sessions<>(
            Pending::until,
            (uuid, pending) -> pending.fire().run());

    private TargetTimeouts() {
    }

    /**
     * 登记「到点还没选就按 {@code defaultIndex} 执行」。
     *
     * <p>参数从 UUID 改成 {@link ServerPlayer}：过期回调里没有 server 引用，
     * 只能靠闭包在登记时就捕获玩家本体。</p>
     */
    static void arm(ServerPlayer player, int index, long until, TargetSessions.OptionPick onPick) {
        // 玩家下线时 SessionSweeper → Sessions.clearKeyAll 会清掉这条，
        // 所以闭包里的 player 引用不会活到「已失效还被执行」的时候。
        ARMED.put(player.getUUID(), new Pending(until, () -> fireDefault(player, index, onPick)));
    }

    /** 玩家自己选了 / 会话被作废：取消默认值（不触发回调） */
    static void disarm(UUID player) {
        ARMED.remove(player);
    }

    /** 真正执行默认选项（异常由 {@code Sessions.fireExpire} 兜住，不会打断整轮清扫） */
    private static void fireDefault(ServerPlayer player, int index, TargetSessions.OptionPick onPick) {
        if (player.hasDisconnected()) {
            // 兜底：正常情况下下线时已经被 clearKeyAll 清掉，这里只是防御
            return;
        }
        DiceGameMod.LOGGER.info("[选项] {} 超时未选，按默认选项 {} 执行",
                player.getName().getString(), index);
        onPick.accept(player, index);
    }

    /** 玩家下线 / 服务器停服：清掉他还没到点的默认值（不触发回调） */
    public static void clear(UUID player) {
        ARMED.remove(player);
    }
}
