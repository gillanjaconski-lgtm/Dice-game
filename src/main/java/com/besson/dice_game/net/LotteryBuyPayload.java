package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 客户端 -&gt; 服务端：抽奖格购买（{@code count} = 1 或 10）。 */
public record LotteryBuyPayload(int count) implements CustomPacketPayload {

    public static final Type<LotteryBuyPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "lottery_buy"));

    public static final StreamCodec<RegistryFriendlyByteBuf, LotteryBuyPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, LotteryBuyPayload::count,
                    LotteryBuyPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
