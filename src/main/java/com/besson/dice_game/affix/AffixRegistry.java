package com.besson.dice_game.affix;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

import com.besson.dice_game.affix.AffixDef.Category;
import com.besson.dice_game.affix.AffixDef.Target;
import com.besson.dice_game.chip.ChipItem;
import com.besson.dice_game.chip.ChipSystem;

import net.minecraft.world.item.ItemStack;

/**
 * 全模组词条静态注册表：包含 22 条筹码词条（17 条基础 + 5 条体系专属金色五行属性）与 14 条效果牌词条，共 36 条。
 *
 * <p>严格遵循《2026.11.28计划文档.txt》第 64~101 行数值范围，且「电量」统一更名为「充能」。
 * 五行映射：火-标记、水-方块、金-充能、木-疗愈、土-赏金；各体系筹码只能刷到对应五行，通用体系无五行。</p>
 */
public final class AffixRegistry {

    public static final String WUXING_FIRE  = "chip_wuxing_fire";
    public static final String WUXING_WATER = "chip_wuxing_water";
    public static final String WUXING_METAL = "chip_wuxing_metal";
    public static final String WUXING_WOOD  = "chip_wuxing_wood";
    public static final String WUXING_EARTH = "chip_wuxing_earth";

    /** 词条描述使用固定前缀和已有词条 ID 组成语言键。 */
    static final String TRANSLATION_KEY_PREFIX = "affix.dice_game.";

    private static final Map<String, AffixDef> BY_ID = new LinkedHashMap<>(48);
    private static final List<AffixDef> CHIP_AFFIXES = new ArrayList<>(22);
    private static final List<AffixDef> CARD_AFFIXES = new ArrayList<>(14);

