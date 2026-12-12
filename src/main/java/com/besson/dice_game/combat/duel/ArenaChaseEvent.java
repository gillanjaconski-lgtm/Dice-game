package com.besson.dice_game.combat.duel;

import com.besson.dice_game.combat.chase.ChaseState;
import com.besson.dice_game.combat.chase.PursuitRound;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.ICancellableEvent;

/** One cancellable event at pursuit impact, after formula modifiers and before spending fire. */
public class ArenaChaseEvent extends Event implements ICancellableEvent {
    private final int sessionId;
    private final LivingEntity attacker;
    private final LivingEntity defender;
    private final LivingEntity owner;
    private final int foxfire;
    private final PursuitRound pursuitRound;
    private final long entryId;
    private final ChaseState.SourceRef source;
    private int damage;

    /** Compatibility constructor for external consumers; authoritative chains use full tokens. */
    public ArenaChaseEvent(int sessionId, LivingEntity attacker, LivingEntity defender,
            LivingEntity owner, int foxfire, int damage) {
        this(sessionId, null, 0, null, attacker, defender, owner, foxfire, damage);
    }
    public ArenaChaseEvent(PursuitRound round, long entryId, ChaseState.SourceRef source,
            LivingEntity holder, LivingEntity target, LivingEntity owner, int foxfire, int damage) {
        this(round.sid(), round, entryId, source, holder, target, owner, foxfire, damage);
    }
    private ArenaChaseEvent(int sid, PursuitRound round, long entryId, ChaseState.SourceRef source,
            LivingEntity holder, LivingEntity target, LivingEntity owner, int foxfire, int damage) {
        this.sessionId = sid;
        this.pursuitRound = round;
        this.entryId = entryId;
        this.source = source;
        this.attacker = holder;
        this.defender = target;
        this.owner = owner;
        this.foxfire = foxfire;
        this.damage = Math.max(0, damage);
    }
    public int sessionId() { return sessionId; }
    /** Original holder A, never the counterattack's source. */
    public LivingEntity attacker() { return attacker; }
    public LivingEntity defender() { return defender; }
    public LivingEntity owner() { return owner; }
    public int foxfire() { return foxfire; }
    /** Formula is already normally modified once; changing this value never reruns multipliers. */
    public int damage() { return damage; }
    public void setDamage(int value) { damage = Math.max(0, value); }
    public PursuitRound pursuitRound() { return pursuitRound; }
    public long entryId() { return entryId; }
    public ChaseState.SourceRef source() { return source; }
}
