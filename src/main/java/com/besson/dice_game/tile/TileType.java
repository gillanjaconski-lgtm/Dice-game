package com.besson.dice_game.tile;

/**
 * 地块判定项目（对应企划文档「骰子的点数有以下作用」）。
 *
 * <p>1 商店 / 2 岔路 / 3 筹码 / 4 保障点 / 5 随机地块</p>
 */
public enum TileType {

    /** 1. 商店地块 */
    SHOP(0.12f, 1, "商店"),
    /** 2. 岔路口（特殊：优先判定、不占点数、会消耗多次判定） */
    CROSSROAD(0.10f, 0, "岔路口"),
    /** 3. 筹码格子 */
    CHIP(0.02f, 1, "筹码格"),
    /** 4. 保障点（可停留） */
    LOTTERY(0.03f, 1, "抽奖格"),
    /** 5. 随机地块效果（必定触发） */
    RANDOM(1.00f, 1, "随机地块");

    private final float baseChance;
    private final int cost;
    private final String label;

    TileType(float baseChance, int cost, String label) {
        this.baseChance = baseChance;
        this.cost = cost;
        this.label = label;
    }

    public float baseChance() {
        return baseChance;
    }

    /** 占用的判定点数（岔路为 0，它有独立规则） */
    public int cost() {
        return cost;
    }

    public String label() {
        return label;
    }

    /** 是否参与「未触发则累加概率」 */
    public boolean accumulates() {
        return this == SHOP || this == CROSSROAD || this == CHIP || this == LOTTERY;
    }
}
