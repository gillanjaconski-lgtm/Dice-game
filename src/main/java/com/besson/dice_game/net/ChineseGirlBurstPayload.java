package com.besson.dice_game.net;

import java.util.UUID;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Server-to-client visual timeline for the Chinese Girl delayed burst. */
public record ChineseGirlBurstPayload(
        UUID token,
        UUID owner,
        ResourceLocation dimension,
        double x,
        double y,
        double z,
        long startGameTick,
        int action) implements CustomPacketPayload {

    public static final int ACTION_START = 0;
    public static final int ACTION_CANCEL = 1;

    public static final Type<ChineseGirlBurstPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "chinese_girl_burst"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ChineseGirlBurstPayload> STREAM_CODEC =
            StreamCodec.of((buffer, payload) -> {
                buffer.writeUUID(payload.token());
                buffer.writeUUID(payload.owner());
                buffer.writeResourceLocation(payload.dimension());
                buffer.writeDouble(payload.x());
                buffer.writeDouble(payload.y());
                buffer.writeDouble(payload.z());
                buffer.writeVarLong(payload.startGameTick());
                buffer.writeVarInt(payload.action());
            }, buffer -> new ChineseGirlBurstPayload(
                    buffer.readUUID(),
                    buffer.readUUID(),
                    buffer.readResourceLocation(),
                    buffer.readDouble(),
                    buffer.readDouble(),
                    buffer.readDouble(),
                    buffer.readVarLong(),
                    buffer.readVarInt()));

    public ChineseGirlBurstPayload {
        if (token == null || owner == null || dimension == null) {
            throw new IllegalArgumentException("Chinese Girl burst payload requires token, owner and dimension");
        }
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("Chinese Girl burst coordinates must be finite");
        }
        if (action != ACTION_START && action != ACTION_CANCEL) {
            throw new IllegalArgumentException("Unknown Chinese Girl burst action: " + action);
        }
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
