package com.besson.dice_game.client;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * 金币演出与音效调度队列（方案 D2，全员可见）。
 *
 * <p>规则：每 1 金币 1 次，单次收支超过 1 金币时按每 0.1 秒（2 tick）出队 1 枚，单次最多 10 枚，
 * 按 {@code entityId} 独立维护队列（单玩家队列上限 24）。</p>
 * <ul>
 *   <li>获得（{@code gain == true}）：出队时在目标头顶生成下落 3D 金币，到达底部消失的瞬间
 *       若为本地玩家本人则播放 {@code coin_gain}；</li>
 *   <li>消耗（{@code gain == false}）：出队时在目标头顶生成上升 3D 金币，并在生成瞬间
 *       若为本地玩家本人立即播放 {@code coin_spend}。</li>
 * </ul>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class CoinSfxClient {

    /** 单次最多出队几枚 */
    private static final int MAX_PER_BURST = 10;
    /** 相邻两枚之间的出队间隔（tick），2 tick = 0.1 秒 */
    private static final int GAP_TICKS = 2;
    /** 单玩家队列上限，防止极端情况下堆积 */
    private static final int QUEUE_CAP = 24;

    private static final class PlayerQueue {
        /** true = 获得，false = 消耗 */
        final Deque<Boolean> queue = new ArrayDeque<>();
        int cooldown;
    }

    /** 按玩家 entityId 独立维护待出队队列 */
    private static final Map<Integer, PlayerQueue> QUEUES = new HashMap<>();
    /** 记录上次 tick 所在世界，用于切维度/切换世界时全清 */
    private static ClientLevel lastLevel;

    private CoinSfxClient() {
    }

    /** 服务端广播一次玩家金币变化（追踪范围内所有玩家均可收到） */
    public static void onDelta(int entityId, int delta) {
        if (delta == 0) {
            return;
        }
        boolean gain = delta > 0;
        int n = (int) Math.min(MAX_PER_BURST, Math.abs((long) delta));
        PlayerQueue pq = QUEUES.computeIfAbsent(entityId, k -> new PlayerQueue());
        for (int i = 0; i < n; i++) {
            pq.queue.addLast(gain);
        }
        while (pq.queue.size() > QUEUE_CAP) {
            pq.queue.removeFirst();
        }
    }

    /** 播放本地玩家的金币获得/消耗 UI 音效（由本类或 {@link CoinHeadFxClient} 触发） */
    static void playCoinSound(Minecraft mc, boolean gain) {
        if (mc == null || mc.getSoundManager() == null) {
            return;
        }
        SoundEvent ev = gain ? DiceGameMod.SND_COIN_GAIN.get() : DiceGameMod.SND_COIN_SPEND.get();
        if (ev == null) {
            return;
        }
        mc.getSoundManager().play(SimpleSoundInstance.forUI(
                ev,
                gain ? 1.0f : 0.92f,
                0.85f * ArenaSound.MASTER_VOLUME));
    }

    /** 登出/切换世界时全清队列与活跃 3D 金币，避免残留 */
    public static void reset() {
        QUEUES.clear();
        CoinHeadFxClient.clear();
        lastLevel = null;
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        reset();
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            if (lastLevel != null || !QUEUES.isEmpty() || CoinHeadFxClient.hasActive()) {
                reset();
            }
            return;
        }
        if (lastLevel != null && level != lastLevel) {
            reset();
        }
        lastLevel = level;

        // 先推进已有活跃金币生命周期（加币落地消失瞬间为本地玩家播放 gain 音效）
        CoinHeadFxClient.tick(mc);

        if (QUEUES.isEmpty()) {
            return;
        }
        int selfId = mc.player != null ? mc.player.getId() : Integer.MIN_VALUE;
        Iterator<Map.Entry<Integer, PlayerQueue>> it = QUEUES.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, PlayerQueue> entry = it.next();
            int entityId = entry.getKey();
            PlayerQueue pq = entry.getValue();
            if (pq.cooldown > 0) {
                pq.cooldown--;
                if (pq.queue.isEmpty() && pq.cooldown == 0) {
                    it.remove();
                }
                continue;
            }
            Boolean gainObj = pq.queue.pollFirst();
            if (gainObj == null) {
                it.remove();
                continue;
            }
            boolean gain = gainObj;
            boolean isSelf = mc.player != null && entityId == selfId;
            CoinHeadFxClient.spawn(entityId, gain, isSelf);
            // 方案 D2：减少金币时，在生成上升的那一瞬间立即播放消耗音效（仅本地玩家本人）
            if (!gain && isSelf) {
                playCoinSound(mc, false);
            }
            pq.cooldown = Math.max(0, GAP_TICKS - 1);
            if (pq.queue.isEmpty() && pq.cooldown == 0) {
                it.remove();
            }
        }
    }
}
