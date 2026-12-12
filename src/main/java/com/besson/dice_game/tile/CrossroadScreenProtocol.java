package com.besson.dice_game.tile;

/**
 * 岔路口界面（{@code CrossroadScreen}）复用时的数据前缀常量（服务端 + 客户端共用）。
 *
 * <p>岔路口界面原本只画「地块支线」，数据包 {@link CrossroadPayload} 的 {@code data} 形如
 * {@code "shop,chip|coin,card;0"}。role_28 麻烦侦探主动技能「事件二选一」要<b>复用同一个界面</b>
 * 画两张事件卡，所以约定：{@code data} 以 {@link #EVENT_PREFIX} 开头时表示「这不是岔路，而是事件二选一」，
 * 后面跟的是 {@code |} 分隔的事件 id（如 {@code "event:rush|poison"}）。</p>
 *
 * <p>为什么能无歧义：岔路数据只会出现 {@link TileEffect#id()}（小写字母 + 下划线）、
 * {@code |} {@code ,} {@code ;} 与数字，<b>不可能出现冒号</b>，所以带冒号的前缀不会被误判。</p>
 *
 * <p>单独放一个类而不是写在 {@code CrossroadSession} 里：客户端的
 * {@code CrossroadScreen} / {@code CrossroadLauncher} 与服务端的 {@code CrossroadSession}
 * 都要用这个前缀，而 {@code CrossroadScreen} 是客户端类，服务端不能引用它。</p>
 */
public final class CrossroadScreenProtocol {

    /** 事件二选一数据的固定前缀（含冒号）。 */
    public static final String EVENT_PREFIX = "event:";

    private CrossroadScreenProtocol() {
    }

    /** {@code data} 是不是「事件二选一」（而不是普通岔路）。 */
    public static boolean isEventPick(String data) {
        return data != null && data.startsWith(EVENT_PREFIX);
    }
}
