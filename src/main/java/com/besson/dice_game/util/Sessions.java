package com.besson.dice_game.util;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.ToLongFunction;

/**
 * 「键 → 会话」的通用表：统一过期判定、过期清扫、按人清理。
 *
 * <p>以前这类表散在五个子系统里（商店、筹码商店、星斗场离场保护、地块队列、岔路序列），
 * 每个都自己写一遍 {@code values().removeIf(...)}、自己挂 tick 订阅、自己在登出时清一次。
 * 结果是：清理时机漏一个，表里就多一条不会消失的记录；判断漏一处，就出现
 * 「界面早关了还能买」或者「保护早过期了还在挡伤害」。</p>
 *
 * <p>现在只有两种使用方式：</p>
 * <ul>
 *   <li>声明式：{@code new Sessions<>(v -> v.until)}，值自己带截止时刻；</li>
 *   <li>时刻表：{@link #ofTicks()}，值为 {@code Long} 截止时刻；
 *       带过期动作则用 {@code ofTicks((k, v) -> ...)}（A12c 新增）——到点除了删条目
 *       还要做一件事（例如「选项超时按默认值执行」）。</li>
 * </ul>
 *
 * <p><b>时间口径只有一种：游戏 tick（{@code Level#getGameTime()}）。</b>
 * 本模组时钟的设计意图是「冷却倒计时」（技能、印记、筹码），必须跟游戏世界同速推进 ——
 * 用墙钟的话 {@code /tick rate} 一改、服务器一掉帧，冷却就和游戏脱节。</p>
 *
 * <p>所有实例自动登记，由 {@link SessionSweeper} 统一清扫（每 20 tick 一次 + 玩家下线），
 * 子系统不再需要自己的 tick 订阅。</p>
 *
 * <p>线程约定：只在服务端主线程读写（与原来的 HashMap 一致）。</p>
 */
public final class Sessions<K, V> {

    /**
     * 全局登记表：只用于统一清扫，不参与业务查询。
     *
     * <p>表只在类初始化时注册，运行期只增不减（没有 remove API），因此清扫按下标遍历即可，
     * 不需要每趟复制快照 —— 新增项只会落在末尾，不影响本轮已取的 {@code n}。</p>
     */
    private static final List<Sessions<?, ?>> ALL = new ArrayList<>();

    private final Map<K, V> map = new HashMap<>();
    private final ToLongFunction<V> expiry;
    /** 过期时的清理动作（可为 {@code null}）。A12c 新增：让「超时要执行动作」的表也能复用本体系。 */
    private final BiConsumer<K, V> onExpire;

    /**
     * 原构造器：到点只删条目。
     *
     * @param expiry 取「截止时刻」（{@code getGameTime()} tick）；返回 {@code 0} 或负数表示永不过期
     */
    public Sessions(ToLongFunction<V> expiry) {
        this(expiry, null);
    }

    /**
     * 新构造器（A12c）：过期时额外回调 {@code onExpire}。
     *
     * <p>回调只在「过期」时触发，两条路径：{@link #sweep(long)}（含 {@link #sweepAll}）
     * 和 {@link #live}（惰性发现过期）。以下路径<b>不</b>触发回调：</p>
     * <ul>
     *   <li>{@link #remove} / {@link #clear} / {@link #clearKeyAll} ——
     *       主动作废、玩家下线，本来就不该执行超时动作；</li>
     *   <li>{@link #discardAll} —— 关服，世界正在停，执行超时动作没有意义。</li>
     * </ul>
     *
     * @param expiry   取「截止时刻」（{@code getGameTime()} tick）；返回 {@code 0} 或负数表示永不过期
     * @param onExpire 过期回调，可为 {@code null}
     */
    public Sessions(ToLongFunction<V> expiry, BiConsumer<K, V> onExpire) {
        this.expiry = expiry;
        this.onExpire = onExpire;
        synchronized (ALL) {
            ALL.add(this);
        }
    }

    /** 值为 {@code Long} 截止时刻的表（{@code getGameTime()} tick 口径） */
    public static Sessions<UUID, Long> ofTicks() {
        return new Sessions<>(Long::longValue);
    }

    /** tick 截止时刻表 + 过期回调 */
    public static Sessions<UUID, Long> ofTicks(BiConsumer<UUID, Long> onExpire) {
        return new Sessions<>(Long::longValue, onExpire);
    }

    public V get(K key) {
        return map.get(key);
    }

    /**
     * 取「还有效」的值：过期就顺手删掉并返回 {@code null}。
     *
     * <p>业务代码应该优先用它，而不是 {@link #get} —— 后者可能拿到已过期的值。</p>
     */
    public V live(K key, long now) {
        V v = map.get(key);
        if (v == null) {
            return null;
        }
        long until = expiry.applyAsLong(v);
        if (until > 0L && until <= now) {
            map.remove(key);
            fireExpire(key, v);
            return null;
        }
        return v;
    }

