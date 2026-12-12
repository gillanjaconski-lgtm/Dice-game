package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 -&gt; 客户端：关闭星斗场界面。
 *
 * <p>v2：带 sid，客户端只接受「当前会话」的关闭包，避免旧会话的迟到包误关新界面。</p>
 */
public record ArenaClosePayload(int sid, String reason) implements CustomPacketPayload {

    public static final Type<ArenaClosePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "arena_close"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ArenaClosePayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, ArenaClosePayload::sid,
                    ByteBufCodecs.STRING_UTF8, ArenaClosePayload::reason,
                    ArenaClosePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
