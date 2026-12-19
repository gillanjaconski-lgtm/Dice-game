package com.besson.dice_game.net;

import java.util.UUID;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端请求制作或关闭合成屋。制作序号在会话内从 1 递增，关闭无需等待制作结果。
 * 方块位置和维度只从服务端会话读取。
 */
public record CardCraftActionPayload(UUID sessionId, int requestId, boolean close, String cardId)
        implements CustomPacketPayload {

    public CardCraftActionPayload {
        cardId = cardId == null ? "" : cardId;
    }

    public static final Type<CardCraftActionPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "card_craft_action"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CardCraftActionPayload> STREAM_CODEC =
            StreamCodec.composite(
                    CardCraftOpenPayload.SESSION_CODEC, CardCraftActionPayload::sessionId,
                    ByteBufCodecs.VAR_INT, CardCraftActionPayload::requestId,
                    ByteBufCodecs.BOOL, CardCraftActionPayload::close,
                    ByteBufCodecs.stringUtf8(ModPayloads.MAX_CARD_ID_LEN), CardCraftActionPayload::cardId,
                    CardCraftActionPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
