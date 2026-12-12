package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 -&gt; 服务端：打出一张牌（会话号 + 卡牌 id）。
 *
 * <p>只携带「意图」：类型、点数、背包实有全部由服务端校验后决定是否真的扣掉。</p>
 */
public record ArenaPlayCardPayload(int sid, String cardId) implements CustomPacketPayload {

    public static final Type<ArenaPlayCardPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "arena_play_card"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ArenaPlayCardPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, ArenaPlayCardPayload::sid,
                    ByteBufCodecs.stringUtf8(ModPayloads.MAX_CARD_ID_LEN), ArenaPlayCardPayload::cardId,
                    ArenaPlayCardPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
