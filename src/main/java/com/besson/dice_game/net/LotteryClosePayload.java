package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 客户端 -&gt; 服务端：关闭抽奖格（会话作废）。 */
public record LotteryClosePayload() implements CustomPacketPayload {

    public static final Type<LotteryClosePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "lottery_close"));

    public static final StreamCodec<RegistryFriendlyByteBuf, LotteryClosePayload> STREAM_CODEC =
            StreamCodec.unit(new LotteryClosePayload());

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
