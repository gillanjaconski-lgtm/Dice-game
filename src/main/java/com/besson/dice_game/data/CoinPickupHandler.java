package com.besson.dice_game.data;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;

/** 拾取星币掉落物：数值转入星币栏并移除该物品。 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class CoinPickupHandler {

    private CoinPickupHandler() {
    }

    @SubscribeEvent
    public static void onPickup(ItemEntityPickupEvent.Pre event) {
        if (!(event.getPlayer() instanceof ServerPlayer player)) {
            return;
        }
        ItemEntity itemEntity = event.getItemEntity();
        if (itemEntity == null) {
            return;
        }
        ItemStack stack = itemEntity.getItem();
        if (stack.isEmpty() || !(stack.getItem() instanceof CoinDropItem)) {
            return;
        }
        int unitValue = CoinDropItem.valueOf(stack);
        int count = stack.getCount();
        if (unitValue > 0 && count > 0) {
            long total = (long) unitValue * (long) count;
            int clamped = (int) Math.min((long) Integer.MAX_VALUE, total);
            Coins.add(player, clamped);
        }
        itemEntity.discard();
        event.setCanPickup(TriState.FALSE);
    }
}
