package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 -&gt; 服务端：合成屋请求制作指定卡牌（协议 v56）。
 *
 * @param cardId 目标卡牌完整 ID（如 {@code "dice_game:attack_mid"}）
 */
public record CardCraftActionPayload(String cardId) implements CustomPacketPayload {

    public CardCraftActionPayload {
        cardId = cardId == null ? "" : cardId;
    }

    public static final Type<CardCraftActionPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "card_craft_action"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CardCraftActionPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.stringUtf8(ModPayloads.MAX_CARD_ID_LEN), CardCraftActionPayload::cardId,
                    CardCraftActionPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
