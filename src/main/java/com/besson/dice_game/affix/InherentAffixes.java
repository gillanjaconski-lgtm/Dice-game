package com.besson.dice_game.affix;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import javax.annotation.Nullable;

import com.besson.dice_game.affix.AffixDef.Target;
import com.besson.dice_game.card.CardDef;
import com.besson.dice_game.card.CardItem;
import com.besson.dice_game.chip.ChipItem;

import net.minecraft.world.item.ItemStack;

/**
 * 物品固有机制与词条适配资格判定。
 *
 * <ul>
 *   <li>筹码与<b>效果牌</b>可参与词条工坊（战斗牌仅用于星斗场内出牌，不进入效果牌词条池）；</li>
 *   <li>自带同名核心机制的筹码或效果牌会被标记为「固有词条」，抽取机制类词条时自动避开，避免无效重复。</li>
 * </ul>
 */
public final class InherentAffixes {

    /** 筹码 ID（不含 chip_ 前缀） → 固有机制词条 ID 集合 */
    private static final Map<String, Set<String>> CHIP_INHERENT = new HashMap<>();

    /** 效果牌裸 path（如 soda / wish / heal） → 固有机制词条 ID 集合 */
    private static final Map<String, Set<String>> CARD_INHERENT = new HashMap<>();

    static {
        // 筹码自带受击获疗愈机制
        CHIP_INHERENT.put("heal_stance", Set.of("chip_hit_heal"));
        // 筹码自带进场施加标记机制
        CHIP_INHERENT.put("mark_knife", Set.of("chip_arena_mark"));
        CHIP_INHERENT.put("mark_blade", Set.of("chip_arena_mark"));
        // 筹码自带进场施加悬赏机制
        CHIP_INHERENT.put("bounty_wanted", Set.of("chip_arena_bounty"));

        // 效果牌自带「立刻清除效果牌冷却」机制（福、碳酸饮料、星愿之力/命运的指引）
        addCardInherent("heal", "card_clear_effect_cd");
        addCardInherent("soda", "card_clear_effect_cd");
        addCardInherent("wish", "card_clear_effect_cd");
        // 星愿之力（wish）同时自带重置主动技能冷却
        addCardInherent("wish", "card_clear_skill_cd");
        // 兼容历史别称（若存在附属或拓展卡）
        addCardInherent("blessing", "card_clear_effect_cd");
        addCardInherent("wish_power", "card_clear_effect_cd");
        addCardInherent("wish_power", "card_clear_skill_cd");

        // 效果牌本身已是无限射程或仅对自己即点即用：避免刷出无意义的「射程变为无限」
        for (String noFiniteRangePath : new String[] {
                "dice_point", "wish", "extra_dice", "heal", "feast",
                "share_card", "warp", "soda", "icecream",
                "burger", "donut", "free_choice", "poison_heal",
                "immovable", "kings_power", "howling_moto", "wine"
        }) {
            addCardInherent(noFiniteRangePath, "card_infinite_range");
        }
    }

    private InherentAffixes() {
    }

    private static void addCardInherent(String cardPath, String affixId) {
        CARD_INHERENT.computeIfAbsent(cardPath, k -> new HashSet<>()).add(affixId);
    }

    /** 该物品是否允许附加/重铸/精炼词条（仅筹码与效果牌返回 true）。 */
    public static boolean isEligibleForAffix(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        if (stack.getItem() instanceof ChipItem) {
            return true;
        }
        if (stack.getItem() instanceof CardItem card) {
            return card.def().isEffect();
        }
        return false;
    }

    /** 解析物品对应的词条目标类型；不符合条件返回 null。 */
    @Nullable
    public static Target targetOf(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        if (stack.getItem() instanceof ChipItem) {
            return Target.CHIP;
        }
        if (stack.getItem() instanceof CardItem card && card.def().isEffect()) {
            return Target.CARD;
        }
        return null;
    }

    /** 查询物品自带的固有词条 ID 集合（只读，永不为 null）。 */
    public static Set<String> of(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return Set.of();
        }
        if (stack.getItem() instanceof ChipItem chip) {
            Set<String> set = CHIP_INHERENT.get(chip.def().id());
            return set == null ? Set.of() : Collections.unmodifiableSet(set);
        }
        if (stack.getItem() instanceof CardItem card) {
            CardDef def = card.def();
            Set<String> set = CARD_INHERENT.get(def.path());
            return set == null ? Set.of() : Collections.unmodifiableSet(set);
        }
        return Set.of();
    }
}
