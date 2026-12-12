package com.besson.dice_game.client;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.client.particle.BuffBarParticle;
import com.besson.dice_game.client.particle.HealPlusParticle;
import com.besson.dice_game.client.particle.SuddenDeathParticle;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent;

/**
 * 客户端自定义粒子 provider 注册（{@code Dist.CLIENT} MOD 总线事件）。
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ClientParticleProviders {

    private ClientParticleProviders() {
    }

    @SubscribeEvent
    public static void registerProviders(RegisterParticleProvidersEvent event) {
        event.registerSpriteSet(DiceGameMod.BUFF_BAR_PARTICLE.get(),
                BuffBarParticle.Factory::new);
        event.registerSpriteSet(DiceGameMod.HEAL_PLUS_PARTICLE.get(),
                HealPlusParticle.Factory::new);
        event.registerSpriteSet(DiceGameMod.SUDDEN_DEATH_PARTICLE.get(),
                SuddenDeathParticle.Factory::new);
    }
}
