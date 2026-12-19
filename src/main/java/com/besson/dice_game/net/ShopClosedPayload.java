package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 -> 客户端：立刻关掉筹码商店界面。
 *
 * <p>§134 崩溃修复：之前服务端拿 {@link ChipShopClosePayload}（C2S）往客户端发，
 * 那个包只注册了 {@code playToServer}，编码时 NeoForge 拿不到 codec，
 * 直接抛 {@code EncoderException / ClassCastException ... DiscardedPayload}，
 * 整条连接被踢掉（日志里就是 {@code Failed to encode packet 'clientbound/minecraft:custom_payload'}）。</p>
 *
 * <p>现在拆成两个方向各一个包：C2S = 玩家主动关界面，S2C = 服务端确认关闭（选完筹码、会话过期）。</p>
 */
public record ShopClosedPayload(long sessionId) implements CustomPacketPayload {

    public static final Type<ShopClosedPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "shop_closed"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ShopClosedPayload> STREAM_CODEC =
            StreamCodec.composite(ByteBufCodecs.VAR_LONG, ShopClosedPayload::sessionId,
                    ShopClosedPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
