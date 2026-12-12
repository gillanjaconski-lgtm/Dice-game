package com.besson.dice_game.adv;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import com.besson.dice_game.DiceGameMod;

/** 首次击杀的骰子奖励（静默发放，不弹提示）。 */
public final class FirstKillDice {

    /** 持久数据键：已经给过首次击杀的骰子 */
    public static final String KEY = "dice_game_first_kill_dice";

    private FirstKillDice() {
    }

    public static void give(ServerPlayer player) {
        ItemStack dice = new ItemStack(DiceGameMod.DICE.get());
        // K2：统一走加固后的发物品方法（copy + 检查剩余量 + 清除拾取延迟）
        com.besson.dice_game.tile.TileEffects.give(player, dice);
        // 成就「愿骰子之神保佑你」由原版 inventory_changed 触发器自动判定，这里不用管
    }
}
