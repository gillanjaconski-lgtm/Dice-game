package com.besson.dice_game.affix;

import java.util.function.BiFunction;
import java.util.function.ToDoubleBiFunction;

import javax.annotation.Nullable;

import com.besson.dice_game.chip.ChipSystem;

import net.minecraft.network.chat.Component;
/**
 * 词条静态定义：描述适用目标、类别（属性 / 机制）、是否仅金色、三档数值求值与中文格式化文案。
 *
 * <p><b>数值单位约定</b>：所有百分比词条的 {@link #eval(AffixTier, float)} 统一返回小数比例
 * （例如 18% 返回 {@code 0.18}），整数词条返回整值（例如 +3 返回 {@code 3.0}）。</p>
 */
public final class AffixDef {

    /** 词条适用对象 */
    public enum Target {
        CHIP,
        CARD
    }

    /** 词条大类：ATTRIBUTE 允许重复，MECHANIC 不可重复且与固有机制互斥 */
    public enum Category {
        ATTRIBUTE,
        MECHANIC
    }

    private final String id;
    private final Target target;
    private final Category category;
    private final boolean goldOnly;
    @Nullable
    private final ChipSystem requiredChipSystem;
    private final BiFunction<AffixTier, Float, String> formatter;
    private final ToDoubleBiFunction<AffixTier, Float> evaluator;
    private final BiFunction<AffixTier, Float, Object[]> componentArguments;

    public AffixDef(String id,
                    Target target,
                    Category category,
                    boolean goldOnly,
                    ToDoubleBiFunction<AffixTier, Float> evaluator,
                    BiFunction<AffixTier, Float, String> formatter) {
        this(id, target, category, goldOnly, null, evaluator, formatter,
                (tier, roll) -> new Object[0]);
    }

    public AffixDef(String id,
                    Target target,
                    Category category,
                    boolean goldOnly,
                    @Nullable ChipSystem requiredChipSystem,
                    ToDoubleBiFunction<AffixTier, Float> evaluator,
                    BiFunction<AffixTier, Float, String> formatter) {
        this(id, target, category, goldOnly, requiredChipSystem, evaluator, formatter,
                (tier, roll) -> new Object[0]);
    }

    private AffixDef(String id,
                     Target target,
                     Category category,
                     boolean goldOnly,
                     @Nullable ChipSystem requiredChipSystem,
                     ToDoubleBiFunction<AffixTier, Float> evaluator,
                     BiFunction<AffixTier, Float, String> formatter,
                     BiFunction<AffixTier, Float, Object[]> componentArguments) {
        this.id = id;
        this.target = target;
        this.category = category;
        this.goldOnly = goldOnly;
        this.requiredChipSystem = requiredChipSystem;
        this.evaluator = evaluator;
        this.formatter = formatter;
        this.componentArguments = componentArguments;
    }

    public String id() {
        return id;
    }

    public Target target() {
        return target;
    }

    public Category category() {
        return category;
    }

    public boolean goldOnly() {
        return goldOnly;
    }

    /** 若非 null，表示该筹码词条仅限指定筹码体系抽取/附加（如五行属性词条）。 */
    @Nullable
    public ChipSystem requiredChipSystem() {
        return requiredChipSystem;
    }

    /** 校验该词条是否允许出现在指定筹码体系上（通用体系与不匹配体系不得出现专属五行词条）。 */
    public boolean supportsChipSystem(@Nullable ChipSystem system) {
        return requiredChipSystem == null || requiredChipSystem == system;
    }

    /** 计算该词条在指定品质与 roll（0..1）下的数值（百分比类返回小数比例）。 */
    public double eval(AffixTier tier, float roll) {
        AffixTier effectiveTier = goldOnly ? AffixTier.GOLD : (tier == null ? AffixTier.BLUE : tier);
        float clampedRoll = clampRoll(roll);
        return evaluator.applyAsDouble(effectiveTier, clampedRoll);
    }

    /** 计算该词条的取整数值。 */
    public int evalInt(AffixTier tier, float roll) {
        return (int) Math.round(eval(tier, roll));
    }

