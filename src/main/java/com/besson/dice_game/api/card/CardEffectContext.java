package com.besson.dice_game.api.card;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * 效果牌执行时的上下文。
 *
 * <p><b>为什么需要它</b>：主模组内部的效果结算有「先选目标、选完才扣牌」的流程——
 * 效果实现把 {@link #defer()} 一调，就表示「我转成选目标了，牌先别扣」。
 * 附属模组要复用同一套流程，就必须能拿到这个标记；而那个标记类在主模组内部包里，
 * {@code api} 包不能 import 它（铁律 2）。所以这里只暴露两个方法，实现类留在内部。</p>
 *
 * <h2>典型用法</h2>
 * <pre>
 * .effect((player, stack, ctx) -&gt; {
 *     var target = player.level().getNearestPlayer(player, 16.0);
 *     if (target == null) {
 *         return false;          // 没目标 = 不生效，不扣牌
 *     }
 *     // ... 造成伤害
 *     return true;
 * })
 * </pre>
 *
 * <p><b>铁律 3</b>：本接口只依赖 Minecraft。</p>
 */
public interface CardEffectContext {

    /**
     * 标记「已转成选目标，牌先别扣，等玩家选完再说」。
     *
     * <p>只在<b>真的弹出了选择器</b>时调用。调了之后 {@code apply} 应返回 {@code true}。</p>
     */
    void defer();

    /**
     * 是否已经调过 {@link #defer()}。
     *
     * <p>给需要在结算后做判断的复杂效果用；普通效果用不到。</p>
     */
    boolean isDeferred();

    /** 本次结算的玩家（服务端）。等价于 {@code apply} 的第一个参数，便于链式读取。 */
    ServerPlayer player();

    /** 本次结算消耗的那张牌（{@code ItemStack}）。 */
    ItemStack stack();
}
