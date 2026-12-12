package com.besson.dice_game;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.config.ModConfigEvent;

/** 配置加载/重载时刷新客户端演出参数。 */
@SuppressWarnings("removal")
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class ConfigEvents {

    private ConfigEvents() {
    }

    @SubscribeEvent
    public static void onLoad(ModConfigEvent.Loading event) {
        refresh();
    }

    @SubscribeEvent
    public static void onReload(ModConfigEvent.Reloading event) {
        refresh();
    }

    private static void refresh() {
        if (net.neoforged.fml.loading.FMLEnvironment.dist == Dist.CLIENT) {
            if (net.neoforged.fml.loading.FMLEnvironment.dist == net.neoforged.api.distmarker.Dist.CLIENT) {
                    com.besson.dice_game.client.dice.DiceRollAnimation.applyConfig();
                }
        }
    }
}
