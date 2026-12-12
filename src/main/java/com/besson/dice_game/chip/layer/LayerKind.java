package com.besson.dice_game.chip.layer;

/**
 * 五种「层数 / 资源」的统一键。
 *
 *
 * <p>疗愈沿用旧 NBT 键（{@code dice_game_heal_layers}），所以历史存档不需要迁移；电量与方块值是新键。
 * <b>赏金的 {@code dice_game_bounty_layers} 自 2026-12-05 起只是「旧键」</b>——赏金状态改存会话级的
 * {@link com.besson.dice_game.chip.layer.BountySessionStore}，该键不再被读写（登录时清理）。</p>
 * <p>标记不在这一层：它是 MobEffect（{@code mobeffect/Marks}），层数=amplifier+1，
 * 因为要红光、要自然到期掉层、要被原版效果栏看见。</p>
 */
public enum LayerKind {

    /** 疗愈：受伤时消耗一半（向下取整），并恢复等量生命 */
    HEAL("dice_game_heal_layers"),
    /** 赏金：每层 +10% 星币（公式统一在 {@code data/BountyFormula}，谁需要谁调用） */
    BOUNTY("dice_game_bounty_layers"),
    /** 电量（科技）：最高 10 层，蓄电池再加 10 */
    CHARGE("dice_game_charge_layers"),
    /** 方块值：上限 20 */
    BLOCK("dice_game_block_value");

    private final String key;

    LayerKind(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }
}
