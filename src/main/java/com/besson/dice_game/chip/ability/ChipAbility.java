package com.besson.dice_game.chip.ability;

/**
 * 一条筹码能力（Artifacts {@code EquipmentAbility} 的移植：能力是数据，不是物品子类）。
 *
 * <p>实现类只做「读到上下文 → 写上下文」，不直接改世界；
 * 由 {@link ChipEngine} 在对应阶段统一派发，伤害类改动由调用方汇总进 {@code BattleState}。</p>
 *
 * <p>单方法接口，可以直接写成 lambda：{@code register("id", ChipPhase.S0_ENGAGE, ctx -> {...})}。
 * 挂在哪个阶段由登记表决定，能力本身不需要自报阶段（一条能力可以挂多个阶段）。</p>
 */
@FunctionalInterface
public interface ChipAbility {

    /** 执行：只允许读写 {@link ChipContext} 并调用少量副作用 API */
    void apply(ChipContext ctx);
}
