package com.besson.dice_game.api.card;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * 一张效果牌的效果实现（附属模组注册卡牌时用这个接口）。
 *
 * <p>与主模组内部 {@code card.effect.CardEffect} 同构：实现类只做
 * 「读上下文 → 产生副作用」，返回值表示是否真的生效：</p>
 * <ul>
 *   <li>{@code true} = 生效了（牌会被扣掉并进冷却）</li>
 *   <li>{@code false} = 没生效（没瞄准目标 / 条件不满足），<b>不扣牌</b></li>
 * </ul>
 *
 * <p>单方法接口，可直接写成 lambda。内部实现会把本接口适配成内部接口，
 * 所以附属模组写的东西和主模组 26 张内置效果牌走<b>完全同一条</b>结算链路
 * （共用冷却、选目标会话、筹码派发都一致）。</p>
 *
 * <p><b>铁律 3</b>：本接口只依赖 Minecraft。</p>
 */
@FunctionalInterface
public interface CardEffect {

    /**
     * 执行效果。
     *
     * @param player 使用者（服务端玩家）
     * @param stack  正在被使用的那张牌
     * @param ctx    结算上下文（需要选目标时调 {@link CardEffectContext#defer()}）
     * @return {@code true} = 已生效
     */
    boolean apply(ServerPlayer player, ItemStack stack, CardEffectContext ctx);
}
