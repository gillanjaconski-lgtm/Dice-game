package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.battle.BattleRules;
import com.besson.dice_game.combat.AttackSnapshot;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** One immutable source entry per packet; body is selected explicitly by kind. */
public record ArenaChasePayload(int sid, int seq, int round, long actionId, long chainId, long entryId,
        UUID battleId, UUID holderId, UUID targetId, UUID ownerId, UUID sourceEpoch, long sourceGeneration,
        Kind kind, Plan plan, Result result, Cancel cancel) implements CustomPacketPayload {
    public enum Kind { PLAN, RESULT, CANCEL }
    public enum Scope { ENTRY, CHAIN }
    public enum Reason { SOURCE_REMOVED, EXPIRED, OWNER_OFFLINE, OWNER_DEAD, NO_FOXFIRE,
        HOLDER_DEAD, TARGET_DEAD, SESSION_CLOSED, STALE_TOKEN, EVENT_CANCELLED }
    public record Plan(ArenaActorSnapshot actor, AttackSnapshot attack, long sourceOrder,
            int ordinal, int candidateCount, long serverTick, long enterTick, long attackTick,
            long hitTick, long endTick, boolean zeroAllDefense, boolean firstBonusCandidate) {
        public Plan { Objects.requireNonNull(actor); Objects.requireNonNull(attack);
            if (ordinal < 0 || candidateCount < 1 || candidateCount > 6 || ordinal >= candidateCount
                    || enterTick > attackTick || attackTick > hitTick || hitTick > endTick)
                throw new IllegalArgumentException("Invalid pursuit plan"); }
    }
    public record Result(long serverTick, long endTick, double ownerCurrentAttack, int foxfireBefore,
            boolean foxfireSpent, BattleRules.DamageResult formula, int committedDamage, int actualDamage,
            int targetPanelHp, int targetPanelMax, float targetHealth, float targetAbsorption,
            boolean dead, boolean firstBonusConsumed) {
        public Result { Objects.requireNonNull(formula); ArenaCombatCodecs.finite(ownerCurrentAttack);
            if (!Float.isFinite(targetHealth) || !Float.isFinite(targetAbsorption) || committedDamage < 0 || actualDamage < 0)
                throw new IllegalArgumentException("Invalid pursuit result"); }
    }
    public record Cancel(Scope scope, Reason reason, long serverTick, long presentationEndTick) {
        public Cancel { Objects.requireNonNull(scope); Objects.requireNonNull(reason); }
    }
    public ArenaChasePayload {
        Objects.requireNonNull(battleId); Objects.requireNonNull(holderId); Objects.requireNonNull(targetId);
        Objects.requireNonNull(ownerId); Objects.requireNonNull(sourceEpoch); Objects.requireNonNull(kind);
        if ((kind == Kind.PLAN ? plan == null || result != null || cancel != null
                : kind == Kind.RESULT ? result == null || plan != null || cancel != null
                : cancel == null || plan != null || result != null)) throw new IllegalArgumentException("Wrong pursuit body");
        if (entryId < 0 || (entryId == 0 && !(kind == Kind.CANCEL && cancel.scope() == Scope.CHAIN)))
            throw new IllegalArgumentException("Invalid pursuit entry");
    }
    public ArenaChasePayload withSeq(int value) { return new ArenaChasePayload(sid,value,round,actionId,chainId,entryId,
            battleId,holderId,targetId,ownerId,sourceEpoch,sourceGeneration,kind,plan,result,cancel); }
    public static final Type<ArenaChasePayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID,"arena_chase"));
    public static final StreamCodec<RegistryFriendlyByteBuf,ArenaChasePayload> STREAM_CODEC = StreamCodec.of((b,v)->{
        int start=b.writerIndex(); b.writeVarInt(v.sid); b.writeVarInt(v.seq); b.writeVarInt(v.round);
        b.writeVarLong(v.actionId); b.writeVarLong(v.chainId); b.writeVarLong(v.entryId);
        b.writeUUID(v.battleId); b.writeUUID(v.holderId); b.writeUUID(v.targetId); b.writeUUID(v.ownerId);
        b.writeUUID(v.sourceEpoch); b.writeVarLong(v.sourceGeneration); b.writeVarInt(v.kind.ordinal());
        switch(v.kind) {
            case PLAN -> { Plan p=v.plan; ArenaCombatCodecs.writeActor(b,p.actor); ArenaCombatCodecs.writeAttack(b,p.attack);
                b.writeVarLong(p.sourceOrder); b.writeVarInt(p.ordinal); b.writeVarInt(p.candidateCount);
                b.writeVarLong(p.serverTick); b.writeVarLong(p.enterTick); b.writeVarLong(p.attackTick); b.writeVarLong(p.hitTick); b.writeVarLong(p.endTick);
                b.writeBoolean(p.zeroAllDefense); b.writeBoolean(p.firstBonusCandidate); }
            case RESULT -> { Result r=v.result; b.writeVarLong(r.serverTick); b.writeVarLong(r.endTick); b.writeDouble(r.ownerCurrentAttack);
                b.writeVarInt(r.foxfireBefore); b.writeBoolean(r.foxfireSpent); ArenaCombatCodecs.writeDamage(b,r.formula);
                b.writeVarInt(r.committedDamage); b.writeVarInt(r.actualDamage); b.writeVarInt(r.targetPanelHp); b.writeVarInt(r.targetPanelMax);
                b.writeFloat(r.targetHealth); b.writeFloat(r.targetAbsorption); b.writeBoolean(r.dead); b.writeBoolean(r.firstBonusConsumed); }
            case CANCEL -> { Cancel c=v.cancel; b.writeVarInt(c.scope.ordinal()); b.writeVarInt(c.reason.ordinal());
                b.writeVarLong(c.serverTick); b.writeVarLong(c.presentationEndTick); }
        }
        ArenaCombatCodecs.checkBudget(b,start);
    },b->{
        int sid=b.readVarInt(),seq=b.readVarInt(),round=b.readVarInt(); long action=b.readVarLong(),chain=b.readVarLong(),entry=b.readVarLong();
        UUID battle=b.readUUID(),holder=b.readUUID(),target=b.readUUID(),owner=b.readUUID(),epoch=b.readUUID(); long gen=b.readVarLong();
        Kind k=ArenaCombatCodecs.readEnum(b,Kind.values()); Plan p=null; Result r=null; Cancel c=null;
        switch(k) {
            case PLAN -> p=new Plan(ArenaCombatCodecs.readActor(b),ArenaCombatCodecs.readAttack(b),b.readVarLong(),b.readVarInt(),b.readVarInt(),
                    b.readVarLong(),b.readVarLong(),b.readVarLong(),b.readVarLong(),b.readVarLong(),b.readBoolean(),b.readBoolean());
            case RESULT -> r=new Result(b.readVarLong(),b.readVarLong(),b.readDouble(),b.readVarInt(),b.readBoolean(),ArenaCombatCodecs.readDamage(b),
                    b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readFloat(),b.readFloat(),b.readBoolean(),b.readBoolean());
            case CANCEL -> c=new Cancel(ArenaCombatCodecs.readEnum(b,Scope.values()),ArenaCombatCodecs.readEnum(b,Reason.values()),b.readVarLong(),b.readVarLong());
        }
        return new ArenaChasePayload(sid,seq,round,action,chain,entry,battle,holder,target,owner,epoch,gen,k,p,r,c);
    });
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
