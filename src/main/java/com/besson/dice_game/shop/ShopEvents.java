package com.besson.dice_game.shop;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.CardCraftSessions;
import com.besson.dice_game.combat.duel.ArenaStartEvent;
import com.besson.dice_game.lottery.Lottery;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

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

    private static void invalidate(ServerPlayer sp, boolean leaving) {
        CardCraftSessions.clear(sp);
        ShopManager.close(sp);
        Lottery.close(sp);
        if (leaving) {
            ChipShopManager.close(sp);
        } else {
            ChipShopManager.invalidateUnpaid(sp);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) invalidate(sp, true);
    }

    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) invalidate(sp, true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (!event.isCanceled() && event.getEntity() instanceof ServerPlayer sp) invalidate(sp, false);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onGameModeChange(PlayerEvent.PlayerChangeGameModeEvent event) {
        if (!event.isCanceled() && event.getNewGameMode() == GameType.SPECTATOR
                && event.getEntity() instanceof ServerPlayer sp) {
            invalidate(sp, false);
        }
    }

    @SubscribeEvent
    public static void onArenaStart(ArenaStartEvent event) {
        invalidate(event.player(), false);
        if (event.target() instanceof ServerPlayer other) invalidate(other, false);
    }

    @SubscribeEvent
    public static void checkCraftStation(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            CardCraftSessions.tick(sp);
            ChipShopManager.tick(sp, sp.level().getGameTime());
        }
    }
}
