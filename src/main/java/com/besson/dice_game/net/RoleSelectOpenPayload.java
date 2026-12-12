package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 -&gt; 客户端：打开「自选卡」界面（列出全部可选技能卡）。
 *
 * @param count 可选技能卡张数（role_01 ~ role_count）
 */
public record RoleSelectOpenPayload(int count) implements CustomPacketPayload {

    public static final Type<RoleSelectOpenPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "role_select_open"));

    public static final StreamCodec<RegistryFriendlyByteBuf, RoleSelectOpenPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, RoleSelectOpenPayload::count,
                    RoleSelectOpenPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
