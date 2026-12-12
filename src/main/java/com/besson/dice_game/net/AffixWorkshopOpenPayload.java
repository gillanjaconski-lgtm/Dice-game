package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 -&gt; 客户端：打开「词条工坊」/ 书店 / 重铸台界面（协议 v56）。
 *
 * @param coins      当前玩家权威金币数
 * @param defaultTab 默认打开的胶囊页签（0=词条锻造，1=词条精炼，2=筹码精炼）
 * @param mode       工坊访问模式（0=全部功能，1=书店仅附加词条，2=重铸台仅锁定与刷新）
 */
public record AffixWorkshopOpenPayload(int coins, int defaultTab, int mode) implements CustomPacketPayload {

    public static final int TAB_FORGE = 0;
    public static final int TAB_REFINE_AFFIX = 1;
    public static final int TAB_REFINE_CHIP = 2;

    public static final int MODE_ALL = 0;
    public static final int MODE_BOOKSTORE = 1;
    public static final int MODE_REFORGE = 2;

    public static final Type<AffixWorkshopOpenPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "affix_workshop_open"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AffixWorkshopOpenPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, AffixWorkshopOpenPayload::coins,
                    ByteBufCodecs.VAR_INT, AffixWorkshopOpenPayload::defaultTab,
                    ByteBufCodecs.VAR_INT, AffixWorkshopOpenPayload::mode,
                    AffixWorkshopOpenPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
