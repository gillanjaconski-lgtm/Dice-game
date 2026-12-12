package com.besson.dice_game.combat;

import java.util.List;
import java.util.function.IntSupplier;

import javax.annotation.Nullable;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.CardDef;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 星斗场会话「发包」职责（拆分自 {@link ArenaBattle}）。
 *
 * <p><b>纯搬移，行为完全等价</b>：本类只负责把 {@link ArenaBattle} 已经算好的状态
 * 组装成协议包发出去，<b>不含任何战斗数值/时序逻辑</b>。所有需要的东西都由
 * {@link ArenaBattle} 在调用点以参数显式传入（会话号、双方玩家、牌、点数、倒计时等），
 * 本类<b>不持有</b>会话的私有字段，只做「读参数 → 拼 payload → 发包 + 记日志」。</p>
 *
 * <p>拆分动机：这些方法原本是 {@code ArenaBattle} 里彼此独立的发包代码，
 * 与状态机（extend/judge/settle）只通过「读字段 + 下发」耦合，抽出来可让
 * 状态机类明显变短、职责更单一，且因为参数化干净，能保证发包字节与拆分前一致。</p>
 *
 * <p>⚠ 协议字段顺序/取值必须与拆分前逐字一致，否则客户端解析会漂移。</p>
 */
final class ArenaBattleBroadcast {

    private ArenaBattleBroadcast() {
    }

    /**
     * 给攻守双方（或单体）发包。
     *
     * <p>{@code defenderPlayer} 非空（PvP）时发给两人，否则只发攻方。</p>
     */
    static void broadcast(ServerPlayer player, @Nullable ServerPlayer defenderPlayer,
                          CustomPacketPayload payload) {
        PacketDistributor.sendToPlayer(player, payload);
        if (defenderPlayer != null) {
            PacketDistributor.sendToPlayer(defenderPlayer, payload);
        }
    }

    /**
     * 把当前两个窗口的截止时间与挂机惩罚广播给双方（协议 v34 · A3）。
     *
     * <p>加速机制与挂机惩罚变化之后必须调一次：客户端倒计时只认绝对截止时间戳，
     * 不发这个包，界面上的秒数就会落后于服务端的真实判定。</p>
     */
    static void broadcastTiming(ServerPlayer player, @Nullable ServerPlayer defenderPlayer,
                                int sid, int seq, long confirmDeadlineTick,
                                long choiceDeadlineTick, int idlePenaltyStacks) {
        broadcast(player, defenderPlayer, new com.besson.dice_game.net.ArenaTimingPayload(
                sid, seq, confirmDeadlineTick, choiceDeadlineTick, idlePenaltyStacks));
    }

    /**
     * 把双方牌面的浮动区间广播给两人（标示牌显示用），随后同步能量。
     */
    static void broadcastCards(ServerPlayer player, @Nullable ServerPlayer defenderPlayer,
                               int sid, int seq,
                               List<CardDef> attackerCards, List<CardDef> defenderCards,
                               int usedPointsAtk, int pointsAtkMax,
                               int usedPointsDef, int pointsDefMax) {
        broadcast(player, defenderPlayer, new com.besson.dice_game.net.ArenaCardsPayload(
                sid, seq,
                BattleMath.sumMin(attackerCards),
                BattleMath.sumMax(attackerCards),
                BattleMath.sumMin(defenderCards),
                BattleMath.sumMax(defenderCards)));
        broadcastEnergy(player, defenderPlayer, sid, seq,
                usedPointsAtk, pointsAtkMax, usedPointsDef, pointsDefMax);
    }

    /** 双方出牌点数（能量）同步：自己看格子与数字，对手只看比例 */
    static void broadcastEnergy(ServerPlayer player, @Nullable ServerPlayer defenderPlayer,
                                int sid, int seq,
                                int usedPointsAtk, int pointsAtkMax,
                                int usedPointsDef, int pointsDefMax) {
        broadcast(player, defenderPlayer, new com.besson.dice_game.net.ArenaEnergyPayload(
                sid, seq, usedPointsAtk, pointsAtkMax, usedPointsDef, pointsDefMax));
    }

    /**
     * v37：下发「伤害落地之后的真实血量 + 本次实际伤害」。
     *
     * <p>与 {@code ArenaJudgePayload} 的分工：判定包在<b>落地之前</b>发出，带的是
     * 预测血量，只负责演出节奏；这个包在<b>落地之后</b>发出，带的是
     * {@code ArenaStats} 刷新后的真实值，是客户端显示的唯一权威源。</p>
     */
    /**
     * v49：多带一个 {@code caKill} —— 本次实际值是否来自「锦鲤 CA 月牙醉崩击杀守方」。
     *
     * <p>只有 {@code ArenaBattle#settleCa()} 的击杀分支会传 {@code true}；其余所有结算
     * （普攻 / 爆回多段 / 反击轮）一律走上面的 9 参重载（{@code false}），
     * 客户端据此保证「剧终」只在 CA 击杀守方时弹出。</p>
     */
    static void broadcastVitals(ServerPlayer player, @Nullable ServerPlayer defenderPlayer,
                                int sid, int seq, int rounds,
                                int applied, int defHp, int defMax, int atkHp, int atkMax,
                                boolean caKill, long actionId, int segment, java.util.UUID sourceId, java.util.UUID targetId) {
        broadcast(player, defenderPlayer, new com.besson.dice_game.net.ArenaVitalsPayload(
                sid, seq, rounds, atkHp, atkMax, defHp, defMax, applied, caKill, actionId, segment, sourceId, targetId));
        DiceGameMod.LOGGER.info(
                "[星斗场] 下发实际值 轮次={} 攻={}/{} 守={}/{} 实际伤害={} CA击杀={}",
                rounds, atkHp, atkMax, defHp, defMax, applied, caKill);
    }
}
