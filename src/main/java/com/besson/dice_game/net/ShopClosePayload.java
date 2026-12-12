package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 客户端 -&gt; 服务端：关闭商店（本次商店作废）。 */
public record ShopClosePayload() implements CustomPacketPayload {

    public static final Type<ShopClosePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "shop_close"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ShopClosePayload> STREAM_CODEC =
            StreamCodec.unit(new ShopClosePayload());

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
