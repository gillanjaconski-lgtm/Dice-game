package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 -&gt; 客户端：合成屋卡牌制作结果回包（协议 v57）。
 *
 * @param ok       是否制作成功
 * @param message  状态栏反馈消息
 * @param cardId   本次尝试制作的卡牌 ID
 * @param newCoins 操作后服务端权威金币余额
 */
public record CardCraftResultPayload(boolean ok, String message, String cardId, int newCoins)
        implements CustomPacketPayload {

    private static final int MAX_MESSAGE_LEN = 256;

    public CardCraftResultPayload {
        message = message == null ? "" : message;
        cardId = cardId == null ? "" : cardId;
    }

    public static final Type<CardCraftResultPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "card_craft_result"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CardCraftResultPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.BOOL, CardCraftResultPayload::ok,
                    ByteBufCodecs.stringUtf8(MAX_MESSAGE_LEN), CardCraftResultPayload::message,
                    ByteBufCodecs.stringUtf8(ModPayloads.MAX_CARD_ID_LEN), CardCraftResultPayload::cardId,
                    ByteBufCodecs.VAR_INT, CardCraftResultPayload::newCoins,
                    CardCraftResultPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
