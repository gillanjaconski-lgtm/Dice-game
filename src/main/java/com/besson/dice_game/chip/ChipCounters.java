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
    public static final String PLATE_ID = "bounty_treadmill";
    public static final int PLATE_STEP = 8;
    private static final String PLATE_COUNTER = "dice_bounty";

    private ChipCounters() {
    }

    /** 沿用旧存档的骰点余数。装配只读取进度，只有 S1 掷骰才结算。 */
    public static int plateProgress(ServerPlayer player) {
        return raw(player, PLATE_COUNTER) % PLATE_STEP;
    }

    public static int addPlateDice(ServerPlayer player, int dice) {
        if (dice <= 0) {
            return 0;
        }
        // 只接续上次的余数，避免异常存量被当成尚未领取的整层。
        return fold(player, PREFIX + PLATE_COUNTER, (long) plateProgress(player) + dice, PLATE_STEP);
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
        return fold(player, full, (long) player.getPersistentData().getInt(full) + delta, step);
    }

    private static int fold(ServerPlayer player, String full, long total, int step) {
        player.getPersistentData().putInt(full, (int) (total % step));
        return (int) (total / step);
    }

    public static int raw(ServerPlayer player, String key) {
        return Math.max(0, player.getPersistentData().getInt(PREFIX + key));
    }

    public static void reset(ServerPlayer player, String key) {
        player.getPersistentData().putInt(PREFIX + key, 0);
    }
}
