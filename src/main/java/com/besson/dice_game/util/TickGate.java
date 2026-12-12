package com.besson.dice_game.util;

/**
 * 空闲自停闸门：让「每 tick 订阅 + 表通常是空的」这类逻辑彻底睡过去。
 *
 * <p>做法：有活干的时候 {@link #arm()}，每轮跑完调 {@link #finish(boolean)} 报告这一轮
 * 有没有真活。连续 {@code idleLimit} 轮没活就置为睡眠，此后 tick 回调只剩一次
 * {@code if (gate.asleep()) return;}，连空表判断都不做。下一件新活到来时 arm 把它叫醒。</p>
 *
 * <p>为什么不是「一空就睡」：很多表在删除的当轮才变空（例如会话刚过期），
 * 立刻睡会让最后一次清扫漏掉；多扫 3 轮确认确实没活，代价是 3 次空判断，收益是不用每 tick 判断。</p>
 *
 * <p>线程约定：只在服务端主线程用。</p>
 */
public final class TickGate {

    private final String name;
    private final int idleLimit;
    private boolean awake;
    private int idle;

    public TickGate(String name) {
        this(name, 3);
    }

    public TickGate(String name, int idleLimit) {
        this.name = name;
        this.idleLimit = Math.max(1, idleLimit);
    }

    /** 有新活：叫醒 */
    public void arm() {
        awake = true;
        idle = 0;
    }

    /** 睡着了吗（tick 回调第一行就用它 return） */
    public boolean asleep() {
        return !awake;
    }

    public boolean awake() {
        return awake;
    }

    /**
     * 报账：这一轮有没有真活。
     *
     * @param busy {@code true} = 有活，继续跑；{@code false} = 空转，累计到 idleLimit 次就睡
     */
    public void finish(boolean busy) {
        if (busy) {
            idle = 0;
            return;
        }
        if (++idle >= idleLimit) {
            awake = false;
            idle = 0;
        }
    }

    public String name() {
        return name;
    }
}
