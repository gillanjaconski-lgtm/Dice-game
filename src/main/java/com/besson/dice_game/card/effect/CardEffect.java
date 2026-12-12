package com.besson.dice_game.card.effect;

import com.besson.dice_game.card.EffectCards;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * 一张效果牌的效果实现（筹码 {@code ChipAbility} 的同构设计：能力是数据，不是 switch 分支）。
 *
 * <p>实现类只做「读上下文 → 产生副作用」，返回值表示是否真的生效：
 * {@code false} = 没生效（没瞄准目标 / 条件不满足 / 未实装）。</p>
 *
 * <p>单方法接口，可直接写成 lambda：{@code register("burger", (p, st, d) -> {...})}。</p>
 */
@FunctionalInterface
public interface CardEffect {

    /** 执行效果。{@code defer} 用于需要延后结算的牌（如选择目标后回调）。 */
    boolean apply(ServerPlayer player, ItemStack stack, EffectCards.Defer defer);
}
