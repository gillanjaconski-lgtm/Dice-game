package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 -&gt; 客户端：打开「合成屋」卡牌制作界面（协议 v56）。
 *
 * @param coins 当前玩家权威金币数
 */
public record CardCraftOpenPayload(int coins) implements CustomPacketPayload {

    public static final Type<CardCraftOpenPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "card_craft_open"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CardCraftOpenPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, CardCraftOpenPayload::coins,
                    CardCraftOpenPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
