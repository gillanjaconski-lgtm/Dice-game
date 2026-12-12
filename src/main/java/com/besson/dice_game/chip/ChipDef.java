package com.besson.dice_game.chip;

/**
 * 一枚筹码的静态数据。
 *
 * <p>2026-11-16：旧的「品质」（蓝 / 紫 / 金）概念已整体移除，
 * 点数消耗由 {@link #cost()} 直接持有 —— 品质只是旧筹码设定的残留，
 * 数值上等价于「蓝 1 / 紫 2 / 金 3」，去掉后语义更直白。</p>
 *
 * @param id     物品 id（{@code chip_<id>}）
 * @param label  显示名
 * @param system 体系（决定能否与其他筹码同时装配，也决定点数符号的颜色）
 * @param cost   装配占用的点数（1 / 2 / 3，原先由品质换算而来，数值未变）
 * @param desc   效果说明（界面与 tooltip 用，一行一段）
 */
public record ChipDef(String id, String label, ChipSystem system, int cost, String desc) {

    public ChipDef(String id, String label, ChipSystem system, int cost) {
        this(id, label, system, cost, "");
    }
}
