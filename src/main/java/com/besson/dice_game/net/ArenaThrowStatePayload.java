package com.besson.dice_game.net;
import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.battle.BattleRules;
import com.besson.dice_game.combat.AttackSnapshot;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
public record ArenaThrowStatePayload(int sid, int round, long actionId, long requestSeq, int stage) implements CustomPacketPayload {

public static final Type<ArenaThrowStatePayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID,"arena_throw_state"));
public static final StreamCodec<RegistryFriendlyByteBuf,ArenaThrowStatePayload> STREAM_CODEC=StreamCodec.of((b,v)->{int start=b.writerIndex();
b.writeVarInt(v.sid);
b.writeVarInt(v.round);
b.writeVarLong(v.actionId);
b.writeVarLong(v.requestSeq);
b.writeVarInt(v.stage);
ArenaCombatCodecs.checkBudget(b,start);
},b->new ArenaThrowStatePayload(b.readVarInt(),b.readVarInt(),b.readVarLong(),b.readVarLong(),b.readVarInt()));
@Override public Type<? extends CustomPacketPayload> type(){return TYPE;}
}
