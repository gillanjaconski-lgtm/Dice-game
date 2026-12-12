package com.besson.dice_game.affix;

import java.util.Locale;
import java.util.Set;

import javax.annotation.Nullable;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.world.item.Item;

/**
 * 词条工坊 7 种材料枚举：控制词条抽取倾向，并分别承担词条精炼（月光之尘）与开槽（阴影之核）职能。
 */
public enum AffixMaterial {

    MOUNTAIN_CORE(
            "mountain_core",
            "山峦之核",
            "倾向：防御、减伤、护甲、方块值、挖掘速度",
            "获取：山地群系探索或挖掘深层矿脉获取，用于词条工坊淬炼",
            Set.of(
                    "chip_armor_flat",
                    "chip_dmg_reduce_flat",
                    "chip_dmg_reduce_pct",
                    "chip_mine_speed",
                    "chip_wuxing_water",
                    "card_gain_block_val"
            )),

    RIVER_TEAR(
            "river_tear",
            "川河之泪",
            "倾向：疗愈层数、生命回复、受击疗愈",
            "获取：河流与海洋群系探索或垂钓获取，用于词条工坊淬炼",
            Set.of(
                    "chip_hit_heal",
                    "chip_wuxing_wood",
                    "card_gain_heal_layers",
                    "card_heal_flat",
                    "card_heal_pct"
            )),

    LAVA_EMBER(
            "lava_ember",
            "熔岩之烬",
            "倾向：攻击力、效果牌伤害、进场标记",
            "获取：下界或岩浆地貌探索获取，用于词条工坊淬炼",
            Set.of(
                    "chip_atk_flat",
                    "chip_atk_pct",
                    "chip_card_dmg_flat",
                    "chip_arena_mark",
                    "chip_wuxing_fire"
            )),

    TUNDRA_FROST(
            "tundra_frost",
            "冰原之霜",
            "倾向：筹码冷却、主动技能冷却、效果牌冷却",
            "获取：积雪与冰原群系探索获取，用于词条工坊淬炼",
            Set.of(
                    "chip_cd_flat",
                    "chip_skill_cd_pct",
                    "chip_card_cd_pct",
                    "card_cd_pct",
                    "card_clear_skill_cd",
                    "card_clear_effect_cd"
            )),

    ATMOSPHERE_BREATH(
            "atmosphere_breath",
            "大气之息",
            "倾向：移动速度、效果牌射程、充能上限与回复",
            "获取：高空、高原或风息之地探索获取，用于词条工坊淬炼",
            Set.of(
                    "chip_move_speed",
                    "chip_card_range_flat",
                    "chip_charge_max",
                    "chip_wuxing_metal",
                    "card_range_flat",
                    "card_gain_charge",
                    "card_infinite_range"
            )),

    MOONLIGHT_DUST(
            "moonlight_dust",
            "月光之尘",
            "倾向：赏金加成、进场悬赏；亦用于词条精炼升档",
            "获取：夜间或末地探索与星斗事件获取，用于词条工坊淬炼",
            Set.of(
                    "chip_bounty_flat",
                    "chip_arena_bounty",
                    "chip_wuxing_earth",
                    "card_gain_bounty"
            )),

    SHADOW_CORE(
            "shadow_core",
            "阴影之核",
            "倾向：金色机制词条权重提升；亦用于开启新词条槽",
            "获取：深暗之域、地牢或高危生物掉落，用于词条工坊淬炼",
            Set.of(
                    "card_infinite_use",
                    "card_next_no_consume",
                    "card_clear_effect_cd",
                    "card_gain_bounty",
                    "card_infinite_range",
                    "card_random_event",
                    "card_clear_skill_cd",
                    "chip_hit_heal",
                    "chip_arena_mark",
                    "chip_arena_bounty",
                    "chip_wuxing_fire",
                    "chip_wuxing_water",
                    "chip_wuxing_metal",
                    "chip_wuxing_wood",
                    "chip_wuxing_earth"
            ));

    private final String id;
    private final String cnName;
    private final String biasDesc;
    private final String obtainDesc;
    private final Set<String> biasedAffixes;

    AffixMaterial(String id, String cnName, String biasDesc, String obtainDesc, Set<String> biasedAffixes) {
        this.id = id;
        this.cnName = cnName;
        this.biasDesc = biasDesc;
        this.obtainDesc = obtainDesc;
        this.biasedAffixes = biasedAffixes;
    }

    public String id() {
        return id;
    }

    public String cnName() {
        return cnName;
    }

    public String biasDesc() {
        return biasDesc;
    }

    public String obtainDesc() {
        return obtainDesc;
    }

    /** 获取对应的已注册材料物品。 */
    public Item item() {
        return DiceGameMod.AFFIX_MATERIALS.get(this).get();
    }

    /** 该材料提升抽取权重的词条 ID 集合。 */
    public Set<String> biasedAffixes() {
        return biasedAffixes;
    }

    /** 按 ID 查找材料（忽略空白与大小写，支持可选 {@code dice_game:} 前缀）；无效返回 null。 */
    @Nullable
    public static AffixMaterial byId(@Nullable String id) {
        if (id == null) {
            return null;
        }
        String key = id.trim().toLowerCase(Locale.ROOT);
        if (key.isEmpty()) {
            return null;
        }
        if (key.startsWith(DiceGameMod.MOD_ID + ":")) {
            key = key.substring(DiceGameMod.MOD_ID.length() + 1);
        }
        for (AffixMaterial m : values()) {
            if (m.id.equals(key)) {
                return m;
            }
        }
        return null;
    }
}
