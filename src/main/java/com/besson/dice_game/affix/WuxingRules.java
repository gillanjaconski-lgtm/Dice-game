package com.besson.dice_game.affix;

import javax.annotation.Nullable;

import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;

import net.minecraft.server.level.ServerPlayer;

/**
 * 五行属性（金/木/水/火/土）单属性分级效果与相生相克统一规则入口。
 *
 * <ul>
 *   <li>统计口径：基于玩家当前已装配筹码（经 {@link AffixSnapshot} 缓存）按筹码枚数统计 5 种五行；</li>
 *   <li>单属性档位：{@code min(3, count)}（1/2/3 枚三档）；</li>
 *   <li>相生相克：仅判定玩家自身已装配构筑，同时拥有 {@code >= 1} 枚 A 与 {@code >= 1} 枚 B 即触发。</li>
 * </ul>
 */
public final class WuxingRules {

    private WuxingRules() {
    }

    /** 判断词条 ID 是否为 5 条五行属性词条之一。 */
    public static boolean isWuxingAffix(@Nullable String affixId) {
        return AffixRegistry.wuxingElementKey(affixId) != null;
    }

    private static int tierOf(int count) {
        return Math.max(0, Math.min(3, count));
    }

    /** 已装配含火五行词条的筹码枚数（火克金每枚 -10 充能上限，不封顶在 3）。 */
    public static int fireChipCount(@Nullable ServerPlayer player) {
        return player == null ? 0 : AffixSnapshot.wuxingFireCount(player);
    }

    // ------------------------------------------------------------------
    // 单属性效果（1 / 2 / 3 枚）
    // ------------------------------------------------------------------

    /** 火：1/2/3 枚 -> 0.5 / 0.6 / 1.0，无则 0.0（用于计算标记额外伤害 floor(marks * ratio)）。 */
    public static double fireExtraMarkRatio(@Nullable ServerPlayer source) {
        if (source == null) {
            return 0.0D;
        }
        return switch (tierOf(AffixSnapshot.wuxingFireCount(source))) {
            case 1 -> 0.5D;
            case 2 -> 0.6D;
            case 3 -> 1.0D;
            default -> 0.0D;
        };
    }

    /** 金：每层充能使主动技能冷却缩减 0.5% / 1.0% / 1.5%（取消封顶，不做 0.6 截断）。 */
    public static double metalCooldownReduceRatio(@Nullable ServerPlayer player) {
        if (player == null) {
            return 0.0D;
        }
        double perCharge = switch (tierOf(AffixSnapshot.wuxingMetalCount(player))) {
            case 1 -> 0.005D;
            case 2 -> 0.010D;
            case 3 -> 0.015D;
            default -> 0.0D;
        };
        if (perCharge <= 0.0D) {
            return 0.0D;
        }
        int charge = LayerStore.get(player, LayerKind.CHARGE);
        return charge <= 0 ? 0.0D : charge * perCharge;
    }

    /** 土：每层赏金加成百分比，1/2/3 枚 -> 12 / 13 / 15，无则默认 10。 */
    public static int earthPercentPerLayer(@Nullable ServerPlayer player) {
        if (player == null) {
            return 10;
        }
        return switch (tierOf(AffixSnapshot.wuxingEarthCount(player))) {
            case 1 -> 12;
            case 2 -> 13;
            case 3 -> 15;
            default -> 10;
        };
    }

    /**
     * 木：获得等同于当前疗愈层数 50% / 80% / 100% 的百分比减伤（返回小数比例，即每层 0.005 / 0.008 / 0.010）。
     *
     * <p>不设硬上限，调用方在乘算时按 {@code Math.min(1.0D, ratio)} 夹限防负伤害。</p>
     */
    public static double woodDamageReduction(@Nullable ServerPlayer player) {
        if (player == null) {
            return 0.0D;
        }
        double perHeal = switch (tierOf(AffixSnapshot.wuxingWoodCount(player))) {
            case 1 -> 0.005D;
            case 2 -> 0.008D;
            case 3 -> 0.010D;
            default -> 0.0D;
        };
        if (perHeal <= 0.0D) {
            return 0.0D;
        }
        int healLayers = LayerStore.get(player, LayerKind.HEAL);
        return healLayers <= 0 ? 0.0D : healLayers * perHeal;
    }

