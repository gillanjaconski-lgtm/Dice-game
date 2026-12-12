package com.besson.dice_game.net;
import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.battle.BattleRules;
import com.besson.dice_game.combat.AttackSnapshot;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
public record ArenaPanelPayload(int sid, int seq, int atk, int atkDef, int defAtk, int defDef, int round, long actionId, int rawBaseAttack, int rawDefenderAttack, byte atkChipAnimMode, byte defChipAnimMode) implements CustomPacketPayload {

public static final Type<ArenaPanelPayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID,"arena_panel"));
public static final StreamCodec<RegistryFriendlyByteBuf,ArenaPanelPayload> STREAM_CODEC=StreamCodec.of((b,v)->{int start=b.writerIndex();
b.writeVarInt(v.sid);
b.writeVarInt(v.seq);
b.writeVarInt(v.atk);
b.writeVarInt(v.atkDef);
b.writeVarInt(v.defAtk);
b.writeVarInt(v.defDef);
b.writeVarInt(v.round);
b.writeVarLong(v.actionId);
b.writeVarInt(v.rawBaseAttack);
b.writeVarInt(v.rawDefenderAttack);
b.writeByte(v.atkChipAnimMode);
b.writeByte(v.defChipAnimMode);
ArenaCombatCodecs.checkBudget(b,start);
},b->new ArenaPanelPayload(b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarLong(),b.readVarInt(),b.readVarInt(),b.readByte(),b.readByte()));
@Override public Type<? extends CustomPacketPayload> type(){return TYPE;}
}
