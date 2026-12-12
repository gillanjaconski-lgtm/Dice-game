package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 双方出牌点数（能量）同步。
 *
 * <p>攻方与守方各自的「已用 / 上限」都发下来：自己一侧显示格子与数字，
 * 对手一侧只按比例画条（互相看不到对方的具体点数）。</p>
 *
 * <p>协议 v42：加 {@code sid}+{@code seq}，与其它会话包同一校验路径
 * （客户端 {@code accept()} 丢弃非本场/过期包）。</p>
 */
public record ArenaEnergyPayload(int sid, int seq,
                                 int atkUsed, int atkMax, int defUsed, int defMax)
        implements CustomPacketPayload {

    public static final Type<ArenaEnergyPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "arena_energy"));

    public static final StreamCodec<FriendlyByteBuf, ArenaEnergyPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buf, p) -> {
                        buf.writeVarInt(p.sid());
                        buf.writeVarInt(p.seq());
                        buf.writeVarInt(Math.max(0, p.atkUsed()));
                        buf.writeVarInt(Math.max(0, p.atkMax()));
                        buf.writeVarInt(Math.max(0, p.defUsed()));
                        buf.writeVarInt(Math.max(0, p.defMax()));
                    },
                    buf -> new ArenaEnergyPayload(buf.readVarInt(), buf.readVarInt(),
                            buf.readVarInt(), buf.readVarInt(),
                            buf.readVarInt(), buf.readVarInt()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
