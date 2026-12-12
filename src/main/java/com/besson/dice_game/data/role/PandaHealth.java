package com.besson.dice_game.data.role;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.data.RoleSeals;

/**
 * role_08 好吃熊猫 · 被动①「生命上限 +2」的<b>属性修饰符</b>管理。
 *
 * <h2>为什么单独一个类，而不是塞进 {@link com.besson.dice_game.data.RoleBonuses}</h2>
 *
 * <p>{@code RoleBonuses} 管的是「<b>技能卡等级</b>带来的固定加成」（按等级查表、每次先摘后挂、幂等）。
 * 熊猫的生命上限是「<b>每用一张美食牌 +2</b>」的<b>动态累积值</b>——它不由等级驱动，也不在等级表里，
 * 而是存技能卡的 {@link RoleSeals#KEY_PANDA_HP}。两者的数据源不同，硬塞进同一张静态表会让
 * {@code refresh} 的「按等级重算」语义被污染（等级没变时也可能因为累积值变了而需要重挂）。
 * 所以熊猫用<b>独立修饰符 id</b> + 独立的 {@link #refresh}，只在「累积值变化」或「角色状态变化」时重挂。</p>
 *
 * <h2>修饰符 id</h2>
 *
 * <p>{@code dice_game:panda_max_health}，与等级加成用的 {@code skill_health} 分开：
 * 二者叠加（等级给的生命上限 + 熊猫累积的生命上限同时生效），互不覆盖。</p>
 *
 * <h2>挂 / 摘（幂等）</h2>
 *
 * <ul>
 *   <li>{@link #refresh}：先按 id 移除、再按当前累积值重挂（数值 0 时只移除不挂）。</li>
 *   <li>累积值变化时（用牌 → +2）由 {@link PandaSkillAdapter#onCardUsed} 调一次 {@link #refresh}。</li>
 *   <li>装备 / 卸下技能卡：由 {@link com.besson.dice_game.data.RoleBonuses#refresh} /
 *       {@link com.besson.dice_game.data.RoleBonuses#clear} 末尾转调，覆盖所有入口。</li>
 * </ul>
 *
 * <h2>为什么用 {@code addPermanentModifier}</h2>
 *
 * <p>与 {@code RoleBonuses} / 修女不同——熊猫的生命上限是<b>永久成长</b>（文案「数据记录至该技能卡」），
 * 玩家下线再登录必须还在。permanent 写进属性 NBT，登录后 {@code RoleBonuses.refresh} 会立刻按卡上的
 * 累积值重挂，所以「存档时满上限 → 读档后立即纠正」不会丢。transient 则会读档丢失。</p>
 *
 * <p><b>⚠ MAX_HEALTH 的 {@code 1024} 上限</b>：原版 {@code Attributes.MAX_HEALTH} 的
 * {@code sanitizeValue} 会把最终值夹到 {@code [1, 1024]}。所以累积 +2 超过该值后，<b>修饰符仍挂上去，
 * 但实际生效被引擎夹顶</b>——这是原版行为，不在这里额外处理（免得「层数看着涨、面板不涨」二义来源）。
 * 真实对局几乎不可能用满 512 张美食牌，此顶仅作说明。</p>
 */
public final class PandaHealth {

    /** MAX_HEALTH 上熊猫累积生命上限的修饰符 id（与等级加成的 {@code skill_health} 分开）。 */
    private static final ResourceLocation ID_PANDA_HEALTH =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "panda_max_health");

    /** 原版 MAX_HEALTH 的硬顶（{@code net.minecraft.world.entity.ai.attributes.Attributes} 的 clamp）。 */
    public static final double MAX_HEALTH_ENGINE_CAP = 1024.0D;

    private PandaHealth() {
    }

    /**
     * 按技能卡上的累积值（{@link RoleSeals#KEY_PANDA_HP}）重挂 MAX_HEALTH 修饰符（幂等）。
     *
     * <p>非熊猫（或没装备卡）累积值恒 0 → 只摘不挂。所以卸卡、换角色时调它也安全。</p>
     */
    public static void refresh(ServerPlayer player) {
        if (player == null) {
            return;
        }
        AttributeInstance inst = player.getAttribute(Attributes.MAX_HEALTH);
        if (inst == null) {
            return;
        }
        inst.removeModifier(ID_PANDA_HEALTH);
        double amount = bonus(player);
        if (amount > 1.0E-6D) {
            inst.addPermanentModifier(new AttributeModifier(
                    ID_PANDA_HEALTH, amount, AttributeModifier.Operation.ADD_VALUE));
        }
        // 摘掉修饰符后若当前血量超过新上限，钳回上限（与原版 setHealth 的 clamp 一致）
        if (player.getHealth() > player.getMaxHealth()) {
            player.setHealth(player.getMaxHealth());
        }
    }

    /**
     * 当前累积的生命上限加成（{@link RoleSeals#KEY_PANDA_HP}）。
     *
     * <p>非熊猫一律返回 0：印记存在卡上，但这里再判一次角色，避免「别的卡被复制带上这个键」时
     * 把生命上限泄露给非熊猫（与 {@code NinjaSkillAdapter.damageBonus} 同口径）。</p>
     */
    public static double bonus(ServerPlayer player) {
        if (!PandaSkillAdapter.isPanda(player)) {
            return 0.0D;
        }
        int stored = RoleSeals.get(player, RoleSeals.KEY_PANDA_HP);
        return Math.min(RoleSeals.PANDA_HP_CAP, stored);
    }
}
