package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 -&gt; 客户端：攻方骰点 A + 逐张牌值。
 *
 * <p>v2：{@code rolls} 是 {@code "cardId:rolled|cardId:rolled"}，按出牌顺序。
 * 客户端据此求和（与裁定 §四「服务端按张下发」一致），后续可以逐张跳舞。</p>
 *
 * <p><b>v34 新增 choiceDeadlineTick / idlePenaltyStacks</b>（A3 决斗计时重构）：
 * 掷骰的同一刻守方抉择窗口开始计时，所以这两个值随本包下发 ——
 * 前者是守方抉择的绝对截止时间戳（epoch 毫秒，0 = 无窗口），后者是挂机惩罚层数（0..3）。
 * 客户端用 {@code choiceDeadlineTick - 客户端游戏 tick} 画倒计时。</p>
 */
public record ArenaRollPayload(int sid, int seq, int atkDice, String rolls,
                               long choiceDeadlineTick, int idlePenaltyStacks)
        implements CustomPacketPayload {

    public static final Type<ArenaRollPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "arena_roll"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ArenaRollPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, ArenaRollPayload::sid,
                    ByteBufCodecs.VAR_INT, ArenaRollPayload::seq,
                    ByteBufCodecs.VAR_INT, ArenaRollPayload::atkDice,
                    ByteBufCodecs.STRING_UTF8, ArenaRollPayload::rolls,
                    ByteBufCodecs.VAR_LONG, ArenaRollPayload::choiceDeadlineTick,
                    ByteBufCodecs.VAR_INT, ArenaRollPayload::idlePenaltyStacks,
                    ArenaRollPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
