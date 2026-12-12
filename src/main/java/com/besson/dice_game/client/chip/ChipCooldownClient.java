package com.besson.dice_game.client.chip;

import com.besson.dice_game.client.ClientClock;
import com.besson.dice_game.net.ChipCooldownPayload;

import java.util.HashMap;
import java.util.Map;

/**
 * 客户端筹码冷却表（游戏 tick）。
 *
 * <p>服务端只在冷却开始 / 清除时推送一次，这里自己按游戏时钟递减（{@link ClientClock}），
 * 所以装配界面里能实时看到「冷却 12 秒」而不需要每 tick 同步。</p>
 */
public final class ChipCooldownClient {

    private static final Map<String, Long> EXPIRE = new HashMap<>();
    private static final Map<String, Integer> TOTAL = new HashMap<>();
    private static final Map<String, Integer> DEFAULT_TOTAL = Map.ofEntries(
            Map.entry("bounty_wanted", 1800),
            Map.entry("mark_laser", 1200),
            Map.entry("heal_bandage", 300),
            Map.entry("heal_medkit", 300),
            Map.entry("mark_sniper", 1200),
            Map.entry("gen_belt", 1200),
            Map.entry("gen_radio", 1200),
            Map.entry("heal_soup", 100),
            Map.entry("mark_bullet", 1800),
            Map.entry("gen_wingman", 1200),
            Map.entry("bounty_mask_hero", 2400),
            Map.entry("bounty_mask_raid", 2400),
            Map.entry("heal_capsule", 1800),
            Map.entry("gen_elytra", 200),
            // 强化熔炉：30 秒（服务端 ChipFurnaceBoost 走 ChipCooldowns.start）
            Map.entry("block_furnace", 600)
    );

    private ChipCooldownClient() {
    }

    public static void apply(ChipCooldownPayload payload) {
        String id = payload.chipId();
        int remain = payload.remainTicks();
        if (remain <= 0) {
            EXPIRE.remove(id);
            TOTAL.remove(id);
            return;
        }
        EXPIRE.put(id, ClientClock.now() + remain);
        int known = DEFAULT_TOTAL.getOrDefault(id, remain);
        int prev = TOTAL.getOrDefault(id, known);
        TOTAL.put(id, Math.max(Math.max(known, prev), remain));
    }

    /** 剩余 tick 数，无冷却返回 0 */
    public static long remainTicks(String chipId) {
        Long until = EXPIRE.get(chipId);
        if (until == null) {
            return 0L;
        }
        long left = until - ClientClock.now();
        if (left <= 0L) {
            EXPIRE.remove(chipId);
            TOTAL.remove(chipId);
            return 0L;
        }
        return left;
    }

    /** 剩余秒数（向上取整），无冷却返回 0 */
    public static int remainSeconds(String chipId) {
        long left = remainTicks(chipId);
        return left <= 0L ? 0 : (int) ((left + 19L) / 20L);
    }

    /** 剩余冷却比例 [0..1]（1 = 刚进入冷却，随倒计时下降至 0；供白幕冷却遮罩用） */
    public static float progress(String chipId) {
        long left = remainTicks(chipId);
        if (left <= 0L) {
            return 0f;
        }
        int total = TOTAL.getOrDefault(chipId, DEFAULT_TOTAL.getOrDefault(chipId, (int) left));
        if (total <= 0) {
            return 0f;
        }
        return Math.max(0f, Math.min(1f, left / (float) total));
    }

    public static void clear() {
        EXPIRE.clear();
        TOTAL.clear();
    }
}
