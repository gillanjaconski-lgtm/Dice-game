package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 服务端权威星币余额与真实变化；snapshot 包仅校准余额，不产生提示。 */
public record CoinStatePayload(int balance, long delta, boolean snapshot) implements CustomPacketPayload {

    public static final Type<CoinStatePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "coin_state"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CoinStatePayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, CoinStatePayload::balance,
                    ByteBufCodecs.VAR_LONG, CoinStatePayload::delta,
                    ByteBufCodecs.BOOL, CoinStatePayload::snapshot,
                    CoinStatePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
