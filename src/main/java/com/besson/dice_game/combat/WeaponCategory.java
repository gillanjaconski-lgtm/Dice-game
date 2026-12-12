package com.besson.dice_game.combat;

import java.util.Locale;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.TridentItem;
import net.neoforged.neoforge.common.Tags;

/**
 * 星斗场统一武器分类与标签兼容层（供战斗 HUD、未来常规武器普攻动画与怪物持械判定共用）。
 *
 * <h2>判定优先级（由高到低）</h2>
 * <ol>
 *   <li>本模组显式数据包标签 {@code #dice_game:weapons/<type>}（方便整合包/附属覆盖任意模组武器）；</li>
 *   <li>原版与 NeoForge 通用物品标签（{@code #minecraft:swords} / {@code #minecraft:axes} /
 *       {@code #c:tools/mace} / {@code #c:tools/spear} / {@code #c:tools/bow} / {@code #c:tools/crossbow}）；</li>
 *   <li>原版物品继承树（{@link SwordItem} / {@link AxeItem} / {@link MaceItem} /
 *       {@link TridentItem} / {@link BowItem} / {@link CrossbowItem}）；</li>
 *   <li>通用近战武器标签（{@code #c:tools/melee_weapon} / {@code #minecraft:enchantable/weapon}）
 *       叠加保守的注册名路径关键词细分（避免非武器道具被误判）。</li>
 * </ol>
 */
public enum WeaponCategory {

    SWORD("sword", "animation.dice_game.weapon_sword", true, false),
    AXE("axe", "animation.dice_game.weapon_axe", true, false),
    MACE("mace", "animation.dice_game.weapon_mace", true, false),
    TRIDENT("trident", "animation.dice_game.weapon_trident", true, false),
    BOW("bow", "animation.dice_game.weapon_bow", false, true),
    CROSSBOW("crossbow", "animation.dice_game.weapon_crossbow", false, true),
    OTHER_MELEE("other_melee", "animation.dice_game.weapon_sword", true, false),
    UNARMED("unarmed", "", false, false);

    public static final TagKey<Item> TAG_SWORD = weaponTag("sword");
    public static final TagKey<Item> TAG_AXE = weaponTag("axe");
    public static final TagKey<Item> TAG_MACE = weaponTag("mace");
    public static final TagKey<Item> TAG_TRIDENT = weaponTag("trident");
    public static final TagKey<Item> TAG_BOW = weaponTag("bow");
    public static final TagKey<Item> TAG_CROSSBOW = weaponTag("crossbow");
    public static final TagKey<Item> TAG_MELEE = weaponTag("melee");
    public static final TagKey<Item> TAG_ALL = weaponTag("all");

    private final String key;
    private final String defaultAnimId;
    private final boolean melee;
    private final boolean ranged;

    WeaponCategory(String key, String defaultAnimId, boolean melee, boolean ranged) {
        this.key = key;
        this.defaultAnimId = defaultAnimId;
        this.melee = melee;
        this.ranged = ranged;
    }

    public String key() {
        return key;
    }

    /** 预留给后续常规武器 13 骨普攻动画的默认动画 ID（空串表示徒手）。 */
    public String defaultAnimId() {
        return defaultAnimId;
    }

    public boolean isMelee() {
        return melee;
    }

    public boolean isRanged() {
        return ranged;
    }

