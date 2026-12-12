package com.besson.dice_game.data.role;

import net.minecraft.server.level.ServerPlayer;

/**
 * 一张技能卡的三个技能层（与 {@code CardEffect}/{@code TileAction} 同构）。
 *
 * <p>用 default 方法而非抽象方法：多数角色只实现其中一两层，
 * 未实现层留空即「无效果」，不必写空实现。</p>
 *
 * <p><b>注册约定</b>：用 {@link RoleSkillRegistry#register(int, RoleSkill)}，
 * 索引与 {@code RoleCards} 一致（<b>0 = role_01</b>）。</p>
 */
public interface RoleSkill {

    /** 主动技能（按 T 键触发）。返回 {@code false} = 未生效，不扣冷却。 */
    default boolean onActive(ServerPlayer player) {
        return false;
    }

    /** 被动技能（常驻）。由 {@code RoleBonuses} 或相关钩子在需要时查询。 */
    default void onPassive(ServerPlayer player) {
    }

    /** 潜能突破（满级解锁）。 */
    default void onPotential(ServerPlayer player) {
    }

    /**
     * 副技能（潜能突破解锁）。由 {@code RoleSkills#use} 在「主动冷却中」按 T 时派发。
     *
     * <p>与枪匠 {@code GunsmithBreak} 的触发口径一致：主动冷却中再按 T = 走副技能。
     * 未实现（返回 {@code false}）= 没有副技能，本张卡冷却中按 T 仍只是「技能冷却中」提示。</p>
     *
     * @return {@code true} = 副技能已施放（调用方不要再弹「技能冷却中」提示）
     */
    default boolean onSub(ServerPlayer player) {
        return false;
    }
}
