package com.besson.dice_game.net;
import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.battle.BattleRules;
import com.besson.dice_game.combat.AttackSnapshot;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
public record ArenaAnimStartPayload(int sid, int round, long actionId, int segment) implements CustomPacketPayload {
public static final int MAIN=0, COUNTER_BAKKAI=1, CA=2;
public static final Type<ArenaAnimStartPayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID,"arena_anim_start"));
public static final StreamCodec<RegistryFriendlyByteBuf,ArenaAnimStartPayload> STREAM_CODEC=StreamCodec.of((b,v)->{int start=b.writerIndex();
b.writeVarInt(v.sid);
b.writeVarInt(v.round);
b.writeVarLong(v.actionId);
b.writeVarInt(v.segment);
ArenaCombatCodecs.checkBudget(b,start);
},b->new ArenaAnimStartPayload(b.readVarInt(),b.readVarInt(),b.readVarLong(),b.readVarInt()));
@Override public Type<? extends CustomPacketPayload> type(){return TYPE;}
}
