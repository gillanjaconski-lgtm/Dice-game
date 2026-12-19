package com.besson.dice_game.card;

import java.util.UUID;

/** 只验证制作顺序。材料扣除与退还需要在真实背包中另测。 */
public final class CraftRegression {
    private CraftRegression() {}

    public static void run() {
        UUID active = new UUID(7, 1);
        UUID other = new UUID(7, 2);
        if (!CardCraftSessions.isNextRequest(active, 0, active, 1)
                || !CardCraftSessions.isNextRequest(active, 1, active, 2)) {
            throw new AssertionError("合成屋应按序受理制作");
        }
        if (CardCraftSessions.isNextRequest(active, 1, active, 1)
                || CardCraftSessions.isNextRequest(active, 1, active, 3)
                || CardCraftSessions.isNextRequest(active, 1, other, 2)
                || CardCraftSessions.isNextRequest(active, 0, active, 0)
                || CardCraftSessions.isNextRequest(active, Integer.MAX_VALUE, active, Integer.MIN_VALUE)) {
            throw new AssertionError("合成屋不应受理重复、跳号、非本次交互或无效序号");
        }
    }
}
