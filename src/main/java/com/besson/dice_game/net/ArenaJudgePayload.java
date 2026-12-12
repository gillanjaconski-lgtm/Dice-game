package com.besson.dice_game.net;
import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.battle.BattleRules;
import com.besson.dice_game.combat.AttackSnapshot;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
public record ArenaJudgePayload(int sid, int seq, int defDice, boolean dodged, boolean dodgeFailed, int damage, String defRolls, boolean counterAvailable, int defHpAfter, float attackAnimDuration, String attackAnimId, int koiAttackMode, boolean attackRanged, int round, long actionId, UUID originalAttackerId, UUID originalDefenderId, BattleRules.DamageResult formula, BattleRules.DefenseBreakdown defense, AttackSnapshot originalAttack, UUID actorId, UUID targetId, int segment, ArenaActorSnapshot animationActor) implements CustomPacketPayload {

public static final Type<ArenaJudgePayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID,"arena_judge"));
public static final StreamCodec<RegistryFriendlyByteBuf,ArenaJudgePayload> STREAM_CODEC=StreamCodec.of((b,v)->{int start=b.writerIndex();
b.writeVarInt(v.sid);
b.writeVarInt(v.seq);
b.writeVarInt(v.defDice);
b.writeBoolean(v.dodged);
b.writeBoolean(v.dodgeFailed);
b.writeVarInt(v.damage);
b.writeUtf(v.defRolls,2048);
b.writeBoolean(v.counterAvailable);
b.writeVarInt(v.defHpAfter);
b.writeFloat(v.attackAnimDuration);
b.writeUtf(v.attackAnimId,2048);
b.writeVarInt(v.koiAttackMode);
b.writeBoolean(v.attackRanged);
b.writeVarInt(v.round);
b.writeVarLong(v.actionId);
b.writeUUID(v.originalAttackerId);
b.writeUUID(v.originalDefenderId);
b.writeBoolean(v.formula!=null); if(v.formula!=null) ArenaCombatCodecs.writeDamage(b,v.formula);
b.writeBoolean(v.defense!=null); if(v.defense!=null) ArenaCombatCodecs.writeDefense(b,v.defense);
b.writeBoolean(v.originalAttack!=null); if(v.originalAttack!=null) ArenaCombatCodecs.writeAttack(b,v.originalAttack);
b.writeUUID(v.actorId);
b.writeUUID(v.targetId);
b.writeVarInt(v.segment);
b.writeBoolean(v.animationActor!=null); if(v.animationActor!=null) ArenaCombatCodecs.writeActor(b,v.animationActor);
ArenaCombatCodecs.checkBudget(b,start);
},b->new ArenaJudgePayload(b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readBoolean(),b.readBoolean(),b.readVarInt(),b.readUtf(2048),b.readBoolean(),b.readVarInt(),b.readFloat(),b.readUtf(2048),b.readVarInt(),b.readBoolean(),b.readVarInt(),b.readVarLong(),b.readUUID(),b.readUUID(),b.readBoolean()?ArenaCombatCodecs.readDamage(b):null,b.readBoolean()?ArenaCombatCodecs.readDefense(b):null,b.readBoolean()?ArenaCombatCodecs.readAttack(b):null,b.readUUID(),b.readUUID(),b.readVarInt(),b.readBoolean()?ArenaCombatCodecs.readActor(b):null));
@Override public Type<? extends CustomPacketPayload> type(){return TYPE;}
}
