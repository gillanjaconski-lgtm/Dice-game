package com.besson.dice_game.net;
import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.battle.BattleRules;
import com.besson.dice_game.combat.AttackSnapshot;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
public record ArenaKoiStatePayload(int sid, int seq, int bakkaiMode, boolean caQueued, String caAnimId, float caFlowSeconds, boolean bakkaiUsed, int round, long actionId) implements CustomPacketPayload {

public static final Type<ArenaKoiStatePayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID,"arena_koi_state"));
public static final StreamCodec<RegistryFriendlyByteBuf,ArenaKoiStatePayload> STREAM_CODEC=StreamCodec.of((b,v)->{int start=b.writerIndex();
b.writeVarInt(v.sid);
b.writeVarInt(v.seq);
b.writeVarInt(v.bakkaiMode);
b.writeBoolean(v.caQueued);
b.writeUtf(v.caAnimId,2048);
b.writeFloat(v.caFlowSeconds);
b.writeBoolean(v.bakkaiUsed);
b.writeVarInt(v.round);
b.writeVarLong(v.actionId);
ArenaCombatCodecs.checkBudget(b,start);
},b->new ArenaKoiStatePayload(b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readBoolean(),b.readUtf(2048),b.readFloat(),b.readBoolean(),b.readVarInt(),b.readVarLong()));
@Override public Type<? extends CustomPacketPayload> type(){return TYPE;}
}
