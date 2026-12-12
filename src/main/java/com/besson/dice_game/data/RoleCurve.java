package com.besson.dice_game.data;

/**
 * 角色养成的数值曲线（服务端扣经验 / 客户端画进度条共用，必须放在 common 侧）。
 *
 * <p>等级 1~6；经验消耗沿用骰子游戏时期的曲线（对应原版到达 3 / 5 / 10 / 15 / 20 级的累计经验），
 * 另外每级额外消耗金币（用户 2026-11-05 定：1→2 级 15 金，之后每级 +5）。</p>
 */
public final class RoleCurve {

    public static final int MAX_LEVEL = 6;

    /** 升到下一级所需经验：索引 0 = 1→2 级。 */
    private static final int[] LEVEL_EXP = {27, 55, 160, 315, 550};

    /** 升到下一级额外消耗的金币：1→2 级 15，2→3 级 20 …… 5→6 级 35。 */
    private static final int[] LEVEL_COINS = {15, 20, 25, 30, 35};

    /** 6 级后开启潜能突破：相当于原版 30 级所需经验 + 100 金币。 */
    public static final int BREAK_EXP = 1395;
    public static final int BREAK_COINS = 100;

    /** 技能卡默认绑定经验上限（用于显示"下一级需要"，满级时返回突破消耗）。 */
    private RoleCurve() {
    }

    /** 当前等级升到下一级所需经验；满级（6）返回突破所需的经验。 */
    public static int expToNext(int level) {
        if (level >= MAX_LEVEL) {
            return BREAK_EXP;
        }
        return LEVEL_EXP[Math.max(0, Math.min(LEVEL_EXP.length - 1, level - 1))];
    }

    /** 当前等级升到下一级所需金币；满级返回突破所需金币。 */
    public static int coinsToNext(int level) {
        if (level >= MAX_LEVEL) {
            return BREAK_COINS;
        }
        return LEVEL_COINS[Math.max(0, Math.min(LEVEL_COINS.length - 1, level - 1))];
    }

    /** 是否已满级、可以突破。 */
    public static boolean canBreak(int level) {
        return level >= MAX_LEVEL;
    }
}