    public boolean isLive(K key, long now) {
        return live(key, now) != null;
    }

    public void put(K key, V value) {
        map.put(key, value);
        // 新会话 = 有新活，把清扫器叫醒（它空闲时会睡过去）
        SessionSweeper.arm();
    }

    public boolean remove(K key) {
        return map.remove(key) != null;
    }

    public void clear() {
        map.clear();
    }

    public int size() {
        return map.size();
    }

    public boolean isEmpty() {
        return map.isEmpty();
    }

    /** 所有会话表里是否还有至少一条（给清扫器判断「还有活吗」用） */
    public static boolean anyNonEmpty() {
        int n = ALL.size();
        for (int i = 0; i < n; i++) {
            if (!ALL.get(i).map.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** 快照遍历：回调里允许删表（例如命中过期就 remove） */
    public List<V> valuesSnapshot() {
        return new ArrayList<>(map.values());
    }

    /** 清掉所有过期项，返回清掉的条数 */
    public int sweep(long now) {
        List<Map.Entry<K, V>> expired = null;
        for (Iterator<Map.Entry<K, V>> it = map.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<K, V> entry = it.next();
            long until = expiry.applyAsLong(entry.getValue());
            if (until > 0L && until <= now) {
                if (expired == null) {
                    expired = new ArrayList<>();
                }
                // 先把要删的抄下来，删完再回调
                expired.add(new AbstractMap.SimpleImmutableEntry<>(entry.getKey(), entry.getValue()));
                it.remove();
            }
        }
        if (expired == null) {
            return 0;
        }
        // A12c：所有条目删完之后才跑回调。回调里允许重新登记同一条键
        // （例如「超时默认值」又开了一个新会话），若边遍历边回调会撞
        // ConcurrentModificationException —— 那会让整个清扫在 tick 里炸掉。
        for (Map.Entry<K, V> entry : expired) {
            fireExpire(entry.getKey(), entry.getValue());
        }
        return expired.size();
    }

    /**
     * 清扫全部会话表，返回清掉的条数。只由 {@link SessionSweeper} 调用。
     *
     * <p>★ 2026-11-18：全项目只剩一种钟（game tick）。原「按 {@code TimeBase} 拆两路」的机制
     * 已删除 —— 它本来是为了让当时的墙钟决斗域与 tick 冷却域共存；两域都改 tick 之后，
     * 双路只剩一个恒空的清单和一次白判。删掉也就不再有「新表忘声明时间基」这类陷阱。</p>
     *
     * <p>实现上按下标遍历、不复制快照（理由见 {@link #ALL}）。</p>
     *
     * @param nowTick {@code getGameTime()} tick
     */
    public static int sweepAll(long nowTick) {
        int removed = 0;
        int n = ALL.size();
        for (int i = 0; i < n; i++) {
            removed += ALL.get(i).sweep(nowTick);
        }
        return removed;
    }

    /** 玩家下线：把该键从所有表里清掉（会话类数据在重进后本来也没意义；不触发 onExpire） */
    public static void clearKeyAll(Object key) {
        List<Sessions<?, ?>> snapshot;
        synchronized (ALL) {
            snapshot = new ArrayList<>(ALL);
        }
        for (Sessions<?, ?> table : snapshot) {
            table.removeKey(key);
        }
    }

    /**
     * 关服：丢弃所有表里的全部条目，<b>不</b>触发 {@code onExpire}（A12c）。
     *
     * <p>为什么不是 {@code sweepAll(Long.MAX_VALUE)}：那样等于把所有待触发项
     * 当成「刚刚过期」，会在世界正在停的时候执行超时动作（改地块、传送、发包），
     * 既没意义也容易踩到已卸载的世界。</p>
     */
    public static void discardAll() {
        List<Sessions<?, ?>> snapshot;
        synchronized (ALL) {
            snapshot = new ArrayList<>(ALL);
        }
        for (Sessions<?, ?> table : snapshot) {
            table.map.clear();
        }
    }

    /** 键类型擦除后的删除；键不匹配时什么也不做 */
    private void removeKey(Object key) {
        if (map.containsKey(key)) {
            map.remove(key);
        }
    }

    /** 过期回调（异常隔离：单条失败不能中断整轮清扫） */
    private void fireExpire(K key, V value) {
        if (onExpire == null) {
            return;
        }
        try {
            onExpire.accept(key, value);
        } catch (Throwable t) {
            com.besson.dice_game.DiceGameMod.LOGGER.error(
                    "[会话清扫] onExpire 回调异常，key={}", key, t);
        }
    }
}
