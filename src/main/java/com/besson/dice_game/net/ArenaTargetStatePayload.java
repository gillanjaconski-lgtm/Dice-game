package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * S2C：某个目标当前的「可交战状态」——由服务端权威给出，客户端只负责显示。
 *
 * <p>拆掉客户端那份乐观写入的 60 秒本地计时：以前点一下右键就自己灰 60 秒，
 * 服务端拒绝了也照样灰着，玩家看不出「到底为什么打不了」。现在：
 * 冷却剩余、是否正在决斗，全部由服务端算完发下来。</p>
 *
 * @param targetId     目标实体 id
 * @param remainTicks 距可再次交战的剩余毫秒（0 = 现在就能打）
 * @param dueling      目标是否正在决斗中（别人打不了）
 * @param selfBusy     自己是否正在决斗中（自己在场里，不能另开一场）
 * @param pvpBlocked   PvP 规则拦住了（服务器禁 PvP / 双方互相拉黑）；非玩家目标恒 false
 * @param ineligible   ★ 2026-12-04：该目标被「正常交战」永久排除（模组联动：车万女仆）。
 *                     与冷却无关，冷却归零也不会变亮；只有技能强制入口（网络骇客主动）
 *                     能对这类目标开战。客户端据此把 HUD 画成灰态并且不再发包。
 */
public record ArenaTargetStatePayload(int targetId, int remainTicks, boolean dueling, boolean selfBusy,
        boolean pvpBlocked, boolean ineligible) implements CustomPacketPayload {

    public static final Type<ArenaTargetStatePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "arena_target_state"));

    public static final StreamCodec<ByteBuf, ArenaTargetStatePayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, ArenaTargetStatePayload::targetId,
                    ByteBufCodecs.VAR_INT, ArenaTargetStatePayload::remainTicks,
                    ByteBufCodecs.BOOL, ArenaTargetStatePayload::dueling,
                    ByteBufCodecs.BOOL, ArenaTargetStatePayload::selfBusy,
                    ByteBufCodecs.BOOL, ArenaTargetStatePayload::pvpBlocked,
                    ByteBufCodecs.BOOL, ArenaTargetStatePayload::ineligible,
                    ArenaTargetStatePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
