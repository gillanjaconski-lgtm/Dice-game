package com.besson.dice_game.net;
import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.battle.BattleRules;
import com.besson.dice_game.combat.AttackSnapshot;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
public record ArenaThrowAckPayload(int sid, int seq, int round, long actionId, long requestSeq, boolean accepted, int actualStage, int koiBakkaiMode) implements CustomPacketPayload {

public static final Type<ArenaThrowAckPayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID,"arena_throw_ack"));
public static final StreamCodec<RegistryFriendlyByteBuf,ArenaThrowAckPayload> STREAM_CODEC=StreamCodec.of((b,v)->{int start=b.writerIndex();
b.writeVarInt(v.sid);
b.writeVarInt(v.seq);
b.writeVarInt(v.round);
b.writeVarLong(v.actionId);
b.writeVarLong(v.requestSeq);
b.writeBoolean(v.accepted);
b.writeVarInt(v.actualStage);
b.writeVarInt(v.koiBakkaiMode);
ArenaCombatCodecs.checkBudget(b,start);
},b->new ArenaThrowAckPayload(b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarLong(),b.readVarLong(),b.readBoolean(),b.readVarInt(),b.readVarInt()));
@Override public Type<? extends CustomPacketPayload> type(){return TYPE;}
}
