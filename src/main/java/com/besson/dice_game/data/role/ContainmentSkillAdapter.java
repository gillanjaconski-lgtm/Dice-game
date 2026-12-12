package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.chip.layer.ChipLayerSync;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.RoleSeals;
import com.besson.dice_game.data.RoleState;

import net.minecraft.server.level.ServerPlayer;

/**
 * role_29 收容生物：三层技能实装（2026-11-19，从零实装）。
 *
 * <h2>文案（{@code 角色升级文案.txt} 收容生物段 + lang role_29）</h2>
 * <pre>
 * 主动：立刻将被动效果的属性变为最大值。
 * 被动：攻击力+1，护甲值+2。每次进入星斗场都会随机一次属性：攻击力±2，护甲值±2。
 * 潜能突破：骰点为1时获得一层印记，上限1。任意攻方回合最终骰6时，目标基础与牌防为0，保留骰防。
 *          开启主动技能时立刻获得一层印记。
 * 印记：该角色专属，持有时星斗场中作为攻方时第一轮骰点必为6，之后层数-1。
 * </pre>
 *
 * <h2>三层各接在哪</h2>
 * <table border="1">
 *   <caption>本类 + 关联类</caption>
 *   <tr><th>层</th><th>效果</th><th>落点</th></tr>
 *   <tr><td>主动</td><td>把被动随机属性拉满（攻+2/护甲+2）+ 得一层印记 + 冷却</td>
 *       <td>本类 {@link #onActive} → {@link ContainmentPassiveEvents#maxOut} +
 *           {@link RoleSeals#add KEY_CONTAIN}</td></tr>
 *   <tr><td>被动·基础属性</td><td>攻 +1 / 护甲 +2（常驻）</td>
 *       <td>{@link ContainmentPassiveEvents#refresh}（RoleBonuses.refresh 转调）</td></tr>
 *   <tr><td>被动·随机 ±2</td><td>每次进入星斗场随机 攻/甲 各 ±2</td>
 *       <td>{@link ContainmentPassiveEvents#onArenaStart} 写 NBT →
 *           {@code ArenaBattle#applyChipBuffs} 读</td></tr>
 *   <tr><td>潜能·骰1得印记</td><td>骰点为 1 时 +1 层印记（上限 1）</td>
 *       <td>{@link #onDicePoint}（由 {@code EffectCards#onDicePoint} 转调）</td></tr>
 *   <tr><td>潜能·骰6破防</td><td>任意攻方回合最终骰点6 → 基础防与牌防为0，保留防御骰</td>
 *       <td>{@link #isDefenseBroken}，由本轮DefenseBreakdown冻结</td></tr>
 *   <tr><td>印记·首轮必 6</td><td>持印记作为攻方时首轮骰点必为 6，之后层数 -1</td>
 *       <td>{@link #forceFirstRoundSixIfSigil}（由 {@code ArenaBattle#rollAttacker} 转调）</td></tr>
 *   <tr><td>印记·死亡清零</td><td>死亡失去印记</td>
 *       <td>{@link ContainmentSigilEvents#onDeath}</td></tr>
 * </table>
 *
 * <h2>冷却口径</h2>
 *
 * <p>{@link Skills#cooldownOf(int)} 入参是 <b>1 起算</b>角色编号，收容生物默认 120s → 传
 * {@link ContainmentPassiveEvents#ROLE_CONTAINMENT}{@code = 29}（与注册用的 0 起算索引 28 不同口径）。</p>
 */
public final class ContainmentSkillAdapter implements RoleSkill {

