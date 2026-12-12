package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 -> 服务端：请求转账界面的附加信息（§135，当前只有「商人」技能卡才需要金币列）。
 *
 * <p>打开转账界面时发一次；服务端回 {@link TransferInfoPayload}（没装商人就回空串）。</p>
 */
public record TransferInfoRequestPayload() implements CustomPacketPayload {

    public static final Type<TransferInfoRequestPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "transfer_info_request"));

    public static final StreamCodec<RegistryFriendlyByteBuf, TransferInfoRequestPayload> STREAM_CODEC =
            StreamCodec.unit(new TransferInfoRequestPayload());

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
