package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.EffectCards;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.RoleSeals;
import com.besson.dice_game.data.RoleState;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;

/**
 * role_24 蛟龙：三层技能实装（2026-11-19，从零实装）。
 *
 * <h2>文案（{@code 角色升级文案.txt:111-114}，以 txt 为准）</h2>
 * <pre>
 * 蛟龙：
 * 主动：使自身24米范围内玩家获得1张随机卡牌和60s力量1，并使自身获得一层"蓄势"。
 *      技能开启时范围内每有一名玩家，使获得的"蓄势"层数+1。
 * 被动："蓄势"层数≥8层后，攻击力+4。
 * 潜能突破：每有一层"蓄势"，使自身攻击力+1%。
 * </pre>
 *
 * <h2>三层各接在哪</h2>
 *
 * <table border="1">
 *   <caption>本类 + 关联类</caption>
 *   <tr><th>层</th><th>效果</th><th>落点</th></tr>
 *   <tr><td>主动</td>
 *       <td>24 格内玩家（<b>含自己</b>）各得 1 张随机卡 + 60s 力量 I；自身蓄势 += 1 + 范围内玩家数</td>
 *       <td>本类 {@link #onActive}</td></tr>
 *   <tr><td>被动</td><td>蓄势 ≥ 8 层 → 攻击力 +4（固定）</td>
 *       <td>{@link JiaolongPassiveEvents#refresh}（ATTACK_DAMAGE 修饰符）</td></tr>
 *   <tr><td>潜能</td><td>每层蓄势 → 攻击力 +1%</td>
 *       <td>{@link JiaolongPassiveEvents#refresh}（ATTACK_DAMAGE 修饰符）</td></tr>
 * </table>
 *
 * <h2>「力量1」= amplifier 0</h2>
 *
 * <p>项目惯例（见 {@code VampireSkillAdapter#STRENGTH_AMPLIFIER} 注释）：文案「力量1」
 * = {@link MobEffects#DAMAGE_BOOST} 的 <b>amplifier 0</b>（等级 I，+3 攻）。写成 1 会变成力量 II。</p>
 *
 * <h2>蓄势层数（用户确认 2026-11-19）</h2>
 *
 * <p><b>死亡不清零、卸卡清零、绑定技能卡</b>（存技能卡 {@code ROLE_SEALS} 组件）、<b>无上限</b>。
 * 读写见 {@link RoleSeals#jiaolongXushi} / {@link RoleSeals#setJiaolongXushi}。</p>
 *
 * <h2>主动的「范围内每有一名玩家 +1 层」口径</h2>
 *
 * <p>文案两句话：①「使自身获得一层蓄势」②「技能开启时范围内每有一名玩家，使获得的蓄势层数+1」。
 * <b>两套口径不同（用户 2026-11-19 确认）</b>：</p>
 *
 * <ul>
 *   <li><b>随机卡 + 60s 力量 I 的目标</b>：24 格内玩家<b>含自己</b>（自己也得卡、也得力量 I）。</li>
 *   <li><b>蓄势增量的「每有一名玩家」计数</b>：<b>不含自己</b>，只数范围内的<b>其他</b>玩家。</li>
 * </ul>
 *
 * <p>{@code 蓄势增量 = 1（基础）+ 范围内其他玩家数}。单人独处（范围内只有自己）→ 蓄势 +1。</p>
 */
public final class JiaolongSkillAdapter implements RoleSkill {

    /** 蛟龙在 {@code RoleCards} 里的编号（<b>1 起算</b>），与 {@code Skills} 配置键同源。 */
    public static final int ROLE_JIAOLONG = 24;        // 1 起算文案编号

    /** 主动影响半径（格）：24 格。 */
    public static final int ACTIVE_RADIUS = 24;

    /** 力量 I 持续时长（秒）。 */
    public static final int STRENGTH_SECONDS = 60;

    /** 被动触发阈值：蓄势 ≥ 8 层。 */
    public static final int PASSIVE_THRESHOLD = 8;

    /** 被动固定攻击力加成（蓄势 ≥ 8 层时的 +4）。 */
    public static final int PASSIVE_ATK_FLAT = 4;

    /** 潜能：每层蓄势使攻击力 +1%（0.01）。 */
    public static final double POTENTIAL_PER_LAYER = 0.01D;

