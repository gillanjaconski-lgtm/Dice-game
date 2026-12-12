package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 -&gt; 客户端：双方战斗牌的浮动点数区间（标示牌显示用，非最终值）。
 *
 * <p>v2：带 sid/seq，客户端可丢弃旧会话或过期的包。</p>
 */
public record ArenaCardsPayload(int sid, int seq, int atkMin, int atkMax, int defMin, int defMax)
        implements CustomPacketPayload {

    public static final Type<ArenaCardsPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "arena_cards"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ArenaCardsPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, ArenaCardsPayload::sid,
                    ByteBufCodecs.VAR_INT, ArenaCardsPayload::seq,
                    ByteBufCodecs.VAR_INT, ArenaCardsPayload::atkMin,
                    ByteBufCodecs.VAR_INT, ArenaCardsPayload::atkMax,
                    ByteBufCodecs.VAR_INT, ArenaCardsPayload::defMin,
                    ByteBufCodecs.VAR_INT, ArenaCardsPayload::defMax,
                    ArenaCardsPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
