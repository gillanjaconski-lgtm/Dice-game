package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 -> 客户端：转账界面要显示的「金币」列（§135）。
 *
 * <p>只有装备了技能卡「商人」时才下发；内容格式 {@code 玩家名:金币|玩家名:金币}。
 * 客户端拿不到别人的钱包，所以必须由服务端在打开转账界面时补一份。</p>
 */
public record TransferInfoPayload(String lines) implements CustomPacketPayload {

    public static final Type<TransferInfoPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "transfer_info"));

    public static final StreamCodec<RegistryFriendlyByteBuf, TransferInfoPayload> STREAM_CODEC =
            StreamCodec.composite(ByteBufCodecs.stringUtf8(4096), TransferInfoPayload::lines,
                    TransferInfoPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
