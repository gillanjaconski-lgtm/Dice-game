package com.besson.dice_game.net;
import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.battle.BattleRules;
import com.besson.dice_game.combat.AttackSnapshot;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
public record ArenaRoundFlowPayload(int sid, int seq, int round, long actionId, long chainId, Phase phase, int segment, long serverTick, long startTick, long hitTick, long segmentEndTick, long finalPresentationEndTick) implements CustomPacketPayload {
public enum Phase { MAIN, COUNTER, CA, WAIT_PURSUIT, PURSUIT, ROUND_COMPLETE, EXIT_READY }
public static final Type<ArenaRoundFlowPayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID,"arena_round_flow"));
public static final StreamCodec<RegistryFriendlyByteBuf,ArenaRoundFlowPayload> STREAM_CODEC=StreamCodec.of((b,v)->{int start=b.writerIndex();
b.writeVarInt(v.sid);
b.writeVarInt(v.seq);
b.writeVarInt(v.round);
b.writeVarLong(v.actionId);
b.writeVarLong(v.chainId);
b.writeVarInt(v.phase.ordinal());
b.writeVarInt(v.segment);
b.writeVarLong(v.serverTick);
b.writeVarLong(v.startTick);
b.writeVarLong(v.hitTick);
b.writeVarLong(v.segmentEndTick);
b.writeVarLong(v.finalPresentationEndTick);
ArenaCombatCodecs.checkBudget(b,start);
},b->new ArenaRoundFlowPayload(b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarLong(),b.readVarLong(),ArenaCombatCodecs.readEnum(b,Phase.values()),b.readVarInt(),b.readVarLong(),b.readVarLong(),b.readVarLong(),b.readVarLong(),b.readVarLong()));
@Override public Type<? extends CustomPacketPayload> type(){return TYPE;}
}
