package com.besson.dice_game.client.combat;

import com.besson.dice_game.client.ClientClock;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 客户端：目标可交战状态缓存（服务端 {@code ArenaTargetStatePayload} 写入）。
 *
 * <p>HUD 只读这里，不再自己瞎猜冷却——服务端拒绝时也能把「为什么不能打」显示出来。</p>
 */
public final class ArenaClientState {

    /** 一个目标的权威状态 */
    public static final class Entry {
        public final int targetId;
        public final int remainTicks;
        public final boolean dueling;
        public final boolean selfBusy;
        public final boolean pvpBlocked;
        /**
         * ★ 2026-12-04：被「正常交战」永久排除（模组联动：车万女仆）。
         *
         * <p>冷却归零也不会变亮——这类目标只有技能强制入口（网络骇客主动）能拉入。</p>
         */
        public final boolean ineligible;
        /** 收到该状态的本地时刻（用于递减） */
        public final long receivedAt;

        Entry(int targetId, int remainTicks, boolean dueling, boolean selfBusy, boolean pvpBlocked,
                boolean ineligible) {
            this.targetId = targetId;
            this.remainTicks = remainTicks;
            this.dueling = dueling;
            this.selfBusy = selfBusy;
            this.pvpBlocked = pvpBlocked;
            this.ineligible = ineligible;
            this.receivedAt = ClientClock.now();
        }

        /** 距可再次交战还剩多少 tick（按收到时的游戏时钟本地递减） */
        public long remainNow() {
            return Math.max(0L, remainTicks - (ClientClock.now() - receivedAt));
        }
    }

    private static final Map<Integer, Entry> ENTRIES = new ConcurrentHashMap<>();

    /** 上次向服务端请求时的目标 id（避免每帧重复请求） */
    private static int lastRequested = -1;
    private static long lastRequestAt;

    private ArenaClientState() {
    }

    /** 表硬上限：即使出现大量长期非良性条目也不无限增长 */
    private static final int MAX_ENTRIES = 128;

    public static void put(int targetId, int remainTicks, boolean dueling, boolean selfBusy,
            boolean pvpBlocked, boolean ineligible) {
        // 收到新目标状态时顺手清理：除本次目标外，已完全过期且不携带「不能打」信息的条目直接丢
        // （丢掉后 get 返回 null，canEngage 等价返回 true，不改变判定结果）。
        ENTRIES.entrySet().removeIf(e -> e.getKey() != targetId && isStaleBenign(e.getValue()));
        if (ENTRIES.size() > MAX_ENTRIES) {
            ENTRIES.clear();   // 兜底：异常情况下也不让 Map 无限膨胀
        }
        ENTRIES.put(targetId, new Entry(targetId, remainTicks, dueling, selfBusy, pvpBlocked, ineligible));
    }

    /** 条目已过期且不携带任何「不能打」的信息 → 可安全丢弃（与「没有该条目」等价） */
    private static boolean isStaleBenign(Entry e) {
        return e.remainNow() <= 0L && !e.dueling && !e.selfBusy && !e.pvpBlocked && !e.ineligible;
    }

    public static void clear(int targetId) {
        ENTRIES.remove(targetId);
    }

    public static void clearAll() {
        ENTRIES.clear();
        lastRequested = -1;
    }

    public static Entry get(int targetId) {
        return ENTRIES.get(targetId);
    }

    /** 现在能不能对这个目标发起交战（含 PvP 规则；距离由调用方另行判断） */
    public static boolean canEngage(int targetId) {
        Entry e = ENTRIES.get(targetId);
        if (e == null) {
            return true;    // 还没拿到状态：先放行，服务端仍会校验
        }
        return !e.ineligible && e.remainNow() <= 0L && !e.dueling && !e.selfBusy && !e.pvpBlocked;
    }

    /** 冷却 / 决斗中 / PvP 不允许：HUD 变灰 */
    public static boolean blocked(int targetId) {
        return !canEngage(targetId);
    }

    /** PvP 规则拦住（服务器禁 PvP 或互相拉黑） */
    public static boolean pvpBlocked(int targetId) {
        Entry e = ENTRIES.get(targetId);
        return e != null && e.pvpBlocked;
    }

    /**
     * 目标被「正常交战」永久排除（模组联动：车万女仆 → 恒灰）。
     *
     * <p>与 {@link #blocked} 的区别：那个是「现在不能打，等一下/换个人就行」，
     * 这个是「这个人永远不能通过 HUD 发起」。</p>
     */
    public static boolean ineligible(int targetId) {
        Entry e = ENTRIES.get(targetId);
        return e != null && e.ineligible;
    }

    /** 目标在决斗中 */
    public static boolean targetDueling(int targetId) {
        Entry e = ENTRIES.get(targetId);
        return e != null && e.dueling;
    }

    /** 自己正在决斗 */
    public static boolean selfBusy() {
        for (Entry e : ENTRIES.values()) {
            if (e.selfBusy) {
                return true;
            }
        }
        return false;
    }

    /**
     * 是否需要向服务端请求一次状态。
     *
     * <p>准星换到新目标时立刻请求；同一目标最多 20 tick 一次（冷却在本地递减，不必高频问）。</p>
     */
    public static boolean shouldRequest(int targetId) {
        if (targetId < 0) {
            // 切目标为空（没有可交战目标）：清空缓存，避免旧目标的条目越积越多
            clearAll();
            return false;
        }
        long now = ClientClock.now();
        if (targetId != lastRequested) {
            lastRequested = targetId;
            lastRequestAt = now;
            return true;
        }
        if (now - lastRequestAt >= 20L) {   // 20 tick = 1 秒
            lastRequestAt = now;
            return true;
        }
        return false;
    }
}
