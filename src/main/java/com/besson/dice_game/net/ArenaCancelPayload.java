package com.besson.dice_game.net;
import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.battle.BattleRules;
import com.besson.dice_game.combat.AttackSnapshot;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
public record ArenaCancelPayload(int sid, int round, long actionId, boolean finished) implements CustomPacketPayload {

public static final Type<ArenaCancelPayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID,"arena_cancel"));
public static final StreamCodec<RegistryFriendlyByteBuf,ArenaCancelPayload> STREAM_CODEC=StreamCodec.of((b,v)->{int start=b.writerIndex();
b.writeVarInt(v.sid);
b.writeVarInt(v.round);
b.writeVarLong(v.actionId);
b.writeBoolean(v.finished);
ArenaCombatCodecs.checkBudget(b,start);
},b->new ArenaCancelPayload(b.readVarInt(),b.readVarInt(),b.readVarLong(),b.readBoolean()));
@Override public Type<? extends CustomPacketPayload> type(){return TYPE;}
}
