package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 -&gt; 服务端：守方抉择（防御 / 闪避），只带会话号与布尔意图。
 */
public record ArenaChoicePayload(int sid, boolean defense, int koiMode) implements CustomPacketPayload {

    public ArenaChoicePayload(int sid, boolean defense) {
        this(sid, defense, 0);
    }

    public static final Type<ArenaChoicePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "arena_choice"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ArenaChoicePayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, ArenaChoicePayload::sid,
                    ByteBufCodecs.BOOL, ArenaChoicePayload::defense,
                    ByteBufCodecs.VAR_INT, ArenaChoicePayload::koiMode,
                    ArenaChoicePayload::new);
    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
