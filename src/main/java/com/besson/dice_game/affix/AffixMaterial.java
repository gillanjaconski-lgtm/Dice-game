package com.besson.dice_game.affix;

import java.util.Locale;
import java.util.Set;

import javax.annotation.Nullable;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.Item;

/**
 * 词条工坊 7 种材料枚举：控制词条抽取倾向，并分别承担词条精炼（月光之尘）与开槽（阴影之核）职能。
 */
public enum AffixMaterial {

    MOUNTAIN_CORE(
            "mountain_core",
            "山峦之核",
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
            Set.of(
                    "chip_bounty_flat",
                    "chip_arena_bounty",
                    "chip_wuxing_earth",
                    "card_gain_bounty"
            )),

    SHADOW_CORE(
            "shadow_core",
            "阴影之核",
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
    private final String itemKey;
    private final Set<String> biasedAffixes;

    AffixMaterial(String id, String cnName, Set<String> biasedAffixes) {
        this.id = id;
        this.cnName = cnName;
        this.itemKey = "item." + DiceGameMod.MOD_ID + "." + id;
        this.biasedAffixes = biasedAffixes;
    }

    public String id() {
        return id;
    }

    /** 兼容服务端 AffixRoller 的纯文本回包。客户端应使用 displayName()。 */
    public String cnName() {
        return cnName;
    }

    public MutableComponent displayName() {
        return Component.translatableWithFallback(itemKey, cnName);
    }

    public MutableComponent biasText() {
        return Component.translatable(itemKey + ".bias");
    }

    /** 沿用已发布的 .obtain 键，内容仅说明工坊用途。 */
    public MutableComponent usageText() {
        return Component.translatable(itemKey + ".obtain");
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