    private static TagKey<Item> weaponTag(String name) {
        return TagKey.create(Registries.ITEM,
                ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "weapons/" + name));
    }

    /** 判定该物品是否可拉起「进入星斗场」准星交战提示（覆盖原版 4 武器与所有标签登记的模组近战武器）。 */
    public static boolean isArenaEngageWeapon(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        if (stack.is(TAG_MELEE)) {
            return true;
        }
        return classify(stack).isMelee();
    }

    /** 按优先级将任意 {@link ItemStack} 归类到标准武器大类。 */
    public static WeaponCategory classify(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return UNARMED;
        }
        // 1) 本模组显式标签优先（支持整合包/数据包任意覆盖）
        if (stack.is(TAG_MACE)) {
            return MACE;
        }
        if (stack.is(TAG_TRIDENT)) {
            return TRIDENT;
        }
        if (stack.is(TAG_AXE)) {
            return AXE;
        }
        if (stack.is(TAG_SWORD)) {
            return SWORD;
        }
        if (stack.is(TAG_CROSSBOW)) {
            return CROSSBOW;
        }
        if (stack.is(TAG_BOW)) {
            return BOW;
        }

        // 2) 原版 & NeoForge 标准标签
        if (stack.is(Tags.Items.TOOLS_MACE) || stack.is(ItemTags.MACE_ENCHANTABLE)) {
            return MACE;
        }
        if (stack.is(Tags.Items.TOOLS_SPEAR) || stack.is(ItemTags.TRIDENT_ENCHANTABLE)) {
            return TRIDENT;
        }
        if (stack.is(ItemTags.AXES)) {
            return AXE;
        }
        if (stack.is(ItemTags.SWORDS)) {
            return SWORD;
        }
        if (stack.is(Tags.Items.TOOLS_CROSSBOW) || stack.is(ItemTags.CROSSBOW_ENCHANTABLE)) {
            return CROSSBOW;
        }
        if (stack.is(Tags.Items.TOOLS_BOW) || stack.is(ItemTags.BOW_ENCHANTABLE)) {
            return BOW;
        }

        // 3) 原版类继承判定
        Item item = stack.getItem();
        if (item instanceof MaceItem) {
            return MACE;
        }
        if (item instanceof TridentItem) {
            return TRIDENT;
        }
        if (item instanceof AxeItem) {
            return AXE;
        }
        if (item instanceof SwordItem) {
            return SWORD;
        }
        if (item instanceof CrossbowItem) {
            return CROSSBOW;
        }
        if (item instanceof BowItem) {
            return BOW;
        }

        // 4) 第三方模组近战武器：仅当已挂入通用近战/武器附魔标签时才按路径关键词细分
        if (stack.is(TAG_MELEE)
                || stack.is(Tags.Items.MELEE_WEAPON_TOOLS)
                || stack.is(ItemTags.WEAPON_ENCHANTABLE)
                || stack.is(ItemTags.SHARP_WEAPON_ENCHANTABLE)) {
            return classifyMeleeByPath(item);
        }
        if (stack.is(Tags.Items.RANGED_WEAPON_TOOLS)) {
            String path = BuiltInRegistries.ITEM.getKey(item).getPath().toLowerCase(Locale.ROOT);
            if (path.contains("crossbow")) {
                return CROSSBOW;
            }
            if (path.contains("trident") || path.contains("spear") || path.contains("javelin")) {
                return TRIDENT;
            }
            return BOW;
        }
        return UNARMED;
    }

    private static WeaponCategory classifyMeleeByPath(Item item) {
        String path = BuiltInRegistries.ITEM.getKey(item).getPath().toLowerCase(Locale.ROOT);
        if (containsAny(path, "mace", "hammer", "warhammer", "maul", "flail", "club")) {
            return MACE;
        }
        if (containsAny(path, "trident", "spear", "lance", "pike", "javelin", "halberd", "glaive", "naginata")) {
            return TRIDENT;
        }
        if (containsAny(path, "axe", "cleaver", "hatchet", "tomahawk", "scythe")) {
            return AXE;
        }
        if (containsAny(path, "sword", "katana", "greatsword", "claymore", "blade", "saber", "sabre",
                "rapier", "dagger", "knife", "cutlass", "scimitar", "longsword")) {
            return SWORD;
        }
        return OTHER_MELEE;
    }

    private static boolean containsAny(String text, String... tokens) {
        for (String t : tokens) {
            if (text.contains(t)) {
                return true;
            }
        }
        return false;
    }
}
