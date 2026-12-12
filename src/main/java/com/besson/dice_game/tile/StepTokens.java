package com.besson.dice_game.tile;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 地块动画的步号发号器。
 *
 * <p>服务端每下发一次地块动画（骰点批次 / 岔路单格）取一个号，客户端回执原样带回。
 * 全局递增、永不复用：旧回执的号一定小于当前号，天然被拒。</p>
 */
final class StepTokens {

    private static final AtomicLong NEXT = new AtomicLong(1L);

    private StepTokens() {
    }

    static long next() {
        return NEXT.getAndIncrement();
    }
}
