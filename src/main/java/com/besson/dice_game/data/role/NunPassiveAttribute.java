package com.besson.dice_game.data.role;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

import com.besson.dice_game.DiceGameMod;

/**
 * 修女（role_02）被动的属性修饰符管理：<b>生命为满时 {@code ATTACK_DAMAGE} +4</b>。
 *
 * <h2>为什么必须改属性，而不是只加星斗场面板</h2>
 *
 * <p>文案（{@code 用户素材文件\星光竞技场材质记录\角色卡\角色升级文案.txt:199}）：
 * 「被动：生命为满时，攻击力+4。」</p>
 *
 * <p>2026-11-17 用户明确要求<b>「修女被动要原版近战也加的」</b>。原先的实现是把 +4 接在
 * {@code ArenaBattle#applyChipBuffs} 的 {@code st.atkAtk} 上 —— 那只影响星斗场结算与面板，
 * 原版左键近战（读实体 {@code ATTACK_DAMAGE}）完全拿不到。所以改成挂
 * {@link Attributes#ATTACK_DAMAGE} 的修饰符：属性一改，原版近战、星斗场面板、
 * {@code ArenaStats.capture} 的进场快照三处<b>同时</b>生效，口径只剩一处。</p>
 *
 * <p>因此 {@code ArenaBattle} 里原先的 {@code st.atkAtk += rolePassiveAttack(...)} 必须删掉，
 * 否则属性 +4 与面板 +4 会叠加成 +8。</p>
 *
 * <h2>为什么是纯事件驱动，没有 tick 兜底</h2>
 *
 * <p>满血 ⇄ 不满血 的状态切换只有两个方向：</p>
 *
 * <table border="1">
 *   <caption>状态机</caption>
 *   <tr><th>当前状态</th><th>能改变状态的时机</th><th>有事件吗</th></tr>
 *   <tr><td><b>满血</b></td><td>受伤</td><td>有（{@code LivingDamageEvent}）</td></tr>
 *   <tr><td><b>不满血</b></td><td>回满</td>
 *       <td>有（{@code LivingHealEvent}）—— {@code LivingEntity.heal()} 自带事件钩子，
 *           而 {@code FoodData} 回血走的正是 {@code heal()}</td></tr>
 * </table>
 *
 * <p>两个方向都有事件，所以不需要「每 N tick 轮询在线玩家」的兜底。早先版本按用户最初的
 * 设想做过 60 tick 兜底，2026-11-17 用户提出「重登时立刻检测一次不是更省」后核实：
 * 确实更省 —— 兜底原本只为了兜住「绕过 {@code heal()} 的直接 {@code setHealth}」，
 * 而那几处可以在调用点各补一次 {@link #refresh}，代价远低于每 3 秒全服轮询。</p>
 *
 * <p><b>⚠ 这个方案唯一的维护成本</b>：以后新增任何「把不满血直接写成满血」的
 * {@code setHealth} 代码，必须同样补一次 {@link #refresh}。目前需要补的只有两处，
 * 已在调用点标注：{@code ChipLethalGuard#afterTotemUse}（不死图腾回满，已改用
 * {@code heal()} 走事件，末尾仍补一次兜底）与 {@code ArenaStats#release}
 * （离场时直接 {@code setHealth} 写回血量）。
 * 「钳到上限以下」与「设为 0」不产生「不满 → 满」的转换，不需要补。</p>
 *
 * <h2>为什么用 {@code addPermanentModifier}（写 NBT）而不是 transient</h2>
 *
 * <p>两种写法的失效模式：</p>
 *
 * <table border="1">
 *   <caption>修饰符类型对比</caption>
 *   <tr><th>写法</th><th>满血存档 → 不满血读档</th><th>满血存档 → 满血读档</th></tr>
 *   <tr><td>{@code addPermanentModifier}</td>
 *       <td>残留 +4，<b>登录时立刻纠正</b>（{@code NunPassiveEvents#onLogin}）</td><td>正确</td></tr>
 *   <tr><td>{@code addTransientModifier}</td>
 *       <td>正确</td><td><b>+4 丢失，且可能永久补不回来</b></td></tr>
 * </table>
 *
 * <p>transient 的第二种情况是<b>永久失效</b>级风险：重登后修饰符丢失，而玩家是满血 ——
 * 若只在「不满血」时才重挂，就永远等不到一次刷新，只能指望登录钩子一次不漏。
 * 相比之下 permanent 的偏差只是一个「血量与攻击力短暂不同步」的显示层问题，
 * 而且用户 2026-11-17 已裁定「影响不大，受伤/回血触发监测就会重置为正确判定」。</p>
 *
 * <p>所以选 permanent，与 {@code ChipPassives} / {@code RoleBonuses} 的写法保持一致。
 * 登录钩子现在是纠正残留的那一道，不是「唯一依赖」。</p>
 *
 * <h2>幂等</h2>
 *
 * <p>先按固定 id {@link #MODIFIER_ID} 移除再按需重挂，与 {@code ChipPassives#refresh}
 * 完全同款，重复调用不会叠加。</p>
 */
public final class NunPassiveAttribute {

    /**
     * 属性修饰符的固定 id（幂等移除用）。
     *
     * <p>前缀 {@code nun_} 与技能卡等级的 {@code skill_attack}、筹码的
     * {@code chip_<id>_<n>} 完全隔离 —— 否则会互相摘掉对方的修饰符。</p>
     */
    public static final ResourceLocation MODIFIER_ID =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "nun_full_hp_attack");

    /** 满血时的攻击力加成（与 {@link NunSkillAdapter#FULL_HP_ATTACK_BONUS} 同源，只留一处数值）。 */
    public static final double BONUS = NunSkillAdapter.FULL_HP_ATTACK_BONUS;

    private NunPassiveAttribute() {
    }

    /**
     * 按当前状态重算（幂等）。
     *
     * <p>先移除再按需添加 —— 与 {@code ChipPassives#refresh} 同款写法。
     * 非修女、不满血、没装卡都会走到「只移除」的分支，所以本方法可以无条件调用。</p>
     */
    public static void refresh(ServerPlayer player) {
        if (player == null) {
            return;
        }
        AttributeInstance inst = player.getAttribute(Attributes.ATTACK_DAMAGE);
        if (inst == null) {
            return;
        }
        inst.removeModifier(MODIFIER_ID);
        if (NunSkillAdapter.isNun(player) && NunSkillAdapter.isFullHp(player)) {
            inst.addPermanentModifier(new AttributeModifier(
                    MODIFIER_ID, BONUS, AttributeModifier.Operation.ADD_VALUE));
        }
    }

    /** 移除修饰符（非修女 / 卸卡 / 卸下时调）。 */
    public static void clear(ServerPlayer player) {
        if (player == null) {
            return;
        }
        AttributeInstance inst = player.getAttribute(Attributes.ATTACK_DAMAGE);
        if (inst != null) {
            inst.removeModifier(MODIFIER_ID);
        }
    }
}
