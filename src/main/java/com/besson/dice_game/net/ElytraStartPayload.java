package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 -&gt; 服务端：请求起滑翔（协议 v27 新增）。
 *
 * <p>对应筹码 {@code block_elytra}（幻想鞘翅）。和 {@link AirJumpPayload} 一样只发意图，
 * 装没装筹码、在不在空中、方块值够不够、有没有在决斗，全部由服务端
 * {@code ChipElytra#begin} 判。</p>
 */
public record ElytraStartPayload() implements CustomPacketPayload {

    public static final ElytraStartPayload INSTANCE = new ElytraStartPayload();

    public static final Type<ElytraStartPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "elytra_start"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ElytraStartPayload> STREAM_CODEC =
            StreamCodec.unit(INSTANCE);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