    /**
     * 水 + 土克水：方块值回复效率总倍率。
     *
     * <p>水 0/1/2/3 枚 -> 1.0 / 1.2 / 1.5 / 1.8；触发土克水时再乘以 {@code max(0, 100 - bounty) / 100.0}。</p>
     */
    public static double blockRecoveryMultiplier(@Nullable ServerPlayer player) {
        if (player == null) {
            return 1.0D;
        }
        double waterMult = switch (tierOf(AffixSnapshot.wuxingWaterCount(player))) {
            case 1 -> 1.2D;
            case 2 -> 1.5D;
            case 3 -> 1.8D;
            default -> 1.0D;
        };
        if (hasEarthOverWater(player)) {
            int bounty = LayerStore.get(player, LayerKind.BOUNTY);
            double suppress = Math.max(0, 100 - bounty) / 100.0D;
            return waterMult * suppress;
        }
        return waterMult;
    }

    // ------------------------------------------------------------------
    // 五行相生（木生火 / 火生土 / 土生金 / 金生水 / 水生木）
    // ------------------------------------------------------------------

    /** 木生火（木 >= 1 且 火 >= 1）：受伤扣疗愈时对伤害来源施加等量标记。 */
    public static boolean hasWoodToFire(@Nullable ServerPlayer player) {
        return player != null
                && AffixSnapshot.wuxingWoodCount(player) >= 1
                && AffixSnapshot.wuxingFireCount(player) >= 1;
    }

    /** 火生土（火 >= 1 且 土 >= 1）：击杀目标额外获得等同于目标标记层数的金币。 */
    public static boolean hasFireToEarth(@Nullable ServerPlayer player) {
        return player != null
                && AffixSnapshot.wuxingFireCount(player) >= 1
                && AffixSnapshot.wuxingEarthCount(player) >= 1;
    }

    /** 土生金（土 >= 1 且 金 >= 1）：每 6 层赏金提升 1 充能上限。 */
    public static boolean hasEarthToMetal(@Nullable ServerPlayer player) {
        return player != null
                && AffixSnapshot.wuxingEarthCount(player) >= 1
                && AffixSnapshot.wuxingMetalCount(player) >= 1;
    }

    /** 金生水（金 >= 1 且 水 >= 1）：充能可 1:1 代替方块值消耗。 */
    public static boolean hasMetalToWater(@Nullable ServerPlayer player) {
        return player != null
                && AffixSnapshot.wuxingMetalCount(player) >= 1
                && AffixSnapshot.wuxingWaterCount(player) >= 1;
    }

    /** 水生木（水 >= 1 且 木 >= 1）：受到伤害时优先以方块值 1:1 抵消。 */
    public static boolean hasWaterToWood(@Nullable ServerPlayer player) {
        return player != null
                && AffixSnapshot.wuxingWaterCount(player) >= 1
                && AffixSnapshot.wuxingWoodCount(player) >= 1;
    }

    // ------------------------------------------------------------------
    // 五行相克（木克土 / 土克水 / 水克火 / 火克金 / 金克木）
    // ------------------------------------------------------------------

    /** 木克土（木 >= 1 且 土 >= 1）：赏金增加上限不超过当前疗愈层数（已高于的不扣除）。 */
    public static boolean hasWoodOverEarth(@Nullable ServerPlayer player) {
        return player != null
                && AffixSnapshot.wuxingWoodCount(player) >= 1
                && AffixSnapshot.wuxingEarthCount(player) >= 1;
    }

    /** 土克水（土 >= 1 且 水 >= 1）：方块值回复效率乘以 max(0, 100 - 赏金)%。 */
    public static boolean hasEarthOverWater(@Nullable ServerPlayer player) {
        return player != null
                && AffixSnapshot.wuxingEarthCount(player) >= 1
                && AffixSnapshot.wuxingWaterCount(player) >= 1;
    }

    /** 水克火（水 >= 1 且 火 >= 1）：无法施加标记。 */
    public static boolean blocksMarkApply(@Nullable ServerPlayer source) {
        return source != null
                && AffixSnapshot.wuxingWaterCount(source) >= 1
                && AffixSnapshot.wuxingFireCount(source) >= 1;
    }

    /** 火克金（火 >= 1 且 金 >= 1）：每枚火筹码减少 10 充能上限。 */
    public static boolean hasFireOverMetal(@Nullable ServerPlayer player) {
        return player != null
                && AffixSnapshot.wuxingFireCount(player) >= 1
                && AffixSnapshot.wuxingMetalCount(player) >= 1;
    }

    /** 金克木（金 >= 1 且 木 >= 1）：疗愈层数获取效率 -50%。 */
    public static boolean hasMetalOverWood(@Nullable ServerPlayer player) {
        return player != null
                && AffixSnapshot.wuxingMetalCount(player) >= 1
                && AffixSnapshot.wuxingWoodCount(player) >= 1;
    }
}
