package com.besson.dice_game.data;

import com.besson.dice_game.affix.WuxingRules;
import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;
import com.besson.dice_game.config.Skills;

import net.minecraft.server.level.ServerPlayer;

/**
 * 赏金加成的<b>唯一</b>公式入口。
 *
 * <h2>为什么抽出来</h2>
 * <p>赏金加成原本分散在多处，每加一个「享受赏金加成的产出」就要复制一遍倍率算式，迟早漂移：</p>
 * <ul>
 *   <li>{@code ArenaKillReward} 的击杀金币：手写 {@code ceil(coins * (1 + 0.1 * 层数))}；</li>
 *   <li>{@code ChipAbilities} 的赏金跑步机：同一算式再抄一遍；</li>
 *   <li>{@code Bounty.coinMultiplier}：读的是<b>目标身上悬赏药水</b>的层数，与玩家赏金层数不是一回事（已删除）；</li>
 *   <li>{@code Skills.bountyCoinPercent} / {@code Skills.Level.bountySkillCoin}：字段存在但零消费方。</li>
 * </ul>
 *
 * <p>现在统一到本类：调用方只问「这笔产出该乘多少」，不关心层数怎么读、百分比怎么叠。
 * <b>谁需要谁调用</b>，不再各自实现。</p>
 *
 * <h2>公式</h2>
 * <pre>
 *   最终倍率 = 1 + (赏金层数 × 每层百分比 / 100)
 *   最终金额 = ceil(原始金额 × 最终倍率)
 * </pre>
 * <p>每层百分比默认 10%（{@link Skills#bountyCoinPercent}），可由技能卡提升。
 * 向上取整是为了避免 1 层赏金时 {@code 1 * 1.1 = 1} 的收益为 0。</p>
 *
 * <h2>性能</h2>
 * <p>纯算术 + 一次 {@link LayerStore#get}（读玩家持久化 NBT 的一个 int），
 * <b>无遍历、无分配、无集合构造</b>。单次调用在纳秒级，可以放心在每一笔产出上调用。</p>
 *
 * <h2>不该用它的地方</h2>
 * <ul>
 *   <li>转账、拾取、退还：这些不是「产出」，乘上去就是刷钱；</li>
 *   <li>悬赏令筹码的击杀奖励：<b>只有固定 +3</b>（{@code Bounty.KILL_COINS}）本身不乘倍率，
 *       但它先并入本次击杀的金币基础、再一起进 {@link #apply}（用户裁定：
 *       {@code applyBounty(base + 3)}，而不是 {@code applyBounty(base) + 3}）。</li>
 * </ul>
 */
public final class BountyFormula {

    private BountyFormula() {
    }

    /**
     * 赏金层数（0 表示没有加成）。
     *
     * <p>层数来自 {@link LayerStore}：筹码自带的基础段（小袋 / 大袋 / 破损金币袋）
     * 加事件增量段，装备即生效，不落盘。</p>
     *
     * @param player 玩家（可 null，返回 0）
     */
    public static int layers(ServerPlayer player) {
        if (player == null) {
            return 0;
        }
        return LayerStore.get(player, LayerKind.BOUNTY);
    }

    /**
     * 每层赏金的加成百分比（默认 10；装配土五行筹码 1/2/3 枚时提升为 12 / 13 / 15）。
     */
    public static int percentPerLayer(ServerPlayer player) {
        if (player == null) {
            return 0;
        }
        return WuxingRules.earthPercentPerLayer(player);
    }

    /**
     * 金币产出的赏金倍率（{@code 1.0} = 无加成）。
     *
     * <p>需要「自己乘」而不是直接改金额时用它（例如先算出总额再一次性乘）。</p>
     */
    public static double multiplier(ServerPlayer player) {
        int layers = layers(player);
        if (layers <= 0) {
            return 1.0D;
        }
        int pct = percentPerLayer(player);
        if (pct <= 0) {
            return 1.0D;
        }
        return 1.0D + pct / 100.0D * layers;
    }

    /**
     * 金币产出的赏金倍率应用。
     *
     * <p>典型用法：</p>
     * <pre>
     *   int coins = 100;
     *   coins = BountyFormula.apply(player, coins);
     * </pre>
     *
     * @param player 产出归属玩家（可 null，原样返回）
     * @param amount 原始金额（&lt;= 0 原样返回）
     * @return 加成后的金额（向上取整）
     */
    public static int apply(ServerPlayer player, int amount) {
        if (amount <= 0) {
            return amount;
        }
        int layers = layers(player);
        if (layers <= 0) {
            return amount;
        }
        int pct = percentPerLayer(player);
        if (pct <= 0) {
            return amount;
        }
        return (int) Math.ceil(amount * (1.0D + pct / 100.0D * layers));
    }

    /**
     * 「技能获取的金币享受赏金加成」是否已解锁（钱辅 / 功能辅 技能卡 3 级起）。
     *
     * <p>对应文案 {@code role.upgrade.money.3} / {@code role.upgrade.util.3}：
     * 「技能获取的金币享受赏金加成」。数据源是
     * {@link Skills.Level#bountySkillCoin}，经 {@link Skills.Totals#bountySkillCoin()} 聚合。</p>
     *
     * <p><b>当前状态：本方法只是把开关暴露出来，技能产币点尚未接入</b>
     * （见 {@code 开发日志/赏金公式与单位统一.md} 的产出点清单）。
     * 接法示例：</p>
     * <pre>
     *   if (BountyFormula.skillCoinsEnabled(player)) {
     *       coins = BountyFormula.apply(player, coins);
     *   }
     * </pre>
     */
    public static boolean skillCoinsEnabled(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        int role = RoleState.roleIndex(player);
        if (role < 1) {
            return false;
        }
        return Skills.totals(Skills.kindOf(role), RoleState.level(player)).bountySkillCoin();
    }
}
