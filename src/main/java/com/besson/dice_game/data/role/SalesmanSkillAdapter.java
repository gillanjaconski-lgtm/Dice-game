package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.CardItem;
import com.besson.dice_game.card.EffectCards;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.chip.layer.ChipLayerSync;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.BountyFormula;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.data.RoleSeals;
import com.besson.dice_game.data.RoleState;

import net.minecraft.network.chat.Component;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * role_06 售货员（{@code lang} 名「售货员」；文案写作「打工人」——名字以 {@code lang} 为准，
 * 本实装不改名，差异见开发日志）三层技能实装（2026-11-17）。
 *
 * <h2>文案（{@code 角色升级文案.txt:55-60}）</h2>
 *
 * <pre>
 * 打工人：
 * 主动：立刻销毁背包内所有卡牌，之后获得销毁卡牌数+1的随机卡牌。
 * 被动：每销毁27张卡牌获得1层印记"优惠券"。
 * "优惠券"：上限1，骰点的最后随机地块必定为筹码格。进入筹码商店时层数-1，并使所有购买消耗降为0。
 * 潜能突破：开启主动技能后获得1层印记"千金坠"。
 * "千金坠"：上限1，与持有"悬赏"buff的目标发起决斗时消耗1层，此次攻击力增加持有金币量的20%，
 *          决斗结束后等量扣除。
 * </pre>
 *
 * <h2>三层拆解</h2>
 * <ul>
 *   <li><b>主动</b>：销毁背包内所有卡牌（计数）→ 给「销毁数 + 1」张随机卡牌；</li>
 *   <li><b>被动</b>：每销毁 27 张卡牌 → +1 层「优惠券」（上限 1）；</li>
 *   <li><b>潜能</b>：开启主动技能后 → +1 层「千金坠」（上限 1）。</li>
 * </ul>
 *
 * <h2>两枚印记都存 {@code RoleSeals}（跟随技能卡）</h2>
 *
 * <p>「优惠券」「千金坠」都是<b>作用于自己</b>的计数型印记（用户 2026-11-17：「售货员有两个印记，
 * 一个是优惠券，一个是潜能千金坠。均为计数。」）。作用于自己 + 玩家持有 role_06 卡时才会出现，
 * 所以用 {@link RoleSeals}（技能卡的 {@code ROLE_SEALS} 组件），卸卡冻结、换卡不继承、交易跟走。
 * 定义见 {@link com.besson.dice_game.seal.SealDef#COUPON} /
 * {@link com.besson.dice_game.seal.SealDef#QIANJIN}。</p>
 *
 * <h2>「销毁卡牌」是全新机制</h2>
 *
 * <p>全库此前没有销毁卡牌的机制。卡牌是 {@link CardItem}（战斗牌 / 效果牌都继承它），存在玩家背包里。
 * 判定口径：{@code stack.getItem() instanceof CardItem}。遍历 {@link net.minecraft.world.entity.player.Inventory}
 * 全部槽位（含快捷栏、副手由 Inventory 覆盖），把命中的整叠移除并累加
 * {@link ItemStack#getCount()}（CardItem 虽然 {@code stacksTo(1)}，仍按 count 累加以防万一）。</p>
 *
 * <h2>「销毁数 + 1」与「每 27 张 +1 优惠券」的累计器</h2>
 *
 * <p>累计器 {@link RoleSeals#KEY_COUPON_PROGRESS} 语义与老板娘「人身保险」的
 * {@code transfer_accum} 一致（见 {@link LandladyPotential}）：</p>
 * <ul>
 *   <li>优惠券已达上限 1 → 累计器<b>保持 0</b>、不再累计（用户口径「达到上限的印记不再继续累计」）；</li>
 *   <li>未满 → 累加本次销毁数，满 27 给 1 层优惠券、累计器<b>清零</b>（不存余数）。</li>
 * </ul>
 *
 * <h2>冷却</h2>
 *
 * <p>文案 L47「技能卡主动技能默认冷却120s」，售货员不在例外名单 → {@code Skills.cooldownOf(6)} = 120s。</p>
 */
public final class SalesmanSkillAdapter implements RoleSkill {

    /** 售货员在 {@code RoleCards.NAMES} 里的编号（<b>1 起算</b>）。 */
    private static final int ROLE_SALESMAN = RoleSeals.ROLE_SALESMAN;

    /** 被动：每销毁这么多张卡牌获得 1 层「优惠券」（文案：27）。 */
    public static final int CARDS_PER_COUPON = 27;

    /** 「优惠券」层数上限（文案：上限 1）。 */
    public static final int COUPON_CAP = 1;

    /** 「千金坠」层数上限（文案：上限 1）。 */
    public static final int QIANJIN_CAP = 1;

    @Override
    public boolean onActive(ServerPlayer player) {
        if (player == null) {
            return false;
        }

        // ① 销毁背包内所有卡牌，同时统计总张数与战斗牌张数。CardItem = 战斗牌 / 效果牌。
        DestroySummary summary = destroyAllCards(player);
        int destroyed = summary.total();
        int battleDestroyed = summary.battle();

        // ①-b #9 售货员主动：每销毁一张战斗牌获得 1 金币（无条件受赏金加成，汇总后单次计算避免逐张向上取整）
        int coinsGained = 0;
        if (battleDestroyed > 0) {
            coinsGained = BountyFormula.apply(player, battleDestroyed);
            Coins.add(player, coinsGained);
        }

        // ② 给「销毁数 + 1」张随机卡牌。
        //    ⚠ 每张随机牌走 EffectCards.giveRandomCard（内部派发筹码 S2「获得新卡牌」）。
        int give = destroyed + 1;
        for (int i = 0; i < give; i++) {
            EffectCards.giveRandomCard(player);
        }

        // ③ 被动：销毁数累加到「优惠券」累计器；每满 27 张 +1 层优惠券（上限 1）。
        accumulateCoupon(player, destroyed);

        // ④ 潜能：开启主动技能后 +1 层「千金坠」（上限 1）。
        boolean potential = RoleState.potential(player);
        if (potential) {
            RoleSeals.add(player, RoleSeals.KEY_QIANJIN, 1, QIANJIN_CAP);
            ChipLayerSync.push(player);
        }

        // ⑤ 筹码「释放技能」阶段——排在 startCooldown 之前（潮涌引擎等要减刚挂上的冷却）。
        ChipEngine.dispatchSkillCast(player, null);

        // ⑥ 效果已落地 → 写主动冷却（120s）。
        int cd = Math.max(1, Skills.cooldownOf(ROLE_SALESMAN));
        RoleSkills.startCooldown(player, cd * 20, cd * 20);

        DiceGameMod.LOGGER.info(
                "[技能] 售货员 {} 主动：销毁 {} 张卡牌（其中战斗牌 {} 张，获得 {} 金币），获得 {} 张随机卡牌，潜能={}，冷却 {}s",
                player.getName().getString(), destroyed, battleDestroyed, coinsGained, give, potential, cd);
        return true;
    }

    /** 一次背包销毁统计：总销毁张数与其中战斗牌张数。 */
    private record DestroySummary(int total, int battle) {
    }

    /**
     * 销毁玩家背包内所有 {@link CardItem}，返回总销毁张数与战斗牌张数。
     *
     * <p>遍历整个 {@code Inventory}（0..getContainerSize，含快捷栏与副手），命中即整叠清零。</p>
     */
    private static DestroySummary destroyAllCards(ServerPlayer player) {
        var inv = player.getInventory();
        int destroyed = 0;
        int battleDestroyed = 0;
        for (int slot = 0; slot < inv.getContainerSize(); slot++) {
            ItemStack stack = inv.getItem(slot);
            if (!stack.isEmpty() && stack.getItem() instanceof CardItem cardItem) {
                int count = stack.getCount();
                destroyed += count;
                if (cardItem.def().isBattle()) {
                    battleDestroyed += count;
                }
                inv.setItem(slot, ItemStack.EMPTY);
            }
        }
        inv.setChanged();
        return new DestroySummary(destroyed, battleDestroyed);
    }

    /**
     * 把本次销毁数累加进「优惠券」累计器；每满 {@link #CARDS_PER_COUPON} 张 +1 层优惠券。
     *
     * <p>状态机（与老板娘「人身保险」一致）：</p>
     * <pre>
     * 优惠券=1（上限）→ 累计器保持 0，不再累计
     * 优惠券=0 → 累计器 += destroyed
     *           → 若 >= 27：优惠券 +1（上限 1），累计器清零（不存余数）
     *           → 否则：存累计值
     * </pre>
     */
    private static void accumulateCoupon(ServerPlayer player, int destroyed) {
        if (destroyed <= 0) {
            return;
        }
        // ① 已达上限 → 累计器保持 0，不再累计
        if (RoleSeals.get(player, RoleSeals.KEY_COUPON) >= COUPON_CAP) {
            RoleSeals.set(player, RoleSeals.KEY_COUPON_PROGRESS, 0);
            return;
        }
        // ② 未满 → 累加
        int accum = RoleSeals.get(player, RoleSeals.KEY_COUPON_PROGRESS) + destroyed;
        // ③ 满 27 → 给 1 层，累计器清零
        if (accum >= CARDS_PER_COUPON) {
            RoleSeals.add(player, RoleSeals.KEY_COUPON, 1, COUPON_CAP);
            RoleSeals.set(player, RoleSeals.KEY_COUPON_PROGRESS, 0);
            ChipLayerSync.push(player);
            return;
        }
        // ④ 未满 → 存累计值
        RoleSeals.set(player, RoleSeals.KEY_COUPON_PROGRESS, accum);
    }
}
