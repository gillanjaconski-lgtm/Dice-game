package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * 单条筹码的冷却同步（服务端 → 客户端）。
 *
 * <p>只在「冷却开始 / 冷却清除」时发一次，客户端自己按毫秒倒计时，
 * 不产生每 tick 的网络流量。</p>
 */
public record ChipCooldownPayload(String chipId, int remainTicks) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<ChipCooldownPayload> TYPE =
            new CustomPacketPayload.Type<>(net.minecraft.resources.ResourceLocation
                    .fromNamespaceAndPath(DiceGameMod.MOD_ID, "chip_cooldown"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ChipCooldownPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.STRING_UTF8, ChipCooldownPayload::chipId,
                    ByteBufCodecs.VAR_INT, ChipCooldownPayload::remainTicks,
                    ChipCooldownPayload::new);

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
