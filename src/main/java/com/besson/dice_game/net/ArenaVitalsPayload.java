package com.besson.dice_game.net;
import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.battle.BattleRules;
import com.besson.dice_game.combat.AttackSnapshot;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
public record ArenaVitalsPayload(int sid, int seq, int round, int atkHp, int atkMaxHp, int defHp, int defMaxHp, int appliedDamage, boolean caKill, long actionId, int segment, UUID sourceId, UUID targetId) implements CustomPacketPayload {

public static final Type<ArenaVitalsPayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID,"arena_vitals"));
public static final StreamCodec<RegistryFriendlyByteBuf,ArenaVitalsPayload> STREAM_CODEC=StreamCodec.of((b,v)->{int start=b.writerIndex();
b.writeVarInt(v.sid);
b.writeVarInt(v.seq);
b.writeVarInt(v.round);
b.writeVarInt(v.atkHp);
b.writeVarInt(v.atkMaxHp);
b.writeVarInt(v.defHp);
b.writeVarInt(v.defMaxHp);
b.writeVarInt(v.appliedDamage);
b.writeBoolean(v.caKill);
b.writeVarLong(v.actionId);
b.writeVarInt(v.segment);
b.writeUUID(v.sourceId);
b.writeUUID(v.targetId);
ArenaCombatCodecs.checkBudget(b,start);
},b->new ArenaVitalsPayload(b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readBoolean(),b.readVarLong(),b.readVarInt(),b.readUUID(),b.readUUID()));
@Override public Type<? extends CustomPacketPayload> type(){return TYPE;}
}
