package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 客户端 -&gt; 服务端：确认当前货架上所选的槽位和筹码，实际发货以服务端为准。 */
public record ChipShopBuyPayload(long sessionId, int revision, int index, String chipId)
        implements CustomPacketPayload {

    public static final Type<ChipShopBuyPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "chip_shop_buy"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ChipShopBuyPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_LONG, ChipShopBuyPayload::sessionId,
                    ByteBufCodecs.VAR_INT, ChipShopBuyPayload::revision,
                    ByteBufCodecs.VAR_INT, ChipShopBuyPayload::index,
                    ByteBufCodecs.stringUtf8(48), ChipShopBuyPayload::chipId,
                    ChipShopBuyPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
