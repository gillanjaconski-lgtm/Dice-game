package com.besson.dice_game.net;

import java.util.UUID;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 客户端 -> 服务端：购买请求只提交服务端会话 ID 与货架槽位。 */
public record ShopBuyPayload(UUID sessionId, int slot) implements CustomPacketPayload {

    private static final StreamCodec<RegistryFriendlyByteBuf, UUID> UUID_CODEC =
            StreamCodec.of((buffer, id) -> buffer.writeUUID(id), buffer -> buffer.readUUID());

    public static final Type<ShopBuyPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "shop_buy"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ShopBuyPayload> STREAM_CODEC =
            StreamCodec.composite(
                    UUID_CODEC, ShopBuyPayload::sessionId,
                    ByteBufCodecs.VAR_INT, ShopBuyPayload::slot,
                    ShopBuyPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
