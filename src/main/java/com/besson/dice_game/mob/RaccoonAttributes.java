package com.besson.dice_game.mob;

import com.besson.dice_game.DiceGameMod;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;

@SuppressWarnings("removal")
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class RaccoonAttributes {

    private RaccoonAttributes() {
    }

    @SubscribeEvent
    public static void onCreateAttributes(EntityAttributeCreationEvent event) {
        event.put(DiceGameMod.RACCOON_THIEF.get(), RaccoonThiefEntity.createAttributes().build());
        event.put(DiceGameMod.TENTACLE.get(), TentacleEntity.createAttributes().build());
        // ★ 2026-11-20 青春少女坐骑转 LivingEntity：注册属性表（MAX_HEALTH=20 但全免伤、移速 0 走自写物理…）。
        event.put(DiceGameMod.YOUTH_MOUNT.get(),
                com.besson.dice_game.entity.YouthMountEntity.createAttributes().build());
    }
}