    static {
        // ================================================================
        // 一、筹码词条（17 条，不含五行）
        // ================================================================

        // 1. 冷却 -5~13s（蓝 5~7 / 紫 8~10 / 金 11~13）
        register(AffixDef.intTiered("chip_cd_flat", Target.CHIP, Category.ATTRIBUTE,
                5, 7, 8, 10, 11, 13, "筹码冷却 -%ds"));

        // 2. 攻击力 +1/2/3（蓝 +1 / 紫 +2 / 金 +3）
        register(AffixDef.intTiered("chip_atk_flat", Target.CHIP, Category.ATTRIBUTE,
                1, 1, 2, 2, 3, 3, "攻击力 +%d"));

        // 3. 移动速度 +2%~6%（蓝 2~3% / 紫 4~5% / 金 6%）
        register(AffixDef.pctTiered("chip_move_speed", Target.CHIP, Category.ATTRIBUTE,
                2, 3, 4, 5, 6, 6, "移动速度 +%d%%"));

        // 4. 受到伤害 -1/2（蓝 -1 / 紫 -1~2 / 金 -2）
        register(AffixDef.intTiered("chip_dmg_reduce_flat", Target.CHIP, Category.ATTRIBUTE,
                1, 1, 1, 2, 2, 2, "受到伤害 -%d"));

        // 5. 挖掘速度 +2%~4%（蓝 2% / 紫 3% / 金 4%）
        register(AffixDef.pctTiered("chip_mine_speed", Target.CHIP, Category.ATTRIBUTE,
                2, 2, 3, 3, 4, 4, "挖掘速度 +%d%%"));

        // 6. 主动技能冷却 -3%~8%（蓝 3~4% / 紫 5~6% / 金 7~8%）
        register(AffixDef.pctTiered("chip_skill_cd_pct", Target.CHIP, Category.ATTRIBUTE,
                3, 4, 5, 6, 7, 8, "主动技能冷却 -%d%%"));

        // 7. 效果牌冷却 -3%~26%（蓝 3~10% / 紫 11~18% / 金 19~26%）
        register(AffixDef.pctTiered("chip_card_cd_pct", Target.CHIP, Category.ATTRIBUTE,
                3, 10, 11, 18, 19, 26, "效果牌冷却 -%d%%"));

        // 8. 效果牌伤害 +1~5（蓝 1~2 / 紫 3 / 金 4~5）
        register(AffixDef.intTiered("chip_card_dmg_flat", Target.CHIP, Category.ATTRIBUTE,
                1, 2, 3, 3, 4, 5, "效果牌伤害 +%d"));

        // 9. 效果牌射程 +3~16（蓝 3~7 / 紫 8~12 / 金 13~16）
        register(AffixDef.intTiered("chip_card_range_flat", Target.CHIP, Category.ATTRIBUTE,
                3, 7, 8, 12, 13, 16, "效果牌射程 +%d"));

        // 10. +1~6 赏金（蓝 1~2 / 紫 3~4 / 金 5~6）
        register(AffixDef.intTiered("chip_bounty_flat", Target.CHIP, Category.ATTRIBUTE,
                1, 2, 3, 4, 5, 6, "赏金 +%d"));

        // 11. 受到伤害时 +1~3 层疗愈，冷却 15s（机制，蓝 1 / 紫 2 / 金 3）
        register(AffixDef.intTiered("chip_hit_heal", Target.CHIP, Category.MECHANIC,
                1, 1, 2, 2, 3, 3, "受伤时 +%d 层疗愈（冷却 15s）"));

        // 12. 进入星斗场时对目标施加 1/2 层标记（机制，蓝 1 / 紫 1~2 / 金 2）
        register(AffixDef.intTiered("chip_arena_mark", Target.CHIP, Category.MECHANIC,
                1, 1, 1, 2, 2, 2, "进入星斗场对目标施加 %d 层标记"));

        // 13. 进入星斗场时对目标施加悬赏，持续 5s（机制，固定 5s）
        register(AffixDef.fixedMechanic("chip_arena_bounty", Target.CHIP, false,
                5.0D, "进入星斗场对目标施加悬赏（持续 5s）"));

        // 14. 充能上限 +1~4（蓝 1 / 紫 2~3 / 金 4）
        register(AffixDef.intTiered("chip_charge_max", Target.CHIP, Category.ATTRIBUTE,
                1, 1, 2, 3, 4, 4, "充能上限 +%d"));

        // 15. 攻击力 +2%~6%（蓝 2~3% / 紫 4~5% / 金 6%）
        register(AffixDef.pctTiered("chip_atk_pct", Target.CHIP, Category.ATTRIBUTE,
                2, 3, 4, 5, 6, 6, "攻击力 +%d%%"));

        // 16. 护甲值 +1~6（蓝 1~2 / 紫 3~4 / 金 5~6）
        register(AffixDef.intTiered("chip_armor_flat", Target.CHIP, Category.ATTRIBUTE,
                1, 2, 3, 4, 5, 6, "护甲值 +%d"));

        // 17. 受到伤害 -3%~9%（蓝 3~5% / 紫 6~7% / 金 8~9%）
        register(AffixDef.pctTiered("chip_dmg_reduce_pct", Target.CHIP, Category.ATTRIBUTE,
                3, 5, 6, 7, 8, 9, "受到伤害 -%d%%"));

        // 18~22. 五行属性词条（金色专属机制，严格绑定对应筹码体系；通用体系不可抽取）
        register(AffixDef.wuxingMechanic(WUXING_FIRE,  ChipSystem.MARK,   "获得火属性"));
        register(AffixDef.wuxingMechanic(WUXING_WATER, ChipSystem.BLOCK,  "获得水属性"));
        register(AffixDef.wuxingMechanic(WUXING_METAL, ChipSystem.TECH,   "获得金属性"));
        register(AffixDef.wuxingMechanic(WUXING_WOOD,  ChipSystem.HEAL,   "获得木属性"));
        register(AffixDef.wuxingMechanic(WUXING_EARTH, ChipSystem.BOUNTY, "获得土属性"));

        // ================================================================
        // 二、效果牌词条（14 条：6 金色专属机制 + 8 三档浮动）
        // ================================================================

        // 1~6. 金色专属机制
        register(AffixDef.fixedMechanic("card_infinite_use", Target.CARD, true,
                180.0D, "使用次数无限（冷却 180s）"));
        register(AffixDef.fixedMechanic("card_next_no_consume", Target.CARD, true,
                1.0D, "下次使用不消耗"));
        register(AffixDef.fixedMechanic("card_clear_effect_cd", Target.CARD, true,
                1.0D, "立刻清除效果牌冷却"));
        register(AffixDef.fixedMechanic("card_gain_bounty", Target.CARD, true,
                1.0D, "使用后获得 1 层赏金"));
        register(AffixDef.fixedMechanic("card_infinite_range", Target.CARD, true,
                1.0D, "射程变为无限"));
        register(AffixDef.fixedMechanic("card_random_event", Target.CARD, true,
                1.0D, "使用后触发随机事件"));

        // 7. 冷却时间 -1%~60%（蓝 1~20% / 紫 21~40% / 金 41~60%）
        register(AffixDef.pctTiered("card_cd_pct", Target.CARD, Category.ATTRIBUTE,
                1, 20, 21, 40, 41, 60, "冷却时间 -%d%%"));

        // 8. 射程 +8~16（蓝 8~10 / 紫 11~13 / 金 14~16）
        register(AffixDef.intTiered("card_range_flat", Target.CARD, Category.ATTRIBUTE,
                8, 10, 11, 13, 14, 16, "射程 +%d"));

        // 9. 使用后自身获得 3~6 层疗愈（蓝 3~4 / 紫 5 / 金 6）
        register(AffixDef.intTiered("card_gain_heal_layers", Target.CARD, Category.ATTRIBUTE,
                3, 4, 5, 5, 6, 6, "使用后获得 %d 层疗愈"));

        // 10. 使用后获得 3~6 方块值（蓝 3~4 / 紫 5 / 金 6）
        register(AffixDef.intTiered("card_gain_block_val", Target.CARD, Category.ATTRIBUTE,
                3, 4, 5, 5, 6, 6, "使用后获得 %d 方块值"));

        // 11. 使用后回复 2~10 生命（蓝 2~4 / 紫 5~7 / 金 8~10）
        register(AffixDef.intTiered("card_heal_flat", Target.CARD, Category.ATTRIBUTE,
                2, 4, 5, 7, 8, 10, "使用后回复 %d 生命"));

        // 12. 使用后回复 12%~36% 生命（蓝 12~20% / 紫 21~28% / 金 29~36%）
        register(AffixDef.pctTiered("card_heal_pct", Target.CARD, Category.ATTRIBUTE,
                12, 20, 21, 28, 29, 36, "使用后回复 %d%% 生命"));

        // 13. 立刻清除主动技能冷却（机制）
        register(AffixDef.fixedMechanic("card_clear_skill_cd", Target.CARD, false,
                1.0D, "立刻清除主动技能冷却"));

        // 14. 使用后获得 3~5 充能（蓝 3 / 紫 4 / 金 5）
        register(AffixDef.intTiered("card_gain_charge", Target.CARD, Category.ATTRIBUTE,
                3, 3, 4, 4, 5, 5, "使用后获得 %d 充能"));
    }

