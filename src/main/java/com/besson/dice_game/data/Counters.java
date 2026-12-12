package com.besson.dice_game.data;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

/**
 * 玩家的「反击」层数（纯数据）。
 *
 * <p>星斗场里守方按血量活下来后可以反击一轮：玩家需要消耗 1 层，
 * 敌对生物则是永久能力、不限次数。与 Stars（星级系统，已移除）一样存玩家持久化 NBT。</p>
 */
public final class Counters {

    private static final String KEY = "dice_game_counter_stacks";

    /** 层数上限（防止刷到天文数字） */
    public static final int MAX = 99;

    private Counters() {
    }

    public static int get(Player player) {
        return Mth.clamp(player.getPersistentData().getInt(KEY), 0, MAX);
    }

    public static void set(Player player, int value) {
        player.getPersistentData().putInt(KEY, Mth.clamp(value, 0, MAX));
        // ★ 2026-12-04：反击层数要在 HUD 上显示（图标 textures/gui/chip/stat_counter.png），
        //   值一变就推给客户端。ChipLayerSync.push 幂等，层数/印记没变时只是重发快照。
        if (player instanceof net.minecraft.server.level.ServerPlayer sp) {
            com.besson.dice_game.chip.layer.ChipLayerSync.push(sp);
        }
    }

    /** 加减层数，返回变化后的值 */
    public static int add(Player player, int delta) {
        int v = Mth.clamp(get(player) + delta, 0, MAX);
        set(player, v);
        return v;
    }

    public static boolean has(Player player) {
        return get(player) > 0;
    }

    /** 消耗一层；没有层数时返回 false */
    public static boolean take(Player player) {
        if (get(player) <= 0) {
            return false;
        }
        add(player, -1);
        return true;
    }
}
