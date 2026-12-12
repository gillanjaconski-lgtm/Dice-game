package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 → 客户端：在某个玩家屏幕上「重播」一张效果牌的使用动画。
 *
 * <p>用途（企划要求）：对<b>别的玩家</b>施加的效果，要在被施加者的界面里也播一次，
 * 让被施加效果的玩家看得见是谁用了什么牌。播放位置由客户端生产动画的固定布局决定，
 * 不依赖开发布局文件或编辑快捷键。</p>
 *
 * @param cardId 卡牌 id（对应 {@code DiceGameMod.CARDS} 的键）
 */
public record CardFxPayload(String cardId) implements CustomPacketPayload {

    public static final Type<CardFxPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "card_fx"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CardFxPayload> STREAM_CODEC =
            StreamCodec.composite(ByteBufCodecs.STRING_UTF8, CardFxPayload::cardId, CardFxPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
