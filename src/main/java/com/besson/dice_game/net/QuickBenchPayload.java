package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 -&gt; 服务端：请求「背包内右键工作台」直接打开工作台界面（协议 v25 新增）。
 *
 * <p>对应筹码 {@code block_bench}（工作台）。空包：客户端只表达「我想开」，
 * 是否真的有筹码、是否在决斗中，全部由服务端 {@code ChipBench#open} 判定 ——
 * 与防作弊分界一致，客户端永不决定结果。</p>
 */
public record QuickBenchPayload() implements CustomPacketPayload {

    public static final QuickBenchPayload INSTANCE = new QuickBenchPayload();

    public static final Type<QuickBenchPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "quick_bench"));

    public static final StreamCodec<RegistryFriendlyByteBuf, QuickBenchPayload> STREAM_CODEC =
            StreamCodec.unit(INSTANCE);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
