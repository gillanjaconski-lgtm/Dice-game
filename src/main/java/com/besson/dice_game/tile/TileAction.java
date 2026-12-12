package com.besson.dice_game.tile;

import net.minecraft.server.level.ServerPlayer;

/**
 * 一种地块的效果实现（筹码 {@code ChipAbility} 的同构设计）。
 *
 * <p>实现类只做「读上下文 → 产生副作用」。地块执行是同步的，没有异步分支。</p>
 *
 * <p>回传值走 {@link TileContext} 的可变输出字段（{@code requestReroll()} / {@code note(String)}），
 * 而不是返回值 —— 和 {@code ChipAbility#apply(ChipContext)} 一样保持单方法 {@code void}，
 * 新增一种地块只要在 {@link TileRegistry} 里加一行 {@code register(...)}。</p>
 */
@FunctionalInterface
public interface TileAction {

    /** 执行地块效果。{@code ctx} 携带玩家、地块类型与解析上下文。 */
    void run(ServerPlayer player, TileContext ctx);
}
