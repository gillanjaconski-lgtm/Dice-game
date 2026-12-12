package com.besson.dice_game.net;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 服务端 -> 客户端：带权威报价和唯一会话 ID 的商店快照。 */
public record ShopOpenPayload(UUID sessionId, List<Quote> quotes, int coins, boolean sale)
        implements CustomPacketPayload {

    /** 一个货架槽的完整服务端报价。id 总是 namespace:path。 */
    public record Quote(String id, int count, int price, boolean sold) {
        public static final StreamCodec<RegistryFriendlyByteBuf, Quote> STREAM_CODEC =
                StreamCodec.composite(
                        ByteBufCodecs.STRING_UTF8, Quote::id,
                        ByteBufCodecs.VAR_INT, Quote::count,
                        ByteBufCodecs.VAR_INT, Quote::price,
                        ByteBufCodecs.BOOL, Quote::sold,
                        Quote::new);
    }

    private static final StreamCodec<RegistryFriendlyByteBuf, UUID> UUID_CODEC =
            StreamCodec.of((buffer, id) -> buffer.writeUUID(id), buffer -> buffer.readUUID());

    private static final StreamCodec<RegistryFriendlyByteBuf, List<Quote>> QUOTES_CODEC =
            ByteBufCodecs.collection(ArrayList::new, Quote.STREAM_CODEC);

    public static final Type<ShopOpenPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "shop_open"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ShopOpenPayload> STREAM_CODEC =
            StreamCodec.composite(
                    UUID_CODEC, ShopOpenPayload::sessionId,
                    QUOTES_CODEC, ShopOpenPayload::quotes,
                    ByteBufCodecs.VAR_INT, ShopOpenPayload::coins,
                    ByteBufCodecs.BOOL, ShopOpenPayload::sale,
                    ShopOpenPayload::new);

    public ShopOpenPayload {
        quotes = List.copyOf(quotes);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
