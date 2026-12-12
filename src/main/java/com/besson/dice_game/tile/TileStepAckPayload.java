package com.besson.dice_game.tile;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 → 服务端：某个地块动画播完了，可以结算/推进。
 *
 * @param stepId 回执针对的步号（服务端下发 {@code TileResultPayload.stepId} 的原值）
 *
 * <p>必须带步号：空包时代一个回执会同时推进「骰点批次」和「岔路序列」两条链，
 * 也无法拒绝重发/伪造的回执。</p>
 */
public record TileStepAckPayload(long stepId) implements CustomPacketPayload {

    public static final Type<TileStepAckPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "tile_step_ack"));

    public static final StreamCodec<RegistryFriendlyByteBuf, TileStepAckPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_LONG, TileStepAckPayload::stepId,
                    TileStepAckPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
