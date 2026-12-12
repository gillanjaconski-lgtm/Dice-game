package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.data.RoleState;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * role_24 蛟龙<b>被动 / 潜能</b>的攻击力属性修饰符管理。
 *
 * <h2>文案（{@code 角色升级文案.txt:111-114}）</h2>
 * <pre>
 * 被动："蓄势"层数≥8层后，攻击力+4。
 * 潜能突破：每有一层"蓄势"，使自身攻击力+1%。
 * </pre>
 *
 * <h2>用户裁定（2026-11-17 & 2026-11-19）</h2>
 *
 * <p>攻击力增加类说明只要没说「星斗场内/决斗时」，均直接加到原版 {@link Attributes#ATTACK_DAMAGE}，
 * <b>普通近战同样生效</b>。蛟龙被动 +4 与潜能 +1%/层都是直接加到原版攻击力。</p>
 *
 * <h2>两条独立修饰符，互不冲突</h2>
 *
 * <table border="1">
 *   <caption>两条修饰符</caption>
 *   <tr><th>来源</th><th>id</th><th>数值</th><th>Operation</th></tr>
 *   <tr><td>被动「蓄势≥8 层 +4」</td>
 *       <td>{@code jiaolong_passive_attack}</td><td>+4.0（固定，不随层数涨）</td>
 *       <td>{@link AttributeModifier.Operation#ADD_VALUE}</td></tr>
 *   <tr><td>潜能「每层 +1% 攻」</td>
 *       <td>{@code jiaolong_potential_attack}</td><td>层数 × 0.01</td>
 *       <td>{@link AttributeModifier.Operation#ADD_MULTIPLIED_TOTAL}</td></tr>
 * </table>
 *
 * <h2>百分比为什么用 {@code ADD_MULTIPLIED_TOTAL}</h2>
 *
 * <p>照抄本项目既有百分比攻击力口径：吸血鬼被动「攻击力 +30%」在
 * {@code combat/HalfHpAttribute} 用 {@link AttributeModifier.Operation#ADD_MULTIPLIED_TOTAL}
 * 传 {@code 0.30}（「攻击力这一项的总和 ×1.3」）。蛟龙「每层 +1%」同口径：
 * 蓄势 N 层 → {@code ADD_MULTIPLIED_TOTAL} 传 {@code N × 0.01}（即总值 ×(1+N%)）。</p>
 *
 * <h2>挂 / 摘时机（照抄 {@code NunPassiveAttribute} / {@code HalfHpAttribute}）</h2>
 *
 * <ul>
 *   <li>蓄势层数变化（主动技能后）→ {@link #refresh}；</li>
 *   <li>装卡 / 登录 / 重生 / 换维度 / 升级 / 突破 → {@code RoleBonuses#refresh} 末尾转调 {@link #refresh}；</li>
 *   <li>卸卡 → {@code RoleBonuses#clear} 末尾转调 {@link #clear}。</li>
 * </ul>
 *
 * <p>用 {@code addPermanentModifier}（写 NBT），与 {@code NunPassiveAttribute} /
 * {@code ChipPassives} 一致；登录时 {@link #refresh} 兜住残留（非蛟龙 / 层数已变 → 只摘不挂）。</p>
 *
 * <p><b>⚠ 幂等</b>：先按固定 id 移除再按需重挂。{@code AttributeInstance#addModifier}
 * 遇同 id 已存在会抛异常，所以「先摘后挂」是硬的实现约束。</p>
 */
public final class JiaolongPassiveEvents {

    /** 被动固定值加成（蓄势 ≥ 8 层时的 +4）的修饰符 id。 */
    public static final ResourceLocation ID_PASSIVE =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "jiaolong_passive_attack");

    /** 潜能百分比加成（每层 +1% 攻）的修饰符 id。 */
    public static final ResourceLocation ID_POTENTIAL =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "jiaolong_potential_attack");

    private JiaolongPassiveEvents() {
    }

    /**
     * 按当前蓄势层数重算两条攻击力修饰符（幂等）。
     *
     * <p>无条件调用即可：非蛟龙 / 层数不足 / 未突破潜能都会走到「只摘不挂」分支。</p>
     */
    public static void refresh(ServerPlayer player) {
        if (player == null || player.isRemoved()) {
            return;
        }
        AttributeInstance inst = player.getAttribute(Attributes.ATTACK_DAMAGE);
        if (inst == null) {
            return;
        }
        // 先摘（addModifier 遇同 id 已存在会抛异常，必须先去后加）。
        inst.removeModifier(ID_PASSIVE);
        inst.removeModifier(ID_POTENTIAL);

        if (!JiaolongSkillAdapter.isJiaolong(player)) {
            return;
        }
        int xushi = JiaolongSkillAdapter.xushi(player);

        // 被动：蓄势 ≥ 8 层 → 固定 +4（不随层数涨）。
        if (xushi >= JiaolongSkillAdapter.PASSIVE_THRESHOLD) {
            inst.addPermanentModifier(new AttributeModifier(
                    ID_PASSIVE, JiaolongSkillAdapter.PASSIVE_ATK_FLAT,
                    AttributeModifier.Operation.ADD_VALUE));
        }
        // 潜能：突破且层数 > 0 → 每层 +1%（ADD_MULTIPLIED_TOTAL，总值 ×(1+N%)）。
        if (RoleState.potential(player) && xushi > 0) {
            double percent = xushi * JiaolongSkillAdapter.POTENTIAL_PER_LAYER;
            inst.addPermanentModifier(new AttributeModifier(
                    ID_POTENTIAL, percent, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
    }

    /** 摘掉两条修饰符（卸卡 / 非蛟龙时调）。 */
    public static void clear(ServerPlayer player) {
        if (player == null) {
            return;
        }
        AttributeInstance inst = player.getAttribute(Attributes.ATTACK_DAMAGE);
        if (inst != null) {
            inst.removeModifier(ID_PASSIVE);
            inst.removeModifier(ID_POTENTIAL);
        }
    }
}
