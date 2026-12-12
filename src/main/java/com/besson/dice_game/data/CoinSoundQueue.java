package com.besson.dice_game.data;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 延迟播放的金币提示音（§135.8 改造）。
 *
 * <p>需求（m11213）：击杀怪物得到的星币，提示音要压到 <b>1 秒后</b>再响，
 * 否则会被星斗场音效、效果牌音效盖住。用户 m14116 又要求「不要每 tick 扫队列」。</p>
 *
 * <p>做法：{@link Coins#addQuiet} 先把星币加进账（钱立刻到手），这里只记
 * 「最早到期时间」{@link #nextDue}；{@code tick()} 每拍<b>只做一次 long 比较</b>，
 * 未到期直接 return（O(1)），到期了才走一次列表。</p>
 *
 * <p><b>2026-11-17 二次优化</b>：再加一层 {@link com.besson.dice_game.util.TickGate}。
 * 原来的「空表短路 + 到期门闩」仍然要做一次 {@code isEmpty()}、一次 {@code server == null}
 * 和一次 {@code long} 比较；队列长期为空（绝大多数时间）时这一整套都是白跑。
 * 现在闸门睡过去后 {@code tick()} 只剩一次 boolean 判断，连 {@code MinecraftServer}
 * 参数都不碰。叫醒点：{@link #schedule}（唯一入队口）。</p>
 */
public final class CoinSoundQueue {

    /** 击杀奖励的提示音延迟（用户 m14116：固定 1 秒 = 20 tick） */
    public static final int KILL_DELAY_TICKS = 20;
    /** 兼容旧调用点 */
    public static final int CORPSE_LINGER_TICKS = KILL_DELAY_TICKS;

    private record Entry(UUID player, long dueTime, int delta) {
    }

    private static final List<Entry> PENDING = new ArrayList<>();
    /** 最早到期时间；{@code Long.MAX_VALUE} = 队列空 */
    private static long nextDue = Long.MAX_VALUE;

    /**
     * 空闲自停闸门：队列长期为空时连 tick 回调都直接 return。
     *
     * <p>叫醒点只有 {@link #schedule}（唯一入队口）；{@link #clear} 不清闸门，
     * 交给连续 3 轮空转自然入睡。</p>
     */
    private static final com.besson.dice_game.util.TickGate GATE =
            new com.besson.dice_game.util.TickGate("coin-sound");

    private CoinSoundQueue() {
    }

    /** 排一条延迟提示音；{@code delayTicks <= 0} 时立即发出 */
    public static void schedule(ServerPlayer player, int delta, int delayTicks) {
        if (player == null || delta == 0) {
            return;
        }
        if (delayTicks <= 0) {
            PacketDistributor.sendToPlayersTrackingEntityAndSelf(player,
                    new com.besson.dice_game.net.CoinDeltaPayload(player.getId(), delta));
            return;
        }
        long due = player.serverLevel().getGameTime() + delayTicks;
        PENDING.add(new Entry(player.getUUID(), due, delta));
        if (due < nextDue) {
            nextDue = due;
        }
        // 唯一入队口：有活来了，把闸门叫醒（否则 tick 一直在睡，这条永远发不出去）
        GATE.arm();
    }

    /** 队列是否为空（供调用方做「空则零成本」快速返回；多数时间都为空） */
    public static boolean isEmpty() {
        return PENDING.isEmpty();
    }

    /** 每 tick 调一次：睡着时一次 boolean 判断走人；醒着才用 nextDue 门挡掉绝大多数调用 */
    public static void tick(MinecraftServer server) {
        if (GATE.asleep()) {
            return;
        }
        if (PENDING.isEmpty() || server == null) {
            GATE.finish(false);
            return;
        }
        long now = server.overworld().getGameTime();
        // 单次 long 比较：没到期直接走人（这是「不扫队列」的关键）
        if (now < nextDue) {
            // 队列非空 = 还有活（只是没到点），别让它睡过去
            GATE.finish(true);
            return;
        }
        long earliest = Long.MAX_VALUE;
        Iterator<Entry> it = PENDING.iterator();
        while (it.hasNext()) {
            Entry e = it.next();
            if (e.dueTime() > now) {
                if (e.dueTime() < earliest) {
                    earliest = e.dueTime();
                }
                continue;
            }
            it.remove();
            ServerPlayer player = server.getPlayerList().getPlayer(e.player());
            if (player == null) {
                continue;
            }
            PacketDistributor.sendToPlayersTrackingEntityAndSelf(player,
                    new com.besson.dice_game.net.CoinDeltaPayload(player.getId(), e.delta()));
        }
        nextDue = earliest;
        GATE.finish(!PENDING.isEmpty());
    }

    /** 清除登出玩家尚未播放的提示音，并重算最早到期时间。 */
    public static void clearPlayer(UUID player) {
        if (player == null || PENDING.isEmpty()) {
            return;
        }
        long earliest = Long.MAX_VALUE;
        Iterator<Entry> it = PENDING.iterator();
        while (it.hasNext()) {
            Entry entry = it.next();
            if (entry.player().equals(player)) {
                it.remove();
            } else if (entry.dueTime() < earliest) {
                earliest = entry.dueTime();
            }
        }
        nextDue = earliest;
    }

    public static void clear() {
        PENDING.clear();
        nextDue = Long.MAX_VALUE;
    }
}
