package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 -&gt; 客户端：打开角色属性页（§136）。
 *
 * @param pending 右键的那张技能卡编号（1~30，0 = 只是打开界面）；界面据它决定
 *                「装备」按钮是否可点
 * @param level     预览那张卡的等级（§140：没装备时也能看到并升级）
 * @param potential 预览那张卡是否已潜能突破
 */
public record RoleScreenOpenPayload(int pending, int level, int potential) implements CustomPacketPayload {

    public static final Type<RoleScreenOpenPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "role_screen_open"));

    public static final StreamCodec<RegistryFriendlyByteBuf, RoleScreenOpenPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, RoleScreenOpenPayload::pending,
                    ByteBufCodecs.VAR_INT, RoleScreenOpenPayload::level,
                    ByteBufCodecs.VAR_INT, RoleScreenOpenPayload::potential,
                    RoleScreenOpenPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
