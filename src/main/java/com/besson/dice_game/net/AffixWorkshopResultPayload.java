package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 -&gt; 客户端：工坊结果和词条名称由客户端按所选语言翻译。
 *
 * @param ok               本次操作请求是否被正常受理执行
 * @param message          顶部横幅提示文案
 * @param newCoins         操作后服务端权威金币余额
 * @param highlightSuccess 是否触发成功高亮闪光与成功音效（如升星成功/词条锻造成功）
 */
public record AffixWorkshopResultPayload(
        boolean ok,
        Component message,
        int newCoins,
        boolean highlightSuccess) implements CustomPacketPayload {

    public AffixWorkshopResultPayload {
        message = message == null ? Component.empty() : message;
    }

    public static final Type<AffixWorkshopResultPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "affix_workshop_result"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AffixWorkshopResultPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.BOOL, AffixWorkshopResultPayload::ok,
                    ComponentSerialization.STREAM_CODEC, AffixWorkshopResultPayload::message,
                    ByteBufCodecs.VAR_INT, AffixWorkshopResultPayload::newCoins,
                    ByteBufCodecs.BOOL, AffixWorkshopResultPayload::highlightSuccess,
                    AffixWorkshopResultPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
