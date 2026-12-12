package com.besson.dice_game.net;
import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.battle.BattleRules;
import com.besson.dice_game.combat.AttackSnapshot;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
public record ArenaRoundPayload(int sid, int round, long actionId) implements CustomPacketPayload {

public static final Type<ArenaRoundPayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID,"arena_round"));
public static final StreamCodec<RegistryFriendlyByteBuf,ArenaRoundPayload> STREAM_CODEC=StreamCodec.of((b,v)->{int start=b.writerIndex();
b.writeVarInt(v.sid);
b.writeVarInt(v.round);
b.writeVarLong(v.actionId);
ArenaCombatCodecs.checkBudget(b,start);
},b->new ArenaRoundPayload(b.readVarInt(),b.readVarInt(),b.readVarLong()));
@Override public Type<? extends CustomPacketPayload> type(){return TYPE;}
}
