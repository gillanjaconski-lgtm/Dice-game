package com.besson.dice_game.net;

import java.util.UUID;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 服务端打开合成屋，每次方块交互都会分配独立的会话 ID。 */
public record CardCraftOpenPayload(UUID sessionId, int coins) implements CustomPacketPayload {

    static final StreamCodec<RegistryFriendlyByteBuf, UUID> SESSION_CODEC =
            StreamCodec.of((buf, id) -> buf.writeUUID(id), buf -> buf.readUUID());

    public static final Type<CardCraftOpenPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "card_craft_open"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CardCraftOpenPayload> STREAM_CODEC =
            StreamCodec.composite(
                    SESSION_CODEC, CardCraftOpenPayload::sessionId,
                    ByteBufCodecs.VAR_INT, CardCraftOpenPayload::coins,
                    CardCraftOpenPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
