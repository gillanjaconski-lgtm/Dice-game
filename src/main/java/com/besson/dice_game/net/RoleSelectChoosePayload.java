package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 -&gt; 服务端：自选卡界面确认选择。
 *
 * <p>服务端收到后由 {@code data.RoleSelectCards#redeem} 再校验一次：
 * 玩家身上确实有自选卡 → 消耗 1 张 → 发放对应技能卡。客户端只能送回一个编号。</p>
 *
 * @param index 技能卡编号（1 基，{@code role_01} = 1）；{@code <= 0} 表示取消
 */
public record RoleSelectChoosePayload(int index) implements CustomPacketPayload {

    public static final Type<RoleSelectChoosePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "role_select_choose"));

    public static final StreamCodec<RegistryFriendlyByteBuf, RoleSelectChoosePayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, RoleSelectChoosePayload::index,
                    RoleSelectChoosePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
