package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * C2S：问一次「这个目标现在能不能打」。
 *
 * <p>客户端准星换到新目标、或 HUD 需要刷新时发一次；服务端回
 * {@link ArenaTargetStatePayload}。不带任何参数修改权限，纯只读查询。</p>
 *
 * @param targetId 目标实体 id
 */
public record ArenaStateRequestPayload(int targetId) implements CustomPacketPayload {

    public static final Type<ArenaStateRequestPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "arena_state_request"));

    public static final StreamCodec<ByteBuf, ArenaStateRequestPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, ArenaStateRequestPayload::targetId,
                    ArenaStateRequestPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
