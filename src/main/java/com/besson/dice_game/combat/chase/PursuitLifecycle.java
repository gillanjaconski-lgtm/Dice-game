package com.besson.dice_game.combat.chase;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.ArenaBattles;
import com.besson.dice_game.combat.duel.ArenaEndEvent;
import com.besson.dice_game.combat.duel.ArenaStartEvent;
import com.besson.dice_game.config.Economy;
import com.besson.dice_game.mobeffect.PursuitEffect;
import com.besson.dice_game.util.GameClock;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.ICancellableEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Owns the ledger/potion clock. No absolute-time catch-up and no mutation in effect iteration. */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class PursuitLifecycle {
    private PursuitLifecycle() {}
    private record Removal(MobEffectInstance instance, ICancellableEvent event, String reason) {}
    private static final class Pending {
        final List<Removal> removals = new ArrayList<>();
        long lastEffectTick = Long.MIN_VALUE;
        boolean tickPending;
        boolean pausedAtTick;
        boolean projecting;
        long acceptedApplications;
        LivingDeathEvent death;
        boolean deathConfirmed;
    }
    // Entity identity, not UUID: clone and the old player must never share pending callbacks.
    private static final Map<LivingEntity, Pending> PENDING = new IdentityHashMap<>();
    private static Pending pending(LivingEntity holder) {
        return PENDING.computeIfAbsent(holder, ignored -> new Pending());
    }
    public static boolean isPursuit(Holder<MobEffect> effect) {
        return effect != null && effect.value() instanceof PursuitEffect;
    }
    private static MobEffectInstance effect(LivingEntity holder) {
        for (MobEffectInstance effect : holder.getActiveEffects()) {
            if (isPursuit(effect.getEffect())) return effect;
        }
        return null;
    }
    private static boolean serverSide(LivingEntity holder) {
        return holder != null && !holder.level().isClientSide;
    }

    public static int apply(LivingEntity holder, ServerPlayer owner, int durationTicks) {
        if (!serverSide(holder) || owner == null || !holder.isAlive() || !owner.isAlive()) return 0;
        reconcile(holder);
        int ticks = Math.max(1, durationTicks);
        Pending application = pending(holder);
        long acceptedBefore = application.acceptedApplications;
        MobEffectInstance added = new MobEffectInstance(DiceGameMod.PURSUIT, ticks, 0, false, true, true);
        holder.addEffect(added, owner);
        // addEffect=false can mean either denied Applicable or an accepted equal-duration merge.
        if (application.acceptedApplications == acceptedBefore || effect(holder) == null) return 0;
        // Source creation occurs only after the ordinary effect application succeeded.
        for (ChaseState.SourceRef removed : ChaseState.put(holder, owner.getUUID(), ticks,
                Math.max(1, Math.min(6, Economy.maxChases > 0 ? Economy.maxChases : 6)))) {
            ChaseEngine.cancelSource(removed, "SOURCE_REMOVED");
        }
        ChaseState.paused(holder, ArenaBattles.of(holder) != null);
        project(holder);
        return ChaseState.entries(holder).size();
    }

    public static List<ChaseState.Entry> activeSources(LivingEntity holder) {
        if (!serverSide(holder)) return List.of();
        reconcile(holder);
        return effect(holder) == null ? List.of() : ChaseState.entries(holder);
    }
    public static boolean isValid(LivingEntity holder, ChaseState.SourceRef source) {
        return holder != null && source != null && holder.getUUID().equals(source.holderId())
                && activeSources(holder).stream().anyMatch(e -> e.ref().equals(source));
    }
    public static void pause(LivingEntity holder) {
        if (!serverSide(holder)) return;
        reconcile(holder);
        ChaseState.paused(holder, true);
    }
    public static void resume(LivingEntity holder) {
        if (!serverSide(holder)) return;
        reconcile(holder);
        ChaseState.paused(holder, false);
        project(holder);
    }

    /** MobEffectInstance calls this BEFORE it decrements its private duration. Only record work. */
    public static void tickFromEffect(LivingEntity holder) {
        if (!serverSide(holder) || !ChaseState.hasLedger(holder)) return;
        reconcile(holder);
        Pending p = pending(holder);
        long tick = GameClock.now();
        if (p.lastEffectTick == tick) return;
        p.lastEffectTick = tick;
        p.tickPending = true;
        p.pausedAtTick = ChaseState.paused(holder);
    }

    /** Flush actual removals before any qualification check, including remove/re-add in one tick. */
    public static void reconcile(LivingEntity holder) {
        if (!serverSide(holder)) return;
        Pending p = PENDING.get(holder);
        MobEffectInstance current = effect(holder);
        if (p != null) {
            for (Removal r : new ArrayList<>(p.removals)) {
                if (r.event().isCanceled()) continue;
                // The event is before the real removal. Same instance means it has not happened yet.
                if (current != r.instance()) {
                    p.removals.remove(r);
                    clear(holder, r.reason());
                    return;
                }
            }
        }
        if (!holder.isAlive() && (p == null || p.death == null || p.deathConfirmed)) {
            clear(holder, "HOLDER_DEAD");
        } else if (ChaseState.hasLedger(holder)) {
            if (current == null) clear(holder, "SOURCE_REMOVED");
            else ChaseState.paused(holder, ArenaBattles.of(holder) != null);
        }
    }

    private static void finishTick(LivingEntity holder) {
        Pending p = PENDING.get(holder);
        if (p == null) return;
        // Only post-tick observes the final cancellation state of the death dispatch.
        if (p.death != null) p.deathConfirmed = !p.death.isCanceled() && !holder.isAlive();
        boolean cancelledExpiry = p.removals.stream()
                .anyMatch(r -> r.event() instanceof MobEffectEvent.Expired && r.event().isCanceled());
        reconcile(holder);
        if (p.tickPending && ChaseState.hasLedger(holder)) {
            p.tickPending = false;
            if (!p.pausedAtTick) {
                for (ChaseState.SourceRef ref : ChaseState.decrement(holder, cancelledExpiry)) {
                    ChaseEngine.cancelSource(ref, "EXPIRED");
                }
            }
        }
        p.tickPending = false;
        p.removals.clear();
        if (holder.isAlive()) { p.death = null; p.deathConfirmed = false; }
        project(holder);
        if (holder.isRemoved() || (!ChaseState.hasLedger(holder) && effect(holder) == null)) {
            PENDING.remove(holder);
        }
    }

    /** Replace an existing map value, never remove/add in an effect callback or iterator. */
    private static void project(LivingEntity holder) {
        Pending p = pending(holder);
        if (p.tickPending || p.projecting) return;
        List<ChaseState.Entry> entries = ChaseState.entries(holder);
        MobEffectInstance old = effect(holder);
        if (entries.isEmpty() || old == null) return; // command-only potion has no fabricated owner
        int duration = entries.stream().mapToInt(ChaseState.Entry::remainingTicks).max().orElse(0);
        if (old.getDuration() == duration && old.getAmplifier() == 0) return;
        MobEffectInstance projected = new MobEffectInstance(old.getEffect(), duration, 0,
                old.isAmbient(), old.isVisible(), old.showIcon());
        p.projecting = true;
        try {
            if (holder.getActiveEffectsMap().replace(old.getEffect(), old, projected)
                    && holder.level() instanceof ServerLevel level) {
                level.getChunkSource().broadcastAndSend(holder,
                        new ClientboundUpdateMobEffectPacket(holder.getId(), projected, true));
            }
        } finally {
            p.projecting = false;
        }
    }

    /** Clears provenance and queued eligibility. It never manufactures a new potion or owner. */
    public static void clear(LivingEntity holder, String reason) {
        if (holder == null) return;
        boolean hadSources = ChaseState.hasLedger(holder);
        ChaseState.clear(holder);
        Pending p = PENDING.get(holder);
        if (p != null) {
            p.removals.clear();
            p.tickPending = false;
            p.death = null;
        }
        if (hadSources) ChaseEngine.cancelHolder(holder.getUUID(), reason);
    }
    public static void clearCopiedState(Player player) {
        clear(player, "HOLDER_DEAD");
        PENDING.remove(player);
        MobEffectInstance copied = effect(player);
        if (copied != null) player.removeEffect(copied.getEffect());
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void onRemove(MobEffectEvent.Remove event) {
        if (serverSide(event.getEntity()) && isPursuit(event.getEffect()) && event.getEffectInstance() != null) {
            pending(event.getEntity()).removals.add(new Removal(event.getEffectInstance(), event, "SOURCE_REMOVED"));
        }
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void onExpired(MobEffectEvent.Expired event) {
        if (!serverSide(event.getEntity()) || event.getEffectInstance() == null
                || !isPursuit(event.getEffectInstance().getEffect())) return;
        LivingEntity holder = event.getEntity();
        if (ChaseState.paused(holder) && !ChaseState.entries(holder).isEmpty()) event.setCanceled(true);
        pending(holder).removals.add(new Removal(event.getEffectInstance(), event, "EXPIRED"));
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onAdded(MobEffectEvent.Added event) {
        if (!serverSide(event.getEntity()) || !isPursuit(event.getEffectInstance().getEffect())) return;
        // Added is posted before put/update. old=null proves real absence, even when a caller
        // removes and re-adds the very same MobEffectInstance before the server post tick.
        if (event.getOldEffectInstance() == null) reconcile(event.getEntity());
        pending(event.getEntity()).acceptedApplications++;
    }
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onEntityPost(EntityTickEvent.Post event) {
        if (event.getEntity() instanceof LivingEntity holder && serverSide(holder)) finishTick(holder);
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onServerPost(ServerTickEvent.Post event) {
        for (LivingEntity holder : new ArrayList<>(PENDING.keySet())) finishTick(holder);
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void onDeath(LivingDeathEvent event) {
        if (serverSide(event.getEntity()) && ChaseState.hasLedger(event.getEntity())) {
            Pending p = pending(event.getEntity());
            p.death = event;
            p.deathConfirmed = false;
        }
    }
    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent event) {
        if (event.getEntity() instanceof LivingEntity holder && serverSide(holder)) {
            reconcile(holder);
            project(holder);
        }
    }
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        reconcile(event.getEntity());
        project(event.getEntity());
    }
    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        reconcile(event.getEntity());
        project(event.getEntity());
    }
    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        LivingEntity holder = event.getEntity();
        finishTick(holder);
        ChaseState.paused(holder, false);
        ChaseEngine.cancelHolder(holder.getUUID(), "SESSION_CLOSED");
        PENDING.remove(holder);
    }
    @SubscribeEvent
    public static void onStart(ArenaStartEvent event) {
        pause(event.player());
        pause(event.target());
    }
    @SubscribeEvent
    public static void onEnd(ArenaEndEvent event) {
        resume(event.player());
        resume(event.target());
    }
    @SubscribeEvent
    public static void onStopping(ServerStoppingEvent event) { PENDING.clear(); }
}
