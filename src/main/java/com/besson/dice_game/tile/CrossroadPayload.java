package com.besson.dice_game.tile;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 → 客户端：岔路选项。
 *
 * <p>数据格式：多个选项用 {@code |} 分隔，单个选项内的多个地块用 {@code ,} 分隔，
 * 元素是 {@link TileEffect#id()} 的<b>稳定字符串</b>（如 {@code "shop,chip"}），
 * 编码/解码见 {@link CrossroadSession#encode} / {@link CrossroadSession#decode}。</p>
 *
 * <p><b>2026-11-17 P0-1 协议变更</b>：旧格式是枚举 {@code ordinal} 序号（如 {@code "2,11"}）。
 * 本字段是 {@code String}，所以包结构与 codec 未变，只是内容语义从「声明下标」变成「稳定 id」。</p>
 */
public record CrossroadPayload(String data) implements CustomPacketPayload {

    public static final Type<CrossroadPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "crossroad"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CrossroadPayload> STREAM_CODEC =
            StreamCodec.composite(ByteBufCodecs.STRING_UTF8, CrossroadPayload::data,
                    CrossroadPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
