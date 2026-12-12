package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.CardDef;
import com.besson.dice_game.card.CardDefs;
import com.besson.dice_game.card.CardItem;
import com.besson.dice_game.card.EffectCards;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.combat.TargetRule;
import com.besson.dice_game.combat.TargetScopes;
import com.besson.dice_game.combat.TargetSessions;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.RoleState;
import com.besson.dice_game.net.NoticePayload;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * role_21 风水师（index 20）三层技能实装。
 *
 * <h2>文案（{@code 用户素材文件/星光竞技场材质记录/角色卡/角色升级文案.txt:84-87}）</h2>
 *
 * <pre>
 * 风水师：
 * 主动：选择一位玩家，使其获得120s的"福泽"。清除背包的所有"祸"，获得清除"祸"数量+1的"福"。
 * 被动：决斗中自身骰点为1时，立刻获得一张"祸"，为6时，立刻获得一张"福"。
 * 潜能突破：持有自身施加的"福泽"的目标在决斗中骰点为1时，立刻使自身获得一张"祸"，为6时，立刻获得一张"福"。
 * "福泽"：超出生命上限的治疗量转化为临时攻击力增益。
 * </pre>
 *
 * <h2>三层拆解 · 落点</h2>
 * <ul>
 *   <li><b>被动</b>（已有）：骰点 6 → 得一张「福」(heal)、骰点 1 → 得一张「祸」(damage)。
 *       实装在 {@link EffectCards#onDicePoint}（骰点者本人是风水师）。文案「吉/厄」已统一为「福/祸」。</li>
 *   <li><b>主动</b>（本类）：跨维度、不限距离选一位玩家 → 给 120s 福泽（{@link FuzeTracker#apply}）
 *       → 清空背包所有「祸」(damage 牌) 记数 N → 给 (N+1) 张「福」(heal 牌) → 写 120s 冷却。</li>
 *   <li><b>潜能</b>（{@link EffectCards#onDicePoint}）：持有「我施加的福泽」的目标骰 6 → 我得「福」、
 *       骰 1 → 我得「祸」（须已突破，且施法者是风水师）。福泽本身的溢出转攻击见 {@link FuzeTracker}。</li>
 * </ul>
 *
 * <h2>主动「选择一位玩家」：含自己 + 不限距离 + 跨维度</h2>
 *
 * <p>文案字面「选择一位玩家」未排除自己 → 用 {@link TargetSessions#KIND_PLAYER_SELF}（含自己），
 * 单人也能给自己福泽；使用显式无限规则，包含跨维度的全部在线玩家。</p>
 *
 * <h2>冷却</h2>
 *
 * <p>文案 L47「技能卡主动技能默认冷却 120s」，风水师不在例外名单 → {@link Skills#cooldownOf}(21) = 120s。</p>
 */
public final class FengShuiSkillAdapter implements RoleSkill {

    /** 风水师在 {@code RoleCards.NAMES} 里的编号（<b>1 起算</b>）= role_21 → index 20。 */
    public static final int ROLE_FENGSHUI = 21;

    /** 福泽持续秒数（60s）。 */
    public static final int FUZE_SECONDS = 60;

    /** 「福」牌 id（heal）/「祸」牌 id（damage）。 */
    private static final String HEAL_CARD = CardDefs.NS + "heal";
    private static final String DAMAGE_CARD = CardDefs.NS + "damage";

    @Override
    public boolean onActive(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        TargetRule rule = TargetRule.unlimited(TargetSessions.KIND_PLAYER_SELF, (sp, target) -> true);
        if (TargetScopes.collect(player, rule).isEmpty()) {
            PacketDistributor.sendToPlayer(player, NoticePayload.key(
                    "notice.dice_game.no_target", 0xFFFF7A7A));
            return true;   // 已实装但条件不满足
        }
        TargetSessions.request(player, com.besson.dice_game.data.Lang.t("text.dice_game.pick_target.fengshui"),
                rule, "role:" + ROLE_FENGSHUI, (caster, target) -> apply(caster, target));
        return true;
    }

    /**
     * 选完目标的结算（异步回调）。
     *
     * <p>① 目标获得 120s 福泽；② 清空背包所有「祸」记数 N；③ 给 (N+1) 张「福」；④ 写 120s 冷却。
     * 冷却只在真正结算之后才写（取消/超时不写）。</p>
     */
    private static void apply(ServerPlayer owner, LivingEntity targetEntity) {
        if (owner == null || targetEntity == null || !targetEntity.isAlive()) {
            return;
        }
        if (!(targetEntity instanceof ServerPlayer target)) {
            return;   // 文案「选择一位玩家」——只对玩家
        }

        // ① 120s 福泽（记录施加者 = owner，供潜能判定 + 溢出转攻击）。
        FuzeTracker.apply(target, owner, FUZE_SECONDS * 20);

        // ② 清空背包所有「祸」(damage 牌)，记数 N。
        int cleared = clearInventoryCards(owner, DAMAGE_CARD);

        // ③ 给 (N + 1) 张「福」(heal 牌)。
        int fortune = cleared + 1;
        for (int i = 0; i < fortune; i++) {
            EffectCards.giveCard(owner, HEAL_CARD);
        }

        // ④ 筹码「释放技能」阶段（排 startCooldown 之前）。
        ChipEngine.dispatchSkillCast(owner, null);

        // ⑤ 写主动冷却（默认 120s）。
        int cd = Math.max(1, Skills.cooldownOf(ROLE_FENGSHUI));
        RoleSkills.startCooldown(owner, cd * 20, cd * 20);

        DiceGameMod.LOGGER.info("[技能] 风水师 {} 给 {} 施加福泽({}s)，清祸 {} 张，得福 {} 张（冷却 {}s）",
                owner.getName().getString(), target.getName().getString(), FUZE_SECONDS, cleared, fortune, cd);
    }

    /**
     * 清空背包里所有「指定效果牌」，返回清掉的张数。
     *
     * <p>遍历整个背包（含快捷栏/主背包/副手，{@code Inventory#getContainerSize}）逐格扫，
     * 命中同名效果牌就给那一格置空并累加该格的 {@code count}（同一格可能叠多张）。
     * 只认完整 id 与目标一致的效果牌，别的牌不动。</p>
     */
    private static int clearInventoryCards(ServerPlayer player, String cardId) {
        int removed = 0;
        var inv = player.getInventory();
        for (int slot = 0; slot < inv.getContainerSize(); slot++) {
            ItemStack s = inv.getItem(slot);
            if (s.isEmpty() || !(s.getItem() instanceof CardItem card)) {
                continue;
            }
            CardDef def = card.def();
            if (!def.id().equals(cardId)) {
                continue;
            }
            removed += s.getCount();
            inv.setItem(slot, ItemStack.EMPTY);
        }
        if (removed > 0) {
            player.getInventory().setChanged();
        }
        return removed;
    }

    /** 这个玩家当前装备的是不是风水师（role_21）的技能卡。 */
    public static boolean isFengShui(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_FENGSHUI;
    }
}
