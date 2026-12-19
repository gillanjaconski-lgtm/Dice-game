package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 客户端 -&gt; 服务端：重抽筹码货架（§128）。 */
public record ChipShopRerollPayload(long sessionId, int revision, int quotedPrice)
        implements CustomPacketPayload {

    public static final Type<ChipShopRerollPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "chip_shop_reroll"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ChipShopRerollPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_LONG, ChipShopRerollPayload::sessionId,
                    ByteBufCodecs.VAR_INT, ChipShopRerollPayload::revision,
                    ByteBufCodecs.VAR_INT, ChipShopRerollPayload::quotedPrice,
                    ChipShopRerollPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
