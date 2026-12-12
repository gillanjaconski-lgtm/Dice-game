package com.besson.dice_game.data;

import java.util.List;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

/** 星币掉落物：携带一定数量星币，被玩家拾取时转入星币栏。 */
public class CoinDropItem extends Item {

    public CoinDropItem(Properties properties) {
        super(properties);
    }

    public static int valueOf(ItemStack stack) {
        Integer v = stack.get(DiceGameMod.COIN_VALUE);
        return v == null ? 0 : v;
    }

    public static ItemStack of(int value) {
        ItemStack stack = new ItemStack(DiceGameMod.STAR_COIN.get());
        stack.set(DiceGameMod.COIN_VALUE, value);
        return stack;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip,
                                TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.dice_game.coin_drop", valueOf(stack)).withStyle(ChatFormatting.GOLD));
    }
}
