package com.besson.dice_game.lottery;

import java.util.function.DoubleSupplier;

import com.besson.dice_game.lottery.Packs.Draw;
import com.besson.dice_game.lottery.Packs.DrawState;
import com.besson.dice_game.lottery.Packs.Prize;

/** 给生产单抽逻辑提供 5% 边界两侧的固定取值，不依赖种子或抽样统计。 */
public final class PacksRegression {
    private static final DoubleSupplier MISS = () -> 0.05D;
    private static final DoubleSupplier HIT = () -> Math.nextDown(0.05D);
    private static final DoubleSupplier NO_ROLL = () -> {
        throw new AssertionError("保底抽不应消耗概率随机数");
    };

    private PacksRegression() {}

    public static void run() {
        var start = new DrawState(0, 0, false, false);
        var nine = cards(start, 9);
        expectState(nine, new DrawState(9, 9, false, false));
        var first = draw(nine, NO_ROLL, Prize.SELECT);
        expectState(first, new DrawState(0, 10, true, true));

        // 首十之后没有每十张保底。累计第 50 张是上次出技能卡后的第 40 张。
        var streak = cards(first, 39);
        expectState(streak, new DrawState(39, 49, true, true));
        var second = draw(streak, NO_ROLL, Prize.ROLE);
        expectState(second, new DrawState(0, 50, true, true));
        expectState(draw(second, MISS, Prize.CARD), new DrawState(1, 51, true, true));

        // 第九抽自然出技能卡也要换自选，并取消第十抽保底。
        var early = draw(cards(start, 8), HIT, Prize.SELECT);
        expectState(early, new DrawState(0, 9, true, true));
        var tenth = draw(early, MISS, Prize.CARD);
        expectState(tenth, new DrawState(1, 10, true, true));
        var natural = draw(cards(tenth, 37), HIT, Prize.ROLE);
        expectState(natural, new DrawState(0, 48, true, true));
        expectState(draw(natural, MISS, Prize.CARD), new DrawState(1, 49, true, true));

        // 两个持久化标记分别生效，已有进度不能按同一标记处理。
        expectState(draw(new DrawState(39, 77, true, false), NO_ROLL, Prize.SELECT),
                new DrawState(0, 78, true, true));
        expectState(draw(new DrawState(9, 9, false, true), NO_ROLL, Prize.ROLE),
                new DrawState(0, 10, true, true));
    }

    private static DrawState cards(DrawState state, int count) {
        for (int i = 0; i < count; i++) {
            state = draw(state, MISS, Prize.CARD);
        }
        return state;
    }

    private static DrawState draw(DrawState state, DoubleSupplier roll, Prize expected) {
        Draw result = state.draw(roll);
        if (result.prize() != expected) {
            throw new AssertionError("抽前=" + state + " 期望=" + expected + " 实际=" + result);
        }
        return result.state();
    }

    private static void expectState(DrawState actual, DrawState expected) {
        if (!actual.equals(expected)) {
            throw new AssertionError("抽后状态 期望=" + expected + " 实际=" + actual);
        }
    }
}
