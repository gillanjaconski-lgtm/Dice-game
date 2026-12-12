package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 -&gt; 服务端：空中再跳一次（协议 v26 新增）。
 *
 * <p>对应筹码 {@code block_shoes}（两底鞋）。客户端只发「玩家按了跳跃」这个意图，
 * 是否合法（装没装筹码、是否在空中、方块值够不够）全部由服务端
 * {@code ChipAirJump#jump} 判定 —— 与防作弊分界一致。</p>
 *
 * <p>为什么不让客户端自己 {@code jumpFromGround}：那样不扣方块值也能无限跳，
 * 而扣方块值只能在服务端。跳跃冲量由服务端写 {@code deltaMovement} + {@code hurtMarked}
 * 下发，客户端会在一个往返后看到同样的抛物线，不存在「客户端跳了、服务端不认」的分裂。</p>
 */
public record AirJumpPayload() implements CustomPacketPayload {

    public static final AirJumpPayload INSTANCE = new AirJumpPayload();

    public static final Type<AirJumpPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "air_jump"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AirJumpPayload> STREAM_CODEC =
            StreamCodec.unit(INSTANCE);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
