package com.besson.dice_game.dice;

import net.minecraft.core.component.DataComponentType;
import net.minecraft.world.item.ItemStack;

import com.besson.dice_game.DiceGameMod;

/**
 * 骰子点数的读写。
 *
 * <p>组件注册在 {@link DiceGameMod#DICE_VALUE}，这里只做空安全封装。</p>
 */
public final class DiceData {

    private DiceData() {
    }

    /** 读取点数（没有则为 0） */
    public static int getValue(ItemStack stack) {
        DataComponentType<Integer> type = DiceGameMod.DICE_VALUE.get();
        Integer v = stack.get(type);
        return v == null ? 0 : v;
    }

    public static void setValue(ItemStack stack, int value) {
        stack.set(DiceGameMod.DICE_VALUE.get(), Math.max(DiceItem.MIN_VALUE,
                Math.min(DiceItem.MAX_VALUE, value)));
    }

    public static void clear(ItemStack stack) {
        stack.remove(DiceGameMod.DICE_VALUE.get());
    }
}
