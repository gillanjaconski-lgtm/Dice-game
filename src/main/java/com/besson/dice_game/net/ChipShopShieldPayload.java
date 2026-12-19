package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 客户端 -&gt; 服务端：屏蔽 / 取消屏蔽某个体系（{@code ordinal} 对应 {@code ChipSystem}）。 */
public record ChipShopShieldPayload(long sessionId, int revision, int ordinal)
        implements CustomPacketPayload {

    public static final Type<ChipShopShieldPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "chip_shop_shield"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ChipShopShieldPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_LONG, ChipShopShieldPayload::sessionId,
                    ByteBufCodecs.VAR_INT, ChipShopShieldPayload::revision,
                    ByteBufCodecs.VAR_INT, ChipShopShieldPayload::ordinal,
                    ChipShopShieldPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
