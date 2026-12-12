package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.EffectCards;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

/** A death event is intent: grant only after all cancellation/resurrection handlers returned. */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class FortuneTellerPassiveEvents {
    private FortuneTellerPassiveEvents() {}
    private record Pending(LivingDeathEvent event, LivingEntity victim, ServerPlayer killer) {}
    private static final ArrayList<Pending> PENDING = new ArrayList<>();
    // Entity object identity follows a lifecycle; a respawn with the same UUID is a new object.
    private static final Set<LivingEntity> GRANTED = Collections.newSetFromMap(new WeakHashMap<>());
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onDeath(LivingDeathEvent event) {
        if (!event.getEntity().level().isClientSide()
                && FortuneTellerSkillAdapter.hasDestinedEnding(event.getEntity())
                && event.getSource().getEntity() instanceof ServerPlayer killer) {
            PENDING.add(new Pending(event, event.getEntity(), killer));
        }
    }
    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post event) {
        GRANTED.removeIf(LivingEntity::isAlive);
        if (PENDING.isEmpty()) return;
        var ready = new ArrayList<>(PENDING); PENDING.clear();
        for (Pending p : ready) {
            if (p.event().isCanceled() || p.victim().isAlive() || p.victim().getHealth() > 0
                    || !GRANTED.add(p.victim())) continue;
            EffectCards.giveCard(p.killer(), FortuneTellerSkillAdapter.WISH_CARD);
            DiceGameMod.LOGGER.info("[占卜少女] {} 真正死亡，击杀者 {} 获得星愿之力",
                    p.victim().getName().getString(), p.killer().getName().getString());
        }
    }
    @SubscribeEvent public static void onStop(ServerStoppingEvent event) { PENDING.clear(); GRANTED.clear(); }
}
