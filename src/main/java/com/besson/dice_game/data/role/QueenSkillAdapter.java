package com.besson.dice_game.data.role;

import java.util.ArrayList;
import java.util.List;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.EffectCards;
import com.besson.dice_game.chip.ChipDef;
import com.besson.dice_game.chip.ChipDefs;
import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.chip.ChipSystem;
import com.besson.dice_game.chip.layer.ChipLayerSync;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.RoleState;

import net.minecraft.server.level.ServerPlayer;

/**
 * role_14 女王：三层技能实装（2026-11-18）。
 *
 * <h2>文案（{@code 角色升级文案.txt:142-145}，<b>以文件为准</b>）</h2>
 *
 * <pre>
 * 女王：
 * 主动：获得3随机卡牌并立刻装配一个方块体系的随机筹码，该筹码不占用点数，持续时间90s。
 * 被动：进入决斗时根据自身卡牌数量额外增加等量攻击力，上限4。自身金币为负时仍然可以购买，下限为-100。
 * 潜能突破：被动加攻不再有上限。
 * </pre>
 *
 * <h2>⚠ lang 与文件差异（本实装以文件为准，并已同步修正 lang）</h2>
 *
 * <table border="1">
 *   <caption>差异</caption>
 *   <tr><th>项</th><th>lang（旧）</th><th>文件（以此为准）</th></tr>
 *   <tr><td>主动</td><td>「获得3随机卡牌。」（<b>缺筹码部分</b>）</td>
 *       <td>「获得3随机卡牌<b>并立刻装配一个方块体系的随机筹码，该筹码不占用点数，持续时间90s</b>」</td></tr>
 *   <tr><td>被动上限</td><td>「上限<b>3</b>」</td><td>「上限<b>4</b>」</td></tr>
 * </table>
 *
 * <h2>三层拆解</h2>
 * <ul>
 *   <li><b>主动</b>：①获得 3 张随机卡牌（{@link EffectCards#giveRandomCard}，内部派发筹码 S2「获得新卡牌」）；
 *       ②随机挑一个<b>方块体系</b>（{@link ChipSystem#BLOCK}）的筹码，<b>不占点数</b>装配，<b>90s</b> 后自动卸下
 *       （见 {@link QueenTempChip}）。</li>
 *   <li><b>被动</b>：进入决斗时按「自身卡牌数量」加等量攻击力，普通形态上限 4；
 *       金币为负时仍可购买，下限 -100（{@link com.besson.dice_game.data.Coins}）。</li>
 *   <li><b>潜能</b>：被动加攻不再有上限。</li>
 * </ul>
 *
 * <h2>为什么「卡牌数量」= 背包里 {@code CardItem} 总数</h2>
 *
 * <p>与其他角色同一口径：卡牌是 {@link com.besson.dice_game.card.CardItem}
 * （战斗牌 / 效果牌都继承它），存放在玩家背包。售货员「销毁背包内所有卡牌」的统计
 * （{@code SalesmanSkillAdapter#destroyAllCards}）就是遍历
 * {@link net.minecraft.world.entity.player.Inventory} 数 {@code instanceof CardItem}，
 * 本卡沿用同一统计口径（「自身卡牌数量」= 背包内卡牌张数，含快捷栏与副手）。</p>
 *
 * <p><b>何时定格</b>：在 {@code ArenaStartEvent} 里数一次，写进
 * {@code dice_game_queen_atk}（见 {@link QueenPassiveEvents}）。此时玩家在决斗外，
 * 主动技能（决斗中全局禁用）不会在局内改牌数，所以定格即本场恒定值；
 * 决斗结束（{@code ArenaEndEvent}）清掉。</p>
 *
 * <h2>冷却</h2>
 *
 * <p>文案 L47「技能卡主动技能默认冷却120s」，女王不在例外名单（枪匠 / 老板娘 90s、
 * 清扫机器人 150s）→ {@code Skills.cooldownOf(14)} = <b>120s</b>。</p>
 */
public final class QueenSkillAdapter implements RoleSkill {

    /** 女王在 {@code RoleCards.NAMES} 里的编号（<b>1 起算</b>）。 */
    public static final int ROLE_QUEEN = 14;

