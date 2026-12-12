package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 客户端 -&gt; 服务端：转账（目标玩家名 + 金额，手续费服务端算）。 */
public record TransferPayload(String target, int amount) implements CustomPacketPayload {

    public static final Type<TransferPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "shop_transfer"));

    public static final StreamCodec<RegistryFriendlyByteBuf, TransferPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.stringUtf8(32), TransferPayload::target,
                    ByteBufCodecs.VAR_INT, TransferPayload::amount,
                    TransferPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