    /**
     * 「力量1」的 amplifier = <b>0</b>（等级 I，+3 攻击力）。
     *
     * <p>⚠ 文案的「1」是等级不是 amplifier；写成 1 会变成力量 II。与 {@code VampireSkillAdapter} 同口径。</p>
     */
    public static final int STRENGTH_AMPLIFIER = 0;

    @Override
    public boolean onActive(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        // ① 收集自身 24 格内所有玩家（含自己）。
        //    用 server.getPlayerList().getPlayers() 过滤 distanceTo <= 24 最稳（含自己、同维度）。
        //    文案「24格内」= 同维度范围，serverLevel 的玩家天然同维度。
        java.util.List<ServerPlayer> inRange = new java.util.ArrayList<>();
        if (player.getServer() != null) {
            for (ServerPlayer p : player.getServer().getPlayerList().getPlayers()) {
                if (p == null || !p.isAlive() || p.isRemoved()) {
                    continue;
                }
                // 同一维度 + 距离 <= 24（含自己：distanceTo(self)=0）。
                if (p.level() == player.level()
                        && p.distanceTo(player) <= (double) ACTIVE_RADIUS) {
                    inRange.add(p);
                }
            }
        }
        // 兜底：若列表里没有自己（极少数情况），仍把自己纳入，保证「含自己」。
        if (!inRange.contains(player)) {
            inRange.add(player);
        }

        // ② 对每个目标玩家（含自己）：给 1 张随机卡牌 + 60s 力量 I。
        int ticks = STRENGTH_SECONDS * 20;
        for (ServerPlayer p : inRange) {
            EffectCards.giveRandomCard(p);
            p.addEffect(new MobEffectInstance(
                    MobEffects.DAMAGE_BOOST, ticks, STRENGTH_AMPLIFIER, false, true, true));
        }

        // ③ 蓄势增量 = 1（基础层）+ 范围内【其他】玩家数（不含自己）。
        //    用户 2026-11-19 纠正：「每有一名玩家 +1 层」的计数<b>不含自己</b>，
        //    而发牌 / 力量 I 的目标仍<b>含自己</b>。两者是两套口径。
        //    例：只有自己 → 蓄势 +1；自己 + 2 名其他玩家 → 蓄势 +1+2 = 3。
        int otherPlayers = 0;
        for (ServerPlayer p : inRange) {
            if (p != player) {
                otherPlayers++;
            }
        }
        int gain = 1 + otherPlayers;

        // ④ 加蓄势（无上限，物理闸 RoleSeals.MAX_LAYERS）。
        int now = RoleSeals.add(player, RoleSeals.KEY_JIAOLONG_XUSHI, gain, RoleSeals.MAX_LAYERS);

        // ⑤ 层数变了 → 刷新攻击力修饰符（被动 +4 / 潜能每层 +1%）。
        JiaolongPassiveEvents.refresh(player);

        // ⑥ 筹码 S2「释放技能」阶段——必须排在 startCooldown 之前（潮涌引擎要减刚挂上的冷却）。
        ChipEngine.dispatchSkillCast(player, null);

        // ⑦ 效果已落地 → 写主动冷却（120s，与其他技能卡一致走 RoleSkills.startCooldown）。
        int cd = Math.max(1, Skills.cooldownOf(ROLE_JIAOLONG));
        RoleSkills.startCooldown(player, cd * 20, cd * 20);

        DiceGameMod.LOGGER.info(
                "[技能] 蛟龙 {} 主动：{} 名玩家（含自己）各得 1 随机卡 + 力量I {}s；蓄势 +{}（基础1+其他{}）→ {}（冷却 {}s）",
                player.getName().getString(), inRange.size(), STRENGTH_SECONDS,
                gain, otherPlayers, now, cd);
        return true;
    }

    /** 当前蓄势层数（读技能卡；非蛟龙恒 0）。 */
    public static int xushi(ServerPlayer player) {
        if (!isJiaolong(player)) {
            return 0;
        }
        return RoleSeals.jiaolongXushi(player);
    }

    /** 这个玩家当前装备的是不是蛟龙（role_24）的技能卡。 */
    public static boolean isJiaolong(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_JIAOLONG;
    }
}
