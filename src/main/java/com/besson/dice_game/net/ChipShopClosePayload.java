package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 -> 服务端：关掉筹码商店界面（作废本次会话）。
 *
 * <p>§91：之前只有卡牌商店会发关闭包，筹码商店关掉界面后服务端会话要等 45 秒自然过期。
 * 而地块逐格结算会「等玩家关掉界面」，于是这一格之后的整条地块链都被卡住 ——
 * 表现就是「骰完之后什么都不触发，过一会儿才一次性触发」。</p>
 */
public record ChipShopClosePayload(long sessionId) implements CustomPacketPayload {

    public static final Type<ChipShopClosePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "chip_shop_close"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ChipShopClosePayload> STREAM_CODEC =
            StreamCodec.composite(ByteBufCodecs.VAR_LONG, ChipShopClosePayload::sessionId,
                    ChipShopClosePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
