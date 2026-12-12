package com.besson.dice_game.chip;

import net.minecraft.server.level.ServerPlayer;

/**
 * 「每 N 点累计一次」的通用计数器（骰点累计、移动距离累计、用牌张数）。
 *
 * <p>余数保留在玩家 persistent NBT 里，所以「每 5 骰点 +1 电量」不会因为
 * 每次只掷 1~6 点而永远触发不了。</p>
 */
public final class ChipCounters {

    private static final String PREFIX = "dice_game_chip_count_";

    private ChipCounters() {
    }

    /**
     * 累加并折算次数。
     *
     * @return 本次跨过了几个 step（0 表示还不够）
     */
    public static int addAndFold(ServerPlayer player, String key, int delta, int step) {
        if (delta <= 0 || step <= 0) {
            return 0;
        }
        String full = PREFIX + key;
        int remain = player.getPersistentData().getInt(full) + delta;
        int gain = remain / step;
        player.getPersistentData().putInt(full, remain % step);
        return gain;
    }

    public static int raw(ServerPlayer player, String key) {
        return Math.max(0, player.getPersistentData().getInt(PREFIX + key));
    }

    public static void reset(ServerPlayer player, String key) {
        player.getPersistentData().putInt(PREFIX + key, 0);
    }
}
