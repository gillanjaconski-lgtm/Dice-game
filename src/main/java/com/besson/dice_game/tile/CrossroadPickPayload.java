package com.besson.dice_game.tile;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 客户端 → 服务端：玩家选中的岔路选项下标。 */
public record CrossroadPickPayload(int index) implements CustomPacketPayload {

    public static final Type<CrossroadPickPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "crossroad_pick"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CrossroadPickPayload> STREAM_CODEC =
            StreamCodec.composite(ByteBufCodecs.VAR_INT, CrossroadPickPayload::index,
                    CrossroadPickPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
