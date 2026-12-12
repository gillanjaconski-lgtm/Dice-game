package com.besson.dice_game.event;

import java.util.List;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * 一种问号事件的效果实现（与 {@code CardEffect}/{@code TileAction} 同构）。
 *
 * <p>{@code trigger} 是触发该事件的玩家（由事件物品或骰点触发时传入），
 * 部分事件（如 SECRET_INVEST）需要区分「谁触发的」。</p>
 *
 * <p>实现类只做「读参数 → 产生副作用」。事件结算在服务端主线程同步完成，没有异步分支，
 * 因此方法返回 {@code void}：新增一种事件只要在 {@link TileEventRegistry} 里加一行
 * {@code register(...)}，不动 {@link TileEvents#apply} 的派发代码。</p>
 *
 * <p>{@code level} / {@code players} / {@code trigger} 三者都由派发方
 * {@link TileEvents#apply} 在调用前解析好，action 自身不再查 {@code ServerPlayer.serverLevel()}
 * 或 {@code getPlayerList()} —— 与迁移前的 switch 分支拿到的是同一批对象。</p>
 */
@FunctionalInterface
public interface TileEventAction {

    void run(ServerLevel level, List<ServerPlayer> players, ServerPlayer trigger);
}
