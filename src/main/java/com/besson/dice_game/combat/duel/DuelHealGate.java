package com.besson.dice_game.combat.duel;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingHealEvent;

/**
 * 决斗中禁止一切治疗（企划 2026-11-10 §8 / §9）。
 *
 * <p>带 {@link DuelTag} 标签的实体收到的每一次 {@code heal()} 都被压成 0：
 * 药水、饱和回血、自然恢复、筹码疗愈、技能卡治疗全都走 {@code LivingEntity#heal}，
 * 所以拦在这里一处即可。</p>
 *
 * <p>星斗场自己的血量不走 heal（{@code ArenaStats} 直接写虚拟值 / {@code setHealth}），
 * 因此不受影响。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class DuelHealGate {

    private DuelHealGate() {
    }

    @SubscribeEvent
    public static void onHeal(LivingHealEvent event) {
        if (event.getAmount() <= 0.0F) {
            return;
        }
        if (event.getEntity() instanceof ServerPlayer sp && DuelTag.isDueling(sp)) {
            event.setAmount(0.0F);
        }
    }
}
