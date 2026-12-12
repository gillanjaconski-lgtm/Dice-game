package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 服务端 -&gt; 客户端：打开抽奖格（只带余额，价格客户端从配置读不到就显示服务端给的）。 */
public record LotteryOpenPayload(int coins, int priceOne, int priceTen) implements CustomPacketPayload {

    public static final Type<LotteryOpenPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "lottery_open"));

    public static final StreamCodec<RegistryFriendlyByteBuf, LotteryOpenPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, LotteryOpenPayload::coins,
                    ByteBufCodecs.VAR_INT, LotteryOpenPayload::priceOne,
                    ByteBufCodecs.VAR_INT, LotteryOpenPayload::priceTen,
                    LotteryOpenPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
