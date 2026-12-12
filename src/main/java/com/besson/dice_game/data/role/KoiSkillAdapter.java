package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.CardDefs;
import com.besson.dice_game.card.EffectCards;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.chip.layer.ChipLayerSync;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.RoleSeals;
import com.besson.dice_game.data.RoleState;

import net.minecraft.server.level.ServerPlayer;

/**
 * role_30 锦鲤：三层技能实装（2026-11-19，从零实装）。
 *
 * <h2>文案（{@code 角色升级文案.txt} 锦鲤段）</h2>
 * <pre>
 * 主动：获得一张效果牌「酒」和一层反击。
 * 被动：每次使用「酒」获得 1 层印记「龙鳞」，最高 4 层。死亡后层数归零。
 *       「醉意」：每层通过常驻属性使攻击力 +5%，独立减伤 +4%，满层额外使决斗能量槽上限 +2。
 *       「酒」：恢复 2 饱食度，2 生命，获得 30s 力量 2 和迅捷 2。
 * 潜能突破：生命低于 25% 时，决斗造成的最终伤害额外 +25%。
 * </pre>
 *
 * <h2>三层各接在哪</h2>
 *
 * <table border="1">
 *   <caption>本类 + 关联类</caption>
 *   <tr><th>层</th><th>效果</th><th>落点</th></tr>
 *   <tr><td>主动</td><td>给「酒」牌 + 1 层反击（{@code Counters}）+ 技能冷却</td>
 *       <td>本类 {@link #onActive}</td></tr>
 *   <tr><td>被动·龙鳞写入</td><td>每次「使用」酒 → 龙鳞 +1（上限 4）</td>
 *       <td>{@code EffectCards#commitUse}（锦鲤接线）</td></tr>
 *   <tr><td>被动·龙鳞=减伤</td><td>每层减伤 +4%（独立乘数 1−koiReduction）</td>
 *       <td>已接：{@code ArenaBattle#computeDamage} / {@code SilentDuel} / {@code ChaseEngine}</td></tr>
 *   <tr><td>被动·龙鳞=攻击</td><td>每层攻击 +5%</td>
 *       <td>{@link KoiPassiveEvents#refresh}（唯一ATTACK_DAMAGE聚合属性，原版与战斗共享）</td></tr>
 *   <tr><td>被动·龙鳞=能量</td><td>满 4 层 → 决斗能量上限 +2</td>
 *       <td>{@code ArenaBattle#energyMaxOf}</td></tr>
 *   <tr><td>被动·龙鳞=死亡清零</td><td>死亡后龙鳞 + 反击印记归零</td>
 *       <td>{@link KoiPassiveEvents#onDeath}</td></tr>
 *   <tr><td>潜能</td><td>生命 &lt; 25% 时决斗终伤 ×1.25</td>
 *       <td>{@code ArenaBattle#computeDamage}（独立乘数）</td></tr>
 * </table>
 *
 * <h2>冷却口径</h2>
 * <p>{@link Skills#cooldownOf(int)} 的入参是 <b>1 起算</b>的角色编号（与配置 {@code role_30} 同源），
 * 所以这里传 {@link RoleSeals#ROLE_KOI}{@code = 30}，与 {@code RoleSkillRegistry} 注册用的
 * 0 起算索引 29 不是同一个口径（注册用 {@code register(29, ...)}）。默认 120s，×20 转 tick。
 */
public final class KoiSkillAdapter implements RoleSkill {

    @Override
    public boolean onActive(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        // ① 获得一张效果牌「酒」。
        EffectCards.giveCard(player, CardDefs.NS + "wine");
        // ② 获得一层反击（★ 2026-12 统一：反击资源一律走玩家持久化 NBT 的 Counters，
        //    与酒葫芦「酒」的 Counters.add(player, 1) 完全同一口径，不再写技能卡上的 KEY_COUNTER）。
        com.besson.dice_game.data.Counters.add(player, 1);
        // 层数/印记变化 → 推 HUD（Counters.add 内部已 push，这里保留一次幂等调用）。
        ChipLayerSync.push(player);
        // ③ 筹码 S2「释放技能」阶段——排在 startCooldown 之前（潮涌引擎要减刚挂上的冷却）。
        ChipEngine.dispatchSkillCast(player, null);
        // ④ 主动冷却（默认 120s，走 RoleSkills.startCooldown）。
        int cd = Math.max(1, Skills.cooldownOf(RoleSeals.ROLE_KOI));
        RoleSkills.startCooldown(player, cd * 20, cd * 20);
        DiceGameMod.LOGGER.info("[技能] 锦鲤 {} 主动：获得「酒」+ 1 层反击（冷却 {}s）",
                player.getName().getString(), cd);
        return true;
    }

    /** 这个玩家当前装备的是不是锦鲤（role_30）的技能卡。 */
    public static boolean isKoi(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == RoleSeals.ROLE_KOI;
    }
}
