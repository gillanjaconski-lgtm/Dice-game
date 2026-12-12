package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 -&gt; 客户端：决斗计时刷新（协议 v34 · A3 计时重构）。
 *
 * <p><b>为什么需要这个包</b>：{@link ArenaOpenPayload} 只在开场发一次、
 * {@link ArenaRollPayload} 只在掷骰时发一次，而「加速机制」会在<b>任何一方出牌/抉择之后</b>
 * 把另一方的截止时间夹到 3 秒。若不下发这次夹取，客户端倒计时会一直显示原来的 10 秒，
 * 服务端却按 3 秒判超时 —— 玩家会看到「还剩 7 秒」却被强制选择。</p>
 *
 * <p>只承载「时间」，不承载任何战斗数值：{@code confirmDeadlineTick} 是攻方确认的绝对
 * 截止时间戳（epoch 毫秒，0 = 无窗口），{@code choiceDeadlineTick} 是守方抉择的截止，
 * {@code idlePenaltyStacks} 是挂机惩罚层数（0..3）。客户端一律用「截止 − 本地时钟」画倒计时，
 * 不自己数秒。</p>
 */
public record ArenaTimingPayload(int sid, int seq, long confirmDeadlineTick,
                                 long choiceDeadlineTick, int idlePenaltyStacks)
        implements CustomPacketPayload {

    public static final Type<ArenaTimingPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "arena_timing"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ArenaTimingPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, ArenaTimingPayload::sid,
                    ByteBufCodecs.VAR_INT, ArenaTimingPayload::seq,
                    ByteBufCodecs.VAR_LONG, ArenaTimingPayload::confirmDeadlineTick,
                    ByteBufCodecs.VAR_LONG, ArenaTimingPayload::choiceDeadlineTick,
                    ByteBufCodecs.VAR_INT, ArenaTimingPayload::idlePenaltyStacks,
                    ArenaTimingPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