    /** 主动：获得的随机卡牌张数（文案「3 随机卡牌」）。 */
    public static final int ACTIVE_CARDS = 3;

    /** 主动：临时方块筹码的持续时间（文案「90s」）。 */
    public static final int TEMP_CHIP_SECONDS = 90;

    /** 被动：普通形态的攻击力加成上限（文案「上限 4」）。 */
    public static final int PASSIVE_ATK_CAP = 4;

    @Override
    public boolean onActive(ServerPlayer player) {
        if (player == null) {
            return false;
        }

        // ① 获得 3 张随机卡牌（每张走 giveRandomCard，内部派发筹码 S2「获得新卡牌」）。
        for (int i = 0; i < ACTIVE_CARDS; i++) {
            EffectCards.giveRandomCard(player);
        }

        // ② 随机装一个「方块体系」筹码（不占点数，90s 后自动卸下）。
        //    返回 null 有两种情况，均<b>不报错、不中断</b>（3 张卡已在上一步发完）：
        //      (a) 旧临时筹码尚未到期 → 按设计只加牌、不加筹码，保留旧的继续跑完 90s；
        //      (b) 确无可用方块筹码或已全部装配。
        //    两种都照常进冷却、整体算成功。
        String equipped = QueenTempChip.equipRandomBlockChip(player);

        // ③ 筹码「释放技能」阶段（排在 startCooldown 之前）。
        com.besson.dice_game.chip.ability.ChipEngine.dispatchSkillCast(player, null);

        // ④ 生效 → 写主动冷却（120s）。
        int cd = Math.max(1, Skills.cooldownOf(ROLE_QUEEN));
        RoleSkills.startCooldown(player, cd * 20, cd * 20);

        DiceGameMod.LOGGER.info("[技能] 女王 {} 主动：获得 {} 张随机卡牌，临时方块筹码={}（{}s，冷却 {}s）",
                player.getName().getString(), ACTIVE_CARDS,
                equipped == null ? "未装（未到期 / 无可用方块筹码，只加牌）" : equipped, TEMP_CHIP_SECONDS, cd);
        return true;
    }

    // ------------------------------------------------------------------
    // 被动：进入决斗时按卡牌数量加攻（ArenaStartEvent 定格 → computeDamage 读）
    //   接线点：QueenPassiveEvents#onArenaStart 写、ArenaBattle#computeDamage 读
    // ------------------------------------------------------------------

    /**
     * 本场决斗的被动加攻数值。
     *
     * <p>{@code cardCount} 为进入决斗时的卡牌数量；普通形态 {@code min(cardCount, 4)}，
     * 潜能突破后无上限（直接取 {@code cardCount}）。</p>
     *
     * <p>这个值由 {@link QueenPassiveEvents} 在 {@code ArenaStartEvent} 写进
     * {@code dice_game_queen_atk}，{@code ArenaBattle#computeDamage} 每次结算读一次
     * （与售货员「千金坠」{@code dice_game_salesman_atk} 同一套机制）。</p>
     */
    public static int passiveAttackBonus(ServerPlayer player, int cardCount) {
        if (cardCount <= 0) {
            return 0;
        }
        if (RoleState.potential(player)) {
            return cardCount;   // 潜能：不再有上限
        }
        return Math.min(cardCount, PASSIVE_ATK_CAP);
    }

    /** 当前装备的是不是女王（role_14）的技能卡。 */
    public static boolean isQueen(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_QUEEN;
    }

    /**
     * 数背包里的卡牌张数（{@code instanceof CardItem}，含快捷栏与副手），最多数到 {@code cap}。
     *
     * @param cap 上限；{@code <= 0} 表示不限（潜能形态用）
     */
    public static int countCards(ServerPlayer player, int cap) {
        if (player == null) {
            return 0;
        }
        var inv = player.getInventory();
        int count = 0;
        for (int slot = 0; slot < inv.getContainerSize(); slot++) {
            var stack = inv.getItem(slot);
            if (!stack.isEmpty() && stack.getItem() instanceof com.besson.dice_game.card.CardItem) {
                count += stack.getCount();
                if (cap > 0 && count >= cap) {
                    return cap;
                }
            }
        }
        return count;
    }

