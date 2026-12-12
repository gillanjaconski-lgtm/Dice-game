package com.besson.dice_game.shop;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.lottery.Lottery;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/**
 * 商店会话的生命周期：玩家下线 / 换维度时作废。
 *
 * <p>会话本身不持有实体引用，泄漏量很小；留着真正的问题是「一次打开只能买一次」
 * 这类判定会跨会话生效（换维度回来还能接着买上一份）。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class ShopEvents {

    private ShopEvents() {
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            ShopManager.close(sp);
            ChipShopManager.close(sp);
            Lottery.close(sp);
        }
    }

    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            ShopManager.close(sp);
            ChipShopManager.close(sp);
            Lottery.close(sp);
        }
    }
}
