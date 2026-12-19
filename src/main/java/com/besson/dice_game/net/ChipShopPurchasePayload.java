package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 -&gt; 服务端：筹码商店「购买」（§134 改版）。
 *
 * <p>进店时货架是空的，点这个按钮才扣钱并生成三个筹码；之后界面进入「刷新 / 选择」阶段。</p>
 */
public record ChipShopPurchasePayload(long sessionId, int revision, int quotedPrice)
        implements CustomPacketPayload {

    public static final Type<ChipShopPurchasePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "chip_shop_purchase"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ChipShopPurchasePayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_LONG, ChipShopPurchasePayload::sessionId,
                    ByteBufCodecs.VAR_INT, ChipShopPurchasePayload::revision,
                    ByteBufCodecs.VAR_INT, ChipShopPurchasePayload::quotedPrice,
                    ChipShopPurchasePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