    // ------------------------------------------------------------------
    // 供 QueenTempChip 使用：候选方块筹码
    // ------------------------------------------------------------------

    /**
     * 随机挑一个「方块体系」筹码 id；排除已装过的，排除后为空则返回 {@code null}。
     *
     * <h2>槽位概率（{@code 2026-11-17 修正，用户 2026-11-18 更正}）</h2>
     *
     * <p>按筹码 {@link ChipDef#cost()}（1/2/3 槽）<b>直接概率</b>抽取，三档相加恰好 100%：</p>
     * <ul>
     *   <li><b>1 槽 = 30%</b>（roll 0~29）</li>
     *   <li><b>2 槽 = 60%</b>（roll 30~89）</li>
     *   <li><b>3 槽 = 10%</b>（roll 90~99）</li>
     * </ul>
     *
     * <p>即「中等 2 槽最常出、3 槽（最强）最稀有」。注意：早先的权重归一化（30/60/90 → C 解读）
     * 作废 —— 用户更正「3 槽 90%」是笔误，实际 10%，故改为直接概率、不再归一化。</p>
     *
     * <h2>回退策略（目标档无候选时）</h2>
     *
     * <p>若抽中的 cost 档在候选里没有筹码（全被装走 / 不存在），<b>回退到其它非空档并按原三档概率
     * 重新归一化</b>：例如目标 3 槽空、只剩 {1槽,2槽} 非空，则 1槽 = 30/(30+60) ≈ 33.3%、2槽 = 60/(30+60) ≈ 66.7%。
     * 若所有非空档仅剩一档，则该档必出。这样「越强越难出」的相对稀有度在回退时仍尽量保留，且不会空手。</p>
     */
    static String pickRandomBlockChip(ServerPlayer player) {
        List<String> taken = ChipLoadout.equippedIds(player);
        List<ChipDef> candidates = new ArrayList<>();
        for (ChipDef def : ChipDefs.ALL) {
            if (def.system() == ChipSystem.BLOCK && !taken.contains(def.id())) {
                candidates.add(def);
            }
        }
        if (candidates.isEmpty()) {
            return null;
        }

        // 候选按 cost 档分组（只认 1/2/3 槽；其它 cost 归入 1 槽兜底）。
        List<ChipDef> pool1 = new ArrayList<>();
        List<ChipDef> pool2 = new ArrayList<>();
        List<ChipDef> pool3 = new ArrayList<>();
        for (ChipDef def : candidates) {
            switch (def.cost()) {
                case 2 -> pool2.add(def);
                case 3 -> pool3.add(def);
                default -> pool1.add(def);
            }
        }

        // 三档原始概率（百分比）。
        int w1 = 30, w2 = 60, w3 = 10;

        // 按三档直接概率抽目标档（总和 100）。
        int roll = player.getRandom().nextInt(100);   // [0,100)
        int targetCost = roll < 30 ? 1 : (roll < 90 ? 2 : 3);
        List<ChipDef> pool = switch (targetCost) {
            case 1 -> pool1;
            case 2 -> pool2;
            default -> pool3;
        };

        // 目标档非空 → 该档内等概率选一枚。
        if (!pool.isEmpty()) {
            return pool.get(player.getRandom().nextInt(pool.size())).id();
        }

        // ★ 回退：目标档为空 → 在「非空档」之间按原三档权重重新归一化抽取。
        int rw1 = pool1.isEmpty() ? 0 : w1;
        int rw2 = pool2.isEmpty() ? 0 : w2;
        int rw3 = pool3.isEmpty() ? 0 : w3;
        int total = rw1 + rw2 + rw3;
        if (total <= 0) {
            // 理论不可达（candidates 非空则至少一档非空）；极端兜底：全候选等概率。
            return candidates.get(player.getRandom().nextInt(candidates.size())).id();
        }
        int r = player.getRandom().nextInt(total);   // [0, total)
        r -= rw1;
        if (r < 0) {
            return pool1.get(player.getRandom().nextInt(pool1.size())).id();
        }
        r -= rw2;
        if (r < 0) {
            return pool2.get(player.getRandom().nextInt(pool2.size())).id();
        }
        return pool3.get(player.getRandom().nextInt(pool3.size())).id();
    }
}
