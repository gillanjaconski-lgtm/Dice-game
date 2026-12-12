package com.besson.dice_game.net;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 问号格触发事件时的「大事件播报」：客户端从屏幕中间弹出一张事件卡，
 * 先快速放大、停住、再缩小消失，屏幕下方显示事件名，聊天栏另外播报触发者。
 *
 * @param iconId 事件贴图 id（= {@code TileEvents.Type.name().toLowerCase()}，对应
 *               {@code textures/item/event/<iconId>.png}）
 * @param label  事件名（如「雷暴将至」）
 * @param desc   一句话说明
 * @param actor  触发者显示名（空串 = 不显示）
 */
public record TileEventBannerPayload(String iconId, String label, String desc, String actor)
        implements CustomPacketPayload {

    public static final Type<TileEventBannerPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("dice_game", "tile_event_banner"));

    public static final StreamCodec<RegistryFriendlyByteBuf, TileEventBannerPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.STRING_UTF8, TileEventBannerPayload::iconId,
                    ByteBufCodecs.STRING_UTF8, TileEventBannerPayload::label,
                    ByteBufCodecs.STRING_UTF8, TileEventBannerPayload::desc,
                    ByteBufCodecs.STRING_UTF8, TileEventBannerPayload::actor,
                    TileEventBannerPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
