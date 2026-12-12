package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 -&gt; 服务端：确认出牌（只带会话号，不带任何数值）。
 *
 * <p>服务端只接受一次；重复发送会被忽略（否则可以刷骰子）。</p>
 */
public record ArenaConfirmPayload(int sid) implements CustomPacketPayload {

    public static final Type<ArenaConfirmPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "arena_confirm"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ArenaConfirmPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, ArenaConfirmPayload::sid,
                    ArenaConfirmPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
