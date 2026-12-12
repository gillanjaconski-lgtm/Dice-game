package com.besson.dice_game.event;

import net.minecraft.world.entity.player.Player;

/** 事件产生的临时状态（跨 tick 保留）。 */
public final class EventStatus {

    private static final String KEY_DOUBLE = "dice_game_double_dice";

    private EventStatus() {
    }

    /** 急行：下次掷骰使用两枚骰子 */
    public static void setDoubleDice(Player p, boolean v) {
        p.getPersistentData().putBoolean(KEY_DOUBLE, v);
    }

    public static boolean hasDoubleDice(Player p) {
        return p.getPersistentData().getBoolean(KEY_DOUBLE);
    }
}
