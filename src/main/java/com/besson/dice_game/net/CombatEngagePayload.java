package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 客户端 → 服务端：请求进入星斗场（enter=true）或放过目标（false）。 */
public record CombatEngagePayload(int targetId, boolean enter) implements CustomPacketPayload {

    public static final Type<CombatEngagePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "combat_engage"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CombatEngagePayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, CombatEngagePayload::targetId,
                    ByteBufCodecs.BOOL, CombatEngagePayload::enter,
                    CombatEngagePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
