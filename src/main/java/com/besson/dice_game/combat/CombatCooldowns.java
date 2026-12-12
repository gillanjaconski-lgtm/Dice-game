package com.besson.dice_game.combat;

import java.util.Map;
import java.util.UUID;

import com.besson.dice_game.util.GameClock;
import java.util.concurrent.ConcurrentHashMap;

/** 玩家-目标 冷却（阶段 1 仅记录，战斗系统接入后复用）。 */
public final class CombatCooldowns {

    public static final long COOLDOWN_TICKS = 1200L;   // 60 秒（★ tick 口径）

    private static final Map<String, Long> UNTIL = new ConcurrentHashMap<>();
    /** 表大小到阈值时顺手清掉已过期的条目（长期开服的服务器不会无限增长） */
    private static final int PURGE_THRESHOLD = 512;

    private CombatCooldowns() {
    }

    private static String key(UUID player, UUID target) {
        return player + "|" + target;
    }

    public static boolean isCooling(UUID player, UUID target) {
        Long until = UNTIL.get(key(player, target));
        return until != null && until > GameClock.now();
    }

    /** 剩余冷却 tick（0 = 现在就能打）；给 HUD 同步用 */
    public static int remainingTicks(UUID player, UUID target) {
        Long until = UNTIL.get(key(player, target));
        if (until == null) {
            return 0;
        }
        long left = until - GameClock.now();
        return left <= 0L ? 0 : (int) Math.min(Integer.MAX_VALUE, left);
    }

    /** 跳过冷却（网络骇客主动：不写冷却，而不是写 0） */
    public static void skip(UUID player, UUID target) {
        UNTIL.remove(key(player, target));
    }

    /**
     * ★ 2026-12-04（突袭格）：<b>立刻清除</b>「这名玩家 → 这一个目标」的决斗冷却。
     *
     * <p>与 {@link #skip} 是同一个动作（摘掉 {@code (player, target)} 那一条键），
     * 分开命名只为把语义说清：{@code skip} 是「这一场不写冷却」，
     * 这里是「把已经挂上的冷却清掉」。</p>
     *
     * <p><b>影响面</b>：冷却表的键是 {@code playerUUID|targetUUID}（见 {@link #key}），
     * 所以只清<b>这一格</b>——同一名玩家对其他目标的冷却、
     * 以及目标对这名玩家的反向冷却都不受影响。</p>
     *
     * @return 清除前是否真的在冷却中（供调用方决定要不要提示 / 打日志）
     */
    public static boolean clear(UUID player, UUID target) {
        if (player == null || target == null) {
            return false;
        }
        boolean wasCooling = remainingTicks(player, target) > 0;
        UNTIL.remove(key(player, target));
        return wasCooling;
    }

    public static void start(UUID player, UUID target) {
        long now = GameClock.now();
        if (UNTIL.size() >= PURGE_THRESHOLD) {
            UNTIL.entrySet().removeIf(e -> e.getValue() <= now);
        }
        UNTIL.put(key(player, target), now + COOLDOWN_TICKS);
    }

    /** 关服 / 换存档时清空（静态表不能跨世界残留） */
    public static void clearAll() {
        UNTIL.clear();
    }
}
