package com.besson.dice_game.chip.ability;

/**
 * 筹码效果的触发阶段（S0–S10，S4 拆五个子阶段）。
 *
 * <p>参照《2026.11.08-筹码效果与星斗场伤害链-阶段归类》，49 条遗物全部落到这里，
 * 派发由 {@link ChipAbilities} 的「阶段 → 能力列表」登记表完成，不再写 switch。</p>
 */
public enum ChipPhase {

    /** S0 进入决斗（快照前最后一次调数值的机会） */
    S0_ENGAGE,
    /** S1 骰点 / 地块 */
    S1_DICE,
    /** S2 使用效果牌 */
    S2_CARD_USE,
    /** S2 获得新卡牌 */
    S2_CARD_GAIN,
    /** S2 开角色技能 */
    S2_SKILL_CAST,
    /** S2 进食 */
    S2_EAT,
    /** S3 放过（不进入决斗） */
    S3_SPARE,
    /** S4a 构造伤害来源 */
    S4A_SOURCE,
    /** S4b 攻方增伤 */
    S4B_ATTACK,
    /** S4c 守方减伤 */
    S4C_DEFEND,
    /** S4d 最终裁剪（致命拦截等） */
    S4D_FINAL,
    /** S4e 伤害落地之后（攻方视角：打出去了多少） */
    S4E_POST,
    /** S4e 伤害落地之后（守方视角：自己吃了多少） */
    S4E_HIT, S4E_TAKEN,
    /** S5 击杀结算 */
    S5_KILL,
    /** S6 金币收支 */
    S6_COIN,
    /** S7 层数变化 */
    S7_LAYER,
    /** S8 商店 / 转账 */
    S8_SHOP,
    /** S9 被动常驻（装备变化时重算） */
    S9_PASSIVE,
    /** S10 周期性 */
    S10_TICK
}