    @Override
    public boolean onActive(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        // ① 「立刻将被动效果的属性变为最大值」= 随机偏移定格为 攻+2 / 护甲+2。
        ContainmentPassiveEvents.maxOut(player);
        // ② 开启主动 → 立刻获得一层印记（上限 1；已有则 add 钳住不变）。
        RoleSeals.add(player, RoleSeals.KEY_CONTAIN, 1, RoleSeals.CONTAIN_CAP);
        // 印记变化 → 推 HUD。
        ChipLayerSync.push(player);
        // ③ 筹码「释放技能」阶段（排在 startCooldown 之前）。
        ChipEngine.dispatchSkillCast(player, null);
        // ④ 主动冷却（默认 120s，走 RoleSkills.startCooldown）。
        int cd = Math.max(1, Skills.cooldownOf(ContainmentPassiveEvents.ROLE_CONTAINMENT));
        RoleSkills.startCooldown(player, cd * 20, cd * 20);
        DiceGameMod.LOGGER.info("[技能] 收容生物 {} 主动：被动属性拉满（攻+{}、护甲+{}）+ 1 层印记（冷却 {}s）",
                player.getName().getString(), ContainmentPassiveEvents.MAX_OFFSET,
                ContainmentPassiveEvents.MAX_OFFSET, cd);
        return true;
    }

    // ------------------------------------------------------------------
    // 潜能·骰点为 1 → 得一层印记（EffectCards#onDicePoint 转调）
    // ------------------------------------------------------------------

    /**
     * 骰点回调（攻守骰、地块骰均经 {@code EffectCards#onDicePoint} 进入这里）。
     *
     * <p>只有「本人是收容生物 + 已突破潜能 + 骰点 = 1」时获得 1 层印记（上限 1）。</p>
     */
    public static void onDicePoint(ServerPlayer player, int value) {
        if (player == null || value != 1) {
            return;
        }
        if (!ContainmentPassiveEvents.isContainment(player) || !RoleState.potential(player)) {
            return;
        }
        int now = RoleSeals.add(player, RoleSeals.KEY_CONTAIN, 1, RoleSeals.CONTAIN_CAP);
        ChipLayerSync.push(player);
        DiceGameMod.LOGGER.info("[技能] 收容生物 {} 潜能：骰点 1 → 获得印记（现 {} 层）",
                player.getName().getString(), now);
    }

    // ------------------------------------------------------------------
    // 印记·持有时作为攻方首轮骰点必为 6，之后层数 -1
    //     （ArenaBattle#rollAttacker 在真实骰点后、最终赋值前转调）
    // ------------------------------------------------------------------

    /**
     * 若本轮攻方是持印记的收容生物（且这是第 1 轮），把首轮骰点强制为 6，并扣 1 层印记。
     *
     * @param attacker 本轮攻方实体
     * @param round    当前轮次（1 = 首轮）
     * @param dice     攻方已掷出的骰点
     * @return 覆盖后的骰点（未触发时原样返回）
     */
    public static int forceFirstRoundSixIfSigil(ServerPlayer attacker, int round, int dice) {
        if (attacker == null || round != 1 || !ContainmentPassiveEvents.isContainment(attacker)) {
            return dice;
        }
        if (RoleSeals.get(attacker, RoleSeals.KEY_CONTAIN) <= 0) {
            return dice;
        }
        // 消耗 1 层印记（「之后层数-1」）。
        RoleSeals.add(attacker, RoleSeals.KEY_CONTAIN, -1, RoleSeals.CONTAIN_CAP);
        ChipLayerSync.push(attacker);
        DiceGameMod.LOGGER.info("[技能] 收容生物 {} 印记生效：作为攻方首轮骰点强制 6（原 {}），印记 -1",
                attacker.getName().getString(), dice);
        return 6;
    }

    /**
     * 任意攻方回合的最终骰6触发破防。只返回本轮事实，不写守方NBT、不消费印记。
     * DefenseBreakdown据此清基础与牌防、保留防御骰；首轮强制6仍由独立入口消费印记。
     */
    public static boolean isDefenseBroken(net.minecraft.world.entity.LivingEntity attacker, int attackerDice) {
        return attackerDice == 6 && attacker instanceof ServerPlayer player
                && ContainmentPassiveEvents.isContainment(player) && RoleState.potential(player);
    }
}
