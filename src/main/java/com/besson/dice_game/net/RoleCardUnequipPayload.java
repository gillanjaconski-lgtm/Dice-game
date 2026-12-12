package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 客户端 -&gt; 服务端：在角色属性页点「取下」，请求卸下已装备的技能卡（§135）。 */
public record RoleCardUnequipPayload() implements CustomPacketPayload {

    public static final Type<RoleCardUnequipPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "role_card_unequip"));

    public static final StreamCodec<RegistryFriendlyByteBuf, RoleCardUnequipPayload> STREAM_CODEC =
            StreamCodec.unit(new RoleCardUnequipPayload());

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
