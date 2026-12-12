package com.besson.dice_game.tile;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Consumer;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.duel.DuelTag;
import com.besson.dice_game.net.WorldVfxPayload;
import com.besson.dice_game.util.GameClock;
import net.neoforged.neoforge.network.PacketDistributor;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * 「传送·起 → 延迟 1 秒 → 传送 → 传送·落」的延迟传送队列。
 *
 * <p>用户裁定（2026-11-16）：效果牌「支援」、传送格、事件「拥挤通道」、突袭格（目标是玩家时）
 * 四处传送统一改成「立刻播 {@code tile/teleport}（起）→ 1 秒后真正传送 → 落点播
 * {@code tile/assault}（落）」。突袭格目标<b>不是</b>玩家时仍然立刻传送、不延迟。</p>
 *
 * <h3>为什么不在调用点自己 sleep / 排 TickTask</h3>
 * <ul>
 *   <li>{@code Thread.sleep} 会卡死服务端主线程；</li>
 *   <li>{@code TickTask} 的重排在本项目已经踩过坑（{@code TileApplyQueue} 的 A12b 注释：
 *       回调里反复重排会让 {@code runAllTasks()} 永不返回，服务端卡在等待阶段）；</li>
 *   <li>{@code ServerLevel#scheduleTick} 是<b>方块</b> tick，玩家传送不是方块行为，用不上。</li>
 * </ul>
 * <p>所以这里用「一张 {@code Map<UUID, Pending>} + 每 tick 巡检」：到期就传送，不重排任何任务。</p>
 *
 * <h3>状态存哪</h3>
 * <p>纯内存 {@code static Map}，<b>不持久化</b>。1 秒的窗口里服务器重启/存档切换丢一次传送
 * 完全可以接受；反过来，把「待传送」写进 {@code SavedData} 反而会在读档时把玩家扔到一个
 * 已经变了的落点上。存档级的传送一致性不在本次需求范围内。</p>
 *
 * <h3>异常处理</h3>
 * <ul>
 *   <li><b>玩家下线</b>：{@link PlayerEvent.PlayerLoggedOutEvent} 里清掉该玩家的条目；</li>
 *   <li><b>玩家死亡</b>：{@link LivingDeathEvent} 里清掉（死了就不该再被传送走）；</li>
 *   <li><b>到期时人已不在</b>：巡检里查不到 {@code ServerPlayer} 就直接丢弃，不重试；</li>
 *   <li><b>重复触发</b>：同一玩家再排一次会<b>覆盖</b>上一条（新的一次传送取代旧的一次，
 *       同时再播一次「起」），不会出现两条排队互相打架；</li>
 *   <li><b>关服</b>：{@link ServerStoppingEvent} 里整表丢弃，不在世界正在停的时候传送；</li>
 *   <li><b>维度被卸载</b>：到期时 {@code server.getLevel(dimension)} 取不到就丢弃并记一条 warn。</li>
 * </ul>
 *
 * <p>线程约定：只在服务端主线程读写（所有调用点都在服务端逻辑里），{@code HashMap} 即可。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class TeleportQueue {

    /** 「起」音效播完到真正传送之间的间隔（毫秒）。用户要求 1 秒。 */
    public static final long DELAY_TICKS = 20L;   // 1 秒（★ tick 口径）

    /**
     * 一条待执行的传送。
     *
     * <p>目的地按 <b>维度 key + 坐标</b> 存，而不是直接存 {@link ServerLevel} 引用：
     * 1 秒内万一维度被卸载，持有旧 {@code ServerLevel} 会拿到一个已经失效的对象；
     * 到期时用 {@code server.getLevel(key)} 重新解析，取不到就干净地放弃。</p>
     *
     * @param onArrive 传送成功、落点音效播完之后的附加动作（可 {@code null}）。
     *                 突击格用它补「1 秒免疫」与提示，传送格用它补落点被阻挡的回退判定。
     */
    private record Pending(ResourceKey<Level> dimension,
            double x, double y, double z, float yRot, float xRot,
            long fireAt, BiPredicate<ServerPlayer, ServerLevel> beforeTeleport,
            Consumer<ServerPlayer> onArrive) {
    }

    private static final Map<UUID, Pending> PENDING = new HashMap<>();

    private TeleportQueue() {
    }

    // ------------------------------------------------------------------
    // 对外：排队
    // ------------------------------------------------------------------

    /**
     * 排一次延迟传送：<b>立刻</b>在玩家当前位置播「传送·起」，{@link #DELAY_TICKS} tick 后
     * 传送到 {@code dest} 的指定坐标，并在落点播「传送·落」。
     *
     * @param player   要传送的玩家
     * @param dest     目的维度（落点所在维度，可以不是玩家当前维度）
     * @param onArrive 落地后的附加动作，可为 {@code null}
     */
    public static void schedule(ServerPlayer player, ServerLevel dest,
            double x, double y, double z, float yRot, float xRot,
            Consumer<ServerPlayer> onArrive) {
        schedule(player, dest, x, y, z, yRot, xRot, (p, level) -> true, onArrive);
    }

    /**
     * 带实时守卫的延迟传送。守卫只在实际传送前执行，接收重新解析的目的维度；
     * 返回 false 或抛出异常均取消本次传送，不播放到达效果、不调用 onArrive。
     * 原签名仍保持原有语义，突袭通过本重载复验目标与已加载落点。
     */
    public static void schedule(ServerPlayer player, ServerLevel dest,
            double x, double y, double z, float yRot, float xRot,
            BiPredicate<ServerPlayer, ServerLevel> beforeTeleport, Consumer<ServerPlayer> onArrive) {
        if (player == null || dest == null) {
            return;
        }
        java.util.Objects.requireNonNull(beforeTeleport, "beforeTeleport");
        playDeparture(player);
        long fireAt = GameClock.now() + DELAY_TICKS;
        PENDING.put(player.getUUID(),
                new Pending(dest.dimension(), x, y, z, yRot, xRot, fireAt, beforeTeleport, onArrive));
        DiceGameMod.LOGGER.debug("[传送] {} 已排队：{} tick 后到 {} ({}, {}, {})",
                player.getName().getString(), DELAY_TICKS, dest.dimension().location(),
                String.format("%.2f", x), String.format("%.2f", y), String.format("%.2f", z));
    }

    /** 该玩家是否有一条还没执行的延迟传送 */
    public static boolean isPending(UUID id) {
        return id != null && PENDING.containsKey(id);
    }

    /** 有没有任何待执行的传送（巡检入口的快速返回用） */
    public static boolean hasPending() {
        return !PENDING.isEmpty();
    }

    /** 取消该玩家的延迟传送（死亡 / 下线 / 主动作废） */
    public static void clear(UUID id) {
        if (id != null) {
            PENDING.remove(id);
        }
    }

    /** 关服 / 换存档：整表丢弃 */
    public static void clearAll() {
        PENDING.clear();
    }

    // ------------------------------------------------------------------
    // 音效
    // ------------------------------------------------------------------

    /** 「传送·起」：在玩家<b>当前</b>位置播（传送之前） */
    /** 「传送·起」：在玩家<b>当前</b>位置播音效并广播青色圆环+上升光柱特效（传送之前） */
    public static void playDeparture(ServerPlayer player) {
        playAt(player, DiceGameMod.SND_TILE_TELEPORT);
        broadcastTeleportVfx(player, WorldVfxPayload.KIND_TELEPORT_DEPART);
    }

    /** 「传送·落」：在玩家<b>落点</b>播音效并广播青色圆环+上升光柱特效（传送之后） */
    public static void playArrival(ServerPlayer player) {
        playAt(player, DiceGameMod.SND_TILE_ASSAULT);
        broadcastTeleportVfx(player, WorldVfxPayload.KIND_TELEPORT_ARRIVE);
    }

    private static void broadcastTeleportVfx(ServerPlayer player, int kind) {
        if (player == null) {
            return;
        }
        ServerLevel level = player.serverLevel();
        if (level != null) {
            PacketDistributor.sendToPlayersNear(level, null,
                    player.getX(), player.getY(), player.getZ(), 64.0D,
                    new WorldVfxPayload(kind, player.getId(), player.getX(), player.getY(), player.getZ()));
        }
    }

    /**
     * 在该玩家当前所在位置播一条地块音效。
     *
     * <p>音源用 {@code PLAYERS}、音量/音高 1.0，与改造前四处调用点的参数逐字一致。</p>
     */
    private static void playAt(ServerPlayer player, net.minecraft.core.Holder<net.minecraft.sounds.SoundEvent> sound) {
        if (player == null || sound == null) {
            return;
        }
        ServerLevel level = player.serverLevel();
        if (level == null) {
            return;
        }
        level.playSound(null, player.getX(), player.getY(), player.getZ(),
                sound, SoundSource.PLAYERS, 1.0f, 1.0f);
    }

    // ------------------------------------------------------------------
    // 巡检
    // ------------------------------------------------------------------

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (PENDING.isEmpty()) {
            return;   // 空闲零开销：绝大多数 tick 走到这里就返回
        }
        MinecraftServer server = event.getServer();
        if (server == null) {
            return;
        }
        sweep(server, GameClock.now());
    }

    /**
     * 把到期的传送全部执行掉。
     *
     * <p>先采样到期条目、再逐个条件移除：守卫或 {@code onArrive} 回调里可能又排一条新传送，
     * 边遍历边改 {@code HashMap} 会抛 {@code ConcurrentModificationException}。</p>
     */
    public static void sweep(MinecraftServer server, long now) {
        if (PENDING.isEmpty()) {
            return;
        }
        List<Map.Entry<UUID, Pending>> due = null;
        for (Map.Entry<UUID, Pending> entry : PENDING.entrySet()) {
            if (entry.getValue().fireAt() <= now) {
                if (due == null) {
                    due = new ArrayList<>();
                }
                due.add(Map.entry(entry.getKey(), entry.getValue()));
            }
        }
        if (due == null) {
            return;
        }
        for (Map.Entry<UUID, Pending> entry : due) {
            UUID id = entry.getKey();
            Pending pending = entry.getValue();
            // 回调可能重排其他已到期玩家；只消费这次采样的条目，不能提前执行替代的新任务。
            if (!PENDING.remove(id, pending)) {
                continue;
            }
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null || player.isRemoved() || !player.isAlive()) {
                // 人已下线 / 已死：直接丢弃，不重试（重进后也不该被 1 秒前的那次传送带走）
                DiceGameMod.LOGGER.debug("[传送] 目标玩家不在线或已死亡，取消本次传送");
                continue;
            }
            if (DuelTag.isDueling(player)) {
                // 延迟 1 秒期间已进入决斗：统一前置拦截，防止打断星斗场决斗
                DiceGameMod.LOGGER.debug("[传送] 目标玩家正在决斗中，取消本次传送：{}", player.getUUID());
                continue;
            }
            ServerLevel dest = server.getLevel(pending.dimension());
            if (dest == null) {
                DiceGameMod.LOGGER.warn("[传送] 目的维度已不可用（{}），取消本次传送",
                        pending.dimension().location());
                continue;
            }
            try {
                if (!pending.beforeTeleport().test(player, dest)) {
                    DiceGameMod.LOGGER.debug("[传送] 实时守卫拒绝，取消本次传送：{}", player.getUUID());
                    continue;
                }
                player.teleportTo(dest, pending.x(), pending.y(), pending.z(),
                        pending.yRot(), pending.xRot());
                playArrival(player);
                if (pending.onArrive() != null) {
                    pending.onArrive().accept(player);
                }
            } catch (RuntimeException e) {
                // 单条失败不能中断整轮巡检，更不能把服务端 tick 带崩
                DiceGameMod.LOGGER.error("[传送] 延迟传送执行异常，已跳过本次", e);
            }
        }
    }

    // ------------------------------------------------------------------
    // 清理
    // ------------------------------------------------------------------

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        clear(event.getEntity().getUUID());
    }

    /** 死亡即取消：死了还被 1 秒前的传送搬走，会出现「尸体瞬移」 */
    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            clear(sp.getUUID());
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        clearAll();
    }
}
