package com.besson.dice_game.data;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * 星斗伤害记账表：<b>生物 UUID → （玩家 UUID → 累计伤害）</b>。
 *
 * <p>只用于「谁打了多少」，不负责任何发放。发放逻辑在
 * {@code combat/ArenaKillReward}。记录带过期时间，防止怪物跑远后记录永远留着把内存吃光。</p>
 *
 * <p><b>线程约束</b>：只在服务端主线程读写（伤害事件与 tick 都是主线程）。</p>
 */
public final class DamageTracker {

    /** 记录有效期：2 分钟没有新伤害就丢弃（用户裁定 30 秒 → 2 分钟） */
    public static final long EXPIRE_MS = 120_000L;

    private static final Map<UUID, DamageRecord> RECORDS = new HashMap<>();

    private DamageTracker() {
    }

    /** 一条击杀记录：谁打了多少、合计多少、最后更新时间 */
    public static final class DamageRecord {
        private final Map<UUID, Float> contributions = new HashMap<>();
        private float totalDamage;
        private long lastUpdateMs;

        public Map<UUID, Float> contributions() {
            return contributions;
        }

        public float totalDamage() {
            return totalDamage;
        }

        public long lastUpdateMs() {
            return lastUpdateMs;
        }
    }

    /** 记一笔：{@code attacker} 对 {@code target} 造成了 {@code amount} 点星斗伤害 */
    public static void record(UUID target, UUID attacker, float amount) {
        if (amount <= 0.0F) {
            return;
        }
        DamageRecord rec = RECORDS.computeIfAbsent(target, k -> new DamageRecord());
        rec.contributions.merge(attacker, amount, Float::sum);
        rec.totalDamage += amount;
        rec.lastUpdateMs = System.currentTimeMillis();
    }

    public static DamageRecord getRecord(UUID target) {
        return RECORDS.get(target);
    }

    public static void clear(UUID target) {
        RECORDS.remove(target);
    }

    /** 清掉所有过期记录，返回清掉的条数 */
    public static int sweepExpired() {
        long now = System.currentTimeMillis();
        int removed = 0;
        Iterator<Map.Entry<UUID, DamageRecord>> it = RECORDS.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, DamageRecord> e = it.next();
            if (now - e.getValue().lastUpdateMs > EXPIRE_MS) {
                it.remove();
                removed++;
            }
        }
        return removed;
    }

    public static int size() {
        return RECORDS.size();
    }

    public static void clearAll() {
        RECORDS.clear();
    }
}