    private AffixRegistry() {
    }

    private static void register(AffixDef def) {
        BY_ID.put(def.id(), def);
        if (def.target() == Target.CHIP) {
            CHIP_AFFIXES.add(def);
        } else {
            CARD_AFFIXES.add(def);
        }
    }

    /** 按词条 ID 查定义，未找到返回 null。 */
    @Nullable
    public static AffixDef byId(@Nullable String id) {
        return id == null ? null : BY_ID.get(id);
    }

    /** 全部已注册词条（只读视图）。 */
    public static Collection<AffixDef> all() {
        return Collections.unmodifiableCollection(BY_ID.values());
    }

    /** 全部 22 条筹码词条（只读视图）。 */
    public static List<AffixDef> chipAffixes() {
        return Collections.unmodifiableList(CHIP_AFFIXES);
    }

    /** 全部 14 条效果牌词条（只读视图）。 */
    public static List<AffixDef> cardAffixes() {
        return Collections.unmodifiableList(CARD_AFFIXES);
    }

    /** 按目标类型取候选词条列表。 */
    public static List<AffixDef> forTarget(Target target) {
        return target == Target.CHIP ? chipAffixes() : cardAffixes();
    }

    /** 返回指定筹码体系对应的五行词条 ID；通用/无体系返回 null。 */
    @Nullable
    public static String wuxingAffixIdOf(@Nullable ChipSystem system) {
        if (system == null) {
            return null;
        }
        return switch (system) {
            case MARK -> WUXING_FIRE;
            case BLOCK -> WUXING_WATER;
            case TECH -> WUXING_METAL;
            case HEAL -> WUXING_WOOD;
            case BOUNTY -> WUXING_EARTH;
            default -> null;
        };
    }

    /** 将五行词条 ID 映射为动态底盘模型/贴图后缀（fire/water/metal/wood/earth）；非五行词条返回 null。 */
    @Nullable
    public static String wuxingElementKey(@Nullable String affixId) {
        if (affixId == null) {
            return null;
        }
        return switch (affixId) {
            case WUXING_FIRE -> "fire";
            case WUXING_WATER -> "water";
            case WUXING_METAL -> "metal";
            case WUXING_WOOD -> "wood";
            case WUXING_EARTH -> "earth";
            default -> null;
        };
    }

    /**
     * 检查筹码物品栈是否已附加与其体系匹配的五行词条，返回对应元素 key（fire/water/metal/wood/earth），未附加返回 null。
     */
    @Nullable
    public static String wuxingElementOf(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty() || !(stack.getItem() instanceof ChipItem chipItem)) {
            return null;
        }
        String expectedAffixId = wuxingAffixIdOf(chipItem.def().system());
        if (expectedAffixId == null) {
            return null;
        }
        AffixComponent comp = AffixComponent.of(stack);
        if (comp.isEmpty()) {
            return null;
        }
        for (AffixEntry entry : comp.entries()) {
            if (expectedAffixId.equals(entry.affixId())) {
                return wuxingElementKey(expectedAffixId);
            }
        }
        return null;
    }
}