    /** 在客户端翻译已注册词条，未注册的定义仍使用自己的格式化器。 */
    public Component formatComponent(AffixTier tier, float roll) {
        AffixTier effectiveTier = goldOnly ? AffixTier.GOLD : (tier == null ? AffixTier.BLUE : tier);
        float clampedRoll = clampRoll(roll);
        if (AffixRegistry.byId(id) != this) {
            return Component.literal(formatter.apply(effectiveTier, clampedRoll));
        }
        return Component.translatable(AffixRegistry.TRANSLATION_KEY_PREFIX + id,
                componentArguments.apply(effectiveTier, clampedRoll));
    }

    /** 保留管理命令使用的原始中文格式。 */
    public String formatText(AffixTier tier, float roll) {
        AffixTier effectiveTier = goldOnly ? AffixTier.GOLD : (tier == null ? AffixTier.BLUE : tier);
        float clampedRoll = clampRoll(roll);
        return formatter.apply(effectiveTier, clampedRoll);
    }

    private static float clampRoll(float roll) {
        if (!Float.isFinite(roll)) {
            return 0.0F;
        }
        return Math.max(0.0F, Math.min(1.0F, roll));
    }

    // ------------------------------------------------------------------
    // 工厂方法（减少注册表样板代码并确保三档严格单调）
    // ------------------------------------------------------------------

    /** 按三档离散整数区间 [min, max] 插值。 */
    public static int pickInt(AffixTier tier, float roll,
                              int blueMin, int blueMax,
                              int purpleMin, int purpleMax,
                              int goldMin, int goldMax) {
        int lo;
        int hi;
        switch (tier) {
            case PURPLE -> {
                lo = purpleMin;
                hi = purpleMax;
            }
            case GOLD -> {
                lo = goldMin;
                hi = goldMax;
            }
            default -> {
                lo = blueMin;
                hi = blueMax;
            }
        }
        if (hi <= lo) {
            return lo;
        }
        int span = hi - lo + 1;
        int offset = Math.min(span - 1, (int) Math.floor(clampRoll(roll) * span));
        return lo + offset;
    }

    /** 整数数值型三档词条工厂（formatTemplate 使用 {@code %d}）。 */
    public static AffixDef intTiered(String id, Target target, Category category,
                                     int bMin, int bMax,
                                     int pMin, int pMax,
                                     int gMin, int gMax,
                                     String formatTemplate) {
        return new AffixDef(
                id,
                target,
                category,
                false,
                null,
                (tier, roll) -> pickInt(tier, roll, bMin, bMax, pMin, pMax, gMin, gMax),
                (tier, roll) -> String.format(formatTemplate,
                        pickInt(tier, roll, bMin, bMax, pMin, pMax, gMin, gMax)),
                (tier, roll) -> new Object[] {
                        pickInt(tier, roll, bMin, bMax, pMin, pMax, gMin, gMax)
                });
    }

    /** 百分比数值型三档词条工厂：区间以整数百分数传入，eval 返回小数比例。 */
    public static AffixDef pctTiered(String id, Target target, Category category,
                                     int bMinPct, int bMaxPct,
                                     int pMinPct, int pMaxPct,
                                     int gMinPct, int gMaxPct,
                                     String formatTemplate) {
        return new AffixDef(
                id,
                target,
                category,
                false,
                null,
                (tier, roll) -> pickInt(tier, roll, bMinPct, bMaxPct, pMinPct, pMaxPct, gMinPct, gMaxPct) / 100.0D,
                (tier, roll) -> String.format(formatTemplate,
                        pickInt(tier, roll, bMinPct, bMaxPct, pMinPct, pMaxPct, gMinPct, gMaxPct)),
                (tier, roll) -> new Object[] {
                        pickInt(tier, roll, bMinPct, bMaxPct, pMinPct, pMaxPct, gMinPct, gMaxPct)
                });
    }

    /** 固定值机制型词条工厂（可用于金色专属机制或固定数值三档机制）。 */
    public static AffixDef fixedMechanic(String id, Target target, boolean goldOnly,
                                         double value, String text) {
        return new AffixDef(id, target, Category.MECHANIC, goldOnly, null, (tier, roll) -> value, (tier, roll) -> text);
    }

    /** 体系专属金色五行属性词条工厂（仅允许在对应筹码体系上抽取与附加）。 */
    public static AffixDef wuxingMechanic(String id, ChipSystem requiredSystem, String text) {
        return new AffixDef(id, Target.CHIP, Category.MECHANIC, true, requiredSystem,
                (tier, roll) -> 1.0D, (tier, roll) -> text);
    }
}
