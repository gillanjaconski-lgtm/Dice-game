package com.besson.dice_game.combat.chase;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.battle.BattleRules;
import com.besson.dice_game.chip.ability.ChipFormulaValues;
import com.besson.dice_game.chip.ability.ChipPhase;
import com.besson.dice_game.combat.AttackSnapshot;
import com.besson.dice_game.combat.BattleFormulaInputs;
import com.besson.dice_game.combat.RangedAttackJudge;
import com.besson.dice_game.combat.duel.ArenaChaseEvent;
import com.besson.dice_game.combat.duel.ArenaEndEvent;
import com.besson.dice_game.config.Economy;
import com.besson.dice_game.data.RoleSeals;
import com.besson.dice_game.net.ArenaChasePayload;
import com.besson.dice_game.net.ArenaChasePayload.Reason;
import com.besson.dice_game.util.GameClock;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Server-owned, one-shot-per-source chain entered only after the complete main action. */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class ChaseEngine {
    private ChaseEngine() {}
    private static final UUID ZERO = new UUID(0, 0);
    private static final int ENTER_TICKS = 4;
    private enum Stage { CANDIDATE, PLANNED, FIRING, RESOLVED, CANCELLED, PRESENTATION_DONE }
    private record Token(UUID battle, int sid, int round, long action, long chain) {
        static Token of(PursuitRound r) { return new Token(r.battleId(), r.sid(), r.round(), r.actionId(), r.chainId()); }
    }
    private static final class Shot {
        final ChaseState.SourceRef source;
        final long id;
        final int ordinal;
        Stage stage = Stage.CANDIDATE;
        boolean entered;
        long enterTick, attackTick, hitTick, endTick;
        Reason invalidated;
        Shot(ChaseState.SourceRef source, int ordinal) {
            this.source = source; this.ordinal = ordinal; this.id = ordinal + 1L;
        }
    }
    private static final class Chain {
        final PursuitRound round;
        final PursuitHost host;
        final List<Shot> shots;
        boolean firstBonusPending;
        boolean completed;
        boolean started;
        boolean chainCancelSent;
        Reason deferredCancel;
        int index;
        long lastHit, presentationEnd;
        Chain(PursuitRound round, PursuitHost host, List<ChaseState.Entry> entries) {
            this.round = round; this.host = host;
            this.firstBonusPending = round.firstValidBonus();
            this.lastHit = this.presentationEnd = round.mainCompleteTick();
            this.shots = new ArrayList<>();
            for (int i = 0; i < entries.size(); i++) shots.add(new Shot(entries.get(i).ref(), i));
        }
        Shot current() { return index < shots.size() ? shots.get(index) : null; }
    }
    // Completed records are tombstones until the owning session closes.
    private static final Map<Token, Chain> CHAINS = new LinkedHashMap<>();
    private static final Map<UUID, Integer> ENERGY = new HashMap<>();

    public static boolean begin(PursuitRound round, PursuitHost host) {
        Token token = Token.of(round);
        Chain existing = CHAINS.get(token);
        if (existing != null) return existing.started;
        long now = GameClock.now();
        if (now < round.mainCompleteTick() || !host.isCurrent(round)) return false;
        LivingEntity holder = host.resolveParticipant(round.holderId());
        LivingEntity target = host.resolveParticipant(round.targetId());
        if (!aliveOnline(host.server(), holder) || !aliveOnline(host.server(), target)) return false;
        List<ChaseState.Entry> sources = PursuitLifecycle.activeSources(holder);
        Chain chain = new Chain(round, host, sources);
        CHAINS.put(token, chain); // Publish identity before any callback can re-enter begin.
        chain.started = sources.stream().anyMatch(e -> ownerProblem(chain, e.ref()) == null);
        if (!chain.started) { chain.completed = true; return false; }
        advance(chain, now);
        return true;
    }

    public static boolean isBusy(UUID battleId, int sid, int round, long actionId) {
        return CHAINS.values().stream().anyMatch(c -> matches(c, battleId, sid, round, actionId)
                && c.started && !c.completed);
    }
    public static long presentationEndTick(UUID battleId, int sid, int round, long actionId) {
        return CHAINS.values().stream().filter(c -> matches(c, battleId, sid, round, actionId))
                .mapToLong(c -> c.presentationEnd).max().orElse(0);
    }
    private static boolean matches(Chain c, UUID battle, int sid, int round, long action) {
        return c.round.battleId().equals(battle) && c.round.sid() == sid
                && c.round.round() == round && c.round.actionId() == action;
    }
    public static void cancelSession(UUID battleId, int sid, String reason) {
        for (Chain c : new ArrayList<>(CHAINS.values())) {
            if (c.round.battleId().equals(battleId) && c.round.sid() == sid) cancelChain(c, reason(reason));
        }
    }
    public static void cancelSource(ChaseState.SourceRef source, String reason) {
        Reason why = reason(reason);
        for (Chain c : new ArrayList<>(CHAINS.values())) {
            if (c.completed) continue;
            for (Shot shot : c.shots) {
                if (!shot.source.equals(source)) continue;
                if (shot.stage == Stage.FIRING) shot.invalidated = why;
                else if (shot.stage == Stage.CANDIDATE || shot.stage == Stage.PLANNED) cancelEntry(c, shot, why);
            }
        }
    }
    public static void cancelHolder(UUID holderId, String reason) {
        for (Chain c : new ArrayList<>(CHAINS.values())) {
            if (c.round.holderId().equals(holderId)) cancelChain(c, reason(reason));
        }
    }
    private static Reason reason(String reason) {
        try { return Reason.valueOf(reason); } catch (RuntimeException ignored) { return Reason.SOURCE_REMOVED; }
    }
    private static boolean aliveOnline(MinecraftServer server, LivingEntity entity) {
        return entity != null && entity.isAlive() && !entity.isRemoved()
                && (!(entity instanceof ServerPlayer p) || server.getPlayerList().getPlayer(p.getUUID()) == p);
    }
    private static Reason participantsProblem(Chain c) {
        if (!c.host.isCurrent(c.round)) return Reason.STALE_TOKEN;
        if (!aliveOnline(c.host.server(), c.host.resolveParticipant(c.round.holderId()))) return Reason.HOLDER_DEAD;
        if (!aliveOnline(c.host.server(), c.host.resolveParticipant(c.round.targetId()))) return Reason.TARGET_DEAD;
        return null;
    }
    private static Reason ownerProblem(Chain c, ChaseState.SourceRef ref) {
        ServerPlayer owner = c.host.server().getPlayerList().getPlayer(ref.ownerId());
        if (owner == null || owner.isRemoved()) return Reason.OWNER_OFFLINE;
        if (!owner.isAlive()) return Reason.OWNER_DEAD;
        if (ref.ownerId().equals(c.round.targetId())) return Reason.STALE_TOKEN;
        if (RoleSeals.foxfire(owner) <= 0) return Reason.NO_FOXFIRE;
        return null;
    }
    private static Reason eligibility(Chain c, Shot shot) {
        Reason reason = participantsProblem(c);
        if (reason != null) return reason;
        if (shot.invalidated != null) return shot.invalidated;
        if (!PursuitLifecycle.isValid(c.host.resolveParticipant(c.round.holderId()), shot.source)) return Reason.SOURCE_REMOVED;
        return ownerProblem(c, shot.source);
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        long now = GameClock.now();
        for (Chain c : new ArrayList<>(CHAINS.values())) {
            if (!c.completed) advance(c, now);
        }
    }
    private static void advance(Chain c, long now) {
        if (c.completed) return;
        Shot current = c.current();
        if (current != null && current.stage == Stage.FIRING) return;
        Reason participant = participantsProblem(c);
        if (participant != null) cancelChain(c, participant);
        while (c.index < c.shots.size()) {
            Shot s = c.current();
            if (s.stage == Stage.RESOLVED || s.stage == Stage.CANCELLED) {
                if (now < s.endTick) return;
                s.stage = Stage.PRESENTATION_DONE;
                c.index++;
                continue;
            }
            if (s.stage == Stage.PRESENTATION_DONE) { c.index++; continue; }
            if (s.stage == Stage.CANDIDATE) {
                Reason invalid = eligibility(c, s);
                if (invalid != null) { cancelEntry(c, s, invalid); continue; }
                plan(c, s, now);
            }
            if (s.stage == Stage.PLANNED) {
                if (!s.entered && now >= s.enterTick) {
                    Reason invalid = eligibility(c, s);
                    if (invalid != null) { cancelEntry(c, s, invalid); continue; }
                    s.entered = true;
                }
                if (now < s.hitTick) return;
                fire(c, s, now);
                continue;
            }
            return;
        }
        if (now >= c.presentationEnd && !c.completed) {
            c.completed = true; // before host callback
            c.host.complete(c.round, c.presentationEnd);
        }
    }
    private static void plan(Chain c, Shot s, long now) {
        ServerPlayer owner = c.host.server().getPlayerList().getPlayer(s.source.ownerId());
        AttackSnapshot attack = RangedAttackJudge.freezePursuit(owner);
        int gap = Math.max(12, Math.min(120, Economy.chaseIntervalTicks));
        s.enterTick = Math.max(now + 2L, Math.max(c.presentationEnd, c.lastHit + gap - ENTER_TICKS - attack.hitOffsetTicks()));
        s.attackTick = s.enterTick + ENTER_TICKS;
        s.hitTick = s.attackTick + attack.hitOffsetTicks();
        s.endTick = s.attackTick + attack.totalTicks();
        c.presentationEnd = Math.max(c.presentationEnd, s.endTick);
        s.stage = Stage.PLANNED;
        c.host.send(payload(c, s, ArenaChasePayload.Kind.PLAN,
                new ArenaChasePayload.Plan(c.host.captureOwner(owner), attack, s.source.order(),
                        s.ordinal, c.shots.size(), now, s.enterTick, s.attackTick, s.hitTick, s.endTick,
                        c.round.zeroAllDefense(), c.firstBonusPending), null, null));
    }
    private static void fire(Chain c, Shot s, long now) {
        if (s.stage != Stage.PLANNED) return;
        s.stage = Stage.FIRING; // Event/hurt may synchronously call cancel, begin or end.
        try {
            fireOnce(c, s, now);
        } catch (RuntimeException failure) {
            DiceGameMod.LOGGER.error("[追击] Impact failed battle={} action={} chain={} entry={}",
                    c.round.battleId(), c.round.actionId(), c.round.chainId(), s.id, failure);
            // Never replay a possibly spent/committed shot, even when an extension callback fails.
            if (s.stage == Stage.FIRING) cancelFiring(c, s, Reason.SESSION_CLOSED);
        }
    }
    private static void fireOnce(Chain c, Shot s, long now) {
        Reason invalid = eligibility(c, s);
        if (invalid != null) { cancelFiring(c, s, invalid); return; }
        LivingEntity holder = c.host.resolveParticipant(c.round.holderId());
        LivingEntity target = c.host.resolveParticipant(c.round.targetId());
        ServerPlayer owner = c.host.server().getPlayerList().getPlayer(s.source.ownerId());
        int foxfire = RoleSeals.foxfire(owner);
        double attack = owner.getAttributeValue(Attributes.ATTACK_DAMAGE);
        int flat = 0;
        double multiplier = 1;
        if (target instanceof ServerPlayer victim) {
            ChipFormulaValues.Values values = ChipFormulaValues.preview(ChipPhase.S4C_DEFEND, victim, owner);
            flat = -values.flat();
            multiplier = values.multiplier();
        }
        BattleRules.NormalModifiers normal = BattleFormulaInputs.normalModifiers(target, flat, multiplier,
                c.firstBonusPending ? .20 : 0);
        BattleRules.DamageResult formula = BattleRules.calculatePursuit(attack, foxfire,
                c.round.defense(), c.round.zeroAllDefense(), normal);
        ArenaChaseEvent event = new ArenaChaseEvent(c.round, s.id, s.source, holder, target, owner,
                foxfire, formula.formulaDamage());
        NeoForge.EVENT_BUS.post(event);
        if (event.isCanceled()) { cancelFiring(c, s, Reason.EVENT_CANCELLED); return; }
        invalid = eligibility(c, s);
        if (invalid != null || c.deferredCancel != null) {
            cancelFiring(c, s, invalid != null ? invalid : c.deferredCancel); return;
        }
        if (!RoleSeals.spendFoxfire(owner)) { cancelFiring(c, s, Reason.NO_FOXFIRE); return; }
        // Spending can synchronously invoke resource listeners. Recheck identity/provenance,
        // but not the now-decremented fire (the last layer legitimately launches this shot).
        invalid = participantsProblem(c);
        if (invalid == null && !aliveOnline(c.host.server(), owner)) invalid = Reason.OWNER_OFFLINE;
        if (invalid == null && !PursuitLifecycle.isValid(holder, s.source)) invalid = Reason.SOURCE_REMOVED;
        if (invalid == null) invalid = s.invalidated != null ? s.invalidated : c.deferredCancel;
        if (invalid != null) { cancelFiring(c, s, invalid); return; }
        int committed = event.damage();
        PursuitHost.Impact impact = c.host.apply(c.round, s.id, s.source, owner, formula.withFormulaDamage(committed));
        boolean consumed = c.firstBonusPending && impact.actualDamage() > 0;
        if (consumed) c.firstBonusPending = false;
        c.lastHit = now;
        s.stage = Stage.RESOLVED;
        c.host.send(payload(c, s, ArenaChasePayload.Kind.RESULT, null,
                new ArenaChasePayload.Result(now, s.endTick, attack, foxfire, true, formula, committed,
                        impact.actualDamage(), impact.targetPanelHp(), impact.targetPanelMax(),
                        impact.targetHealth(), impact.targetAbsorption(), impact.dead(), consumed), null));
        // RESULT and bonus consumption are committed before any synchronous-death cancellation.
        if (impact.dead()) cancelChain(c, Reason.TARGET_DEAD);
        else if (c.deferredCancel != null) cancelChain(c, c.deferredCancel);
    }
    private static void cancelFiring(Chain c, Shot s, Reason reason) {
        s.stage = Stage.PLANNED;
        cancelEntry(c, s, reason);
        if (c.deferredCancel != null) cancelChain(c, c.deferredCancel);
    }
    private static void cancelEntry(Chain c, Shot s, Reason reason) {
        if (s.stage != Stage.CANDIDATE && s.stage != Stage.PLANNED) return;
        s.stage = Stage.CANCELLED;
        c.host.send(payload(c, s, ArenaChasePayload.Kind.CANCEL, null, null,
                new ArenaChasePayload.Cancel(ArenaChasePayload.Scope.ENTRY, reason, GameClock.now(), c.presentationEnd)));
    }
    private static void cancelChain(Chain c, Reason reason) {
        if (c.completed || !c.started || c.chainCancelSent) return;
        Shot current = c.current();
        if (current != null && current.stage == Stage.FIRING) { c.deferredCancel = reason; return; }
        for (Shot s : c.shots) {
            if (s.stage == Stage.CANDIDATE || s.stage == Stage.PLANNED) s.stage = Stage.CANCELLED;
        }
        c.chainCancelSent = true;
        c.deferredCancel = null;
        c.host.send(payload(c, null, ArenaChasePayload.Kind.CANCEL, null, null,
                new ArenaChasePayload.Cancel(ArenaChasePayload.Scope.CHAIN, reason, GameClock.now(), c.presentationEnd)));
    }
    private static ArenaChasePayload payload(Chain c, Shot s, ArenaChasePayload.Kind kind,
            ArenaChasePayload.Plan plan, ArenaChasePayload.Result result, ArenaChasePayload.Cancel cancel) {
        PursuitRound r = c.round;
        return new ArenaChasePayload(r.sid(), 0, r.round(), r.actionId(), r.chainId(), s == null ? 0 : s.id,
                r.battleId(), r.holderId(), r.targetId(), s == null ? ZERO : s.source.ownerId(),
                s == null ? ZERO : s.source.epoch(), s == null ? 0 : s.source.generation(), kind, plan, result, cancel);
    }

    /** Retained energy API; only live potion-backed sources earn the owner's fire. */
    public static void onEnergySpent(ServerPlayer player, int cost) {
        if (player == null || cost <= 0) return;
        long accumulated = (long) ENERGY.getOrDefault(player.getUUID(), 0) + cost;
        int earned = (int) Math.min(Integer.MAX_VALUE, accumulated / 3);
        ENERGY.put(player.getUUID(), (int) (accumulated % 3));
        if (earned == 0 || player.getServer() == null) return;
        for (ChaseState.Entry entry : PursuitLifecycle.activeSources(player)) {
            ServerPlayer owner = player.getServer().getPlayerList().getPlayer(entry.ref().ownerId());
            if (aliveOnline(player.getServer(), owner)) RoleSeals.addFoxfire(owner, earned);
        }
    }
    @SubscribeEvent
    public static void onDuelEnd(ArenaEndEvent event) {
        ENERGY.remove(event.player().getUUID());
        if (event.target() != null) ENERGY.remove(event.target().getUUID());
        for (Chain c : new ArrayList<>(CHAINS.values())) {
            if (c.round.sid() != event.sessionId()) continue;
            cancelChain(c, Reason.SESSION_CLOSED);
            // A must not publish end during FIRING; retain if an abnormal caller does so.
            if (c.current() == null || c.current().stage != Stage.FIRING) CHAINS.remove(Token.of(c.round));
        }
    }
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        for (Chain c : new ArrayList<>(CHAINS.values())) cancelChain(c, Reason.SESSION_CLOSED);
        CHAINS.clear();
        ENERGY.clear();
    }
}
