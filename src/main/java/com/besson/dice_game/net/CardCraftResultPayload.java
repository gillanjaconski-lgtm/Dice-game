package com.besson.dice_game.net;

import java.util.UUID;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端回传本次请求的结果，提示与物品名均在客户端翻译。
 * 会话失效时不读取或更新余额，客户端忽略占位的 newCoins。
 */
public record CardCraftResultPayload(UUID sessionId, int requestId, boolean ok, boolean sessionValid,
                                     Component message, int newCoins) implements CustomPacketPayload {

    public static final Type<CardCraftResultPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "card_craft_result"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CardCraftResultPayload> STREAM_CODEC =
            StreamCodec.composite(
                    CardCraftOpenPayload.SESSION_CODEC, CardCraftResultPayload::sessionId,
                    ByteBufCodecs.VAR_INT, CardCraftResultPayload::requestId,
                    ByteBufCodecs.BOOL, CardCraftResultPayload::ok,
                    ByteBufCodecs.BOOL, CardCraftResultPayload::sessionValid,
                    ComponentSerialization.STREAM_CODEC, CardCraftResultPayload::message,
                    ByteBufCodecs.VAR_INT, CardCraftResultPayload::newCoins,
                    CardCraftResultPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
