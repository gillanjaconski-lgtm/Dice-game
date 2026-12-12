package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 -> 客户端：金币变化演出与音效提示（协议 v55 全员广播），绝不承担余额同步。
 *
 * <p>{@code entityId} 为金币发生变化的玩家实体 ID；{@code delta &gt; 0} 表示获得，{@code &lt; 0} 表示消耗。
 * 客户端对追踪范围内的所有玩家播放头顶 3D 金币下落/上升演出（单次最多 10 枚），
 * 仅当 {@code entityId} 为本地玩家本人时同步播放获得/消耗音效。</p>
 */
public record CoinDeltaPayload(int entityId, int delta) implements CustomPacketPayload {

    public static final Type<CoinDeltaPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "coin_delta"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CoinDeltaPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, CoinDeltaPayload::entityId,
                    ByteBufCodecs.VAR_INT, CoinDeltaPayload::delta,
                    CoinDeltaPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
