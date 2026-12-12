package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 客户端 -&gt; 服务端：在角色属性页点「装备」，装备背包里编号为 index 的技能卡（§136）。 */
public record RoleCardEquipPayload(int index) implements CustomPacketPayload {

    public static final Type<RoleCardEquipPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "role_card_equip"));

    public static final StreamCodec<RegistryFriendlyByteBuf, RoleCardEquipPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, RoleCardEquipPayload::index,
                    RoleCardEquipPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
