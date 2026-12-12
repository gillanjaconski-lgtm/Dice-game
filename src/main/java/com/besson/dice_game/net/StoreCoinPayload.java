package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 客户端 -&gt; 服务端：在转账界面将指定金额存入「银行卡」物品（需装备 gen_bank_card 筹码）。 */
public record StoreCoinPayload(int amount) implements CustomPacketPayload {

    public static final Type<StoreCoinPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "shop_store_coin"));

    public static final StreamCodec<RegistryFriendlyByteBuf, StoreCoinPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, StoreCoinPayload::amount,
                    StoreCoinPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
