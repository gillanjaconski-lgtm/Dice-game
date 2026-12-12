package com.besson.dice_game.card;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import javax.annotation.Nullable;

import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;

/**
 * 合成屋定稿 21 张卡牌配方表（1 白卡 + 1 滤镜材料 + 1 对应原版物品）。
 *
 * <p>严格排除标记书页、福/祸、酒葫芦、星愿之力、罪证指认等特殊滤镜卡牌，
 * 仅收录 6 大类共 21 张定稿配方，供服务端 {@link CardCraftService} 与客户端合成屋界面共享。</p>
 */
public final class CardCraftRecipes {

    /** 分类常量（与客户端筛选胶囊及契约保持一致） */
    public static final String GROUP_ATTACK = "attack";
    public static final String GROUP_DEFENSE = "defense";
    public static final String GROUP_FOOD = "food";
    public static final String GROUP_BUFF = "buff";
    public static final String GROUP_DAMAGE = "damage";
    public static final String GROUP_UTILITY = "utility";

    private static final ResourceKey<Potion> KEY_STRENGTH =
            ResourceKey.create(Registries.POTION, ResourceLocation.withDefaultNamespace("strength"));
    private static final ResourceKey<Potion> KEY_LONG_STRENGTH =
            ResourceKey.create(Registries.POTION, ResourceLocation.withDefaultNamespace("long_strength"));
    private static final ResourceKey<Potion> KEY_STRONG_STRENGTH =
            ResourceKey.create(Registries.POTION, ResourceLocation.withDefaultNamespace("strong_strength"));

    private static final ResourceKey<Potion> KEY_REGENERATION =
            ResourceKey.create(Registries.POTION, ResourceLocation.withDefaultNamespace("regeneration"));
    private static final ResourceKey<Potion> KEY_LONG_REGENERATION =
            ResourceKey.create(Registries.POTION, ResourceLocation.withDefaultNamespace("long_regeneration"));
    private static final ResourceKey<Potion> KEY_STRONG_REGENERATION =
            ResourceKey.create(Registries.POTION, ResourceLocation.withDefaultNamespace("strong_regeneration"));

    /**
     * 单张卡牌的合成屋配方。
     *
     * @param cardId         目标卡牌完整 ID（如 {@code "dice_game:attack_mid"}）
     * @param group          分类键（{@code attack / defense / food / buff / damage / utility}）
     * @param filterItem     滤镜材料（红石粉 / 青金石 / 四色染料）
     * @param coreItem       核心原版物品
     * @param requiredPotion 当核心物品为药水时要求的基础药水键（null 表示非药水）
     */
    public record Recipe(
            String cardId,
            String group,
            Item filterItem,
            Item coreItem,
            @Nullable ResourceKey<Potion> requiredPotion) {
    }

    private static final List<Recipe> ALL = List.of(
            // 红攻（7 张，滤镜 = 红石粉）
            new Recipe("dice_game:attack_mid", GROUP_ATTACK, Items.REDSTONE, Items.WOODEN_SWORD, null),
            new Recipe("dice_game:attack_big", GROUP_ATTACK, Items.REDSTONE, Items.IRON_SWORD, null),
            new Recipe("dice_game:attack_xl", GROUP_ATTACK, Items.REDSTONE, Items.DIAMOND_SWORD, null),
            new Recipe("dice_game:attack_extreme", GROUP_ATTACK, Items.REDSTONE, Items.GOLDEN_SWORD, null),
            new Recipe("dice_game:shadow_kill", GROUP_ATTACK, Items.REDSTONE, Items.TRIDENT, null),
            new Recipe("dice_game:charge", GROUP_ATTACK, Items.REDSTONE, Items.POTION, KEY_STRENGTH),
            new Recipe("dice_game:blast", GROUP_ATTACK, Items.REDSTONE, Items.MACE, null),

            // 蓝防（4 张，滤镜 = 青金石）
            new Recipe("dice_game:defense_mid", GROUP_DEFENSE, Items.LAPIS_LAZULI, Items.LEATHER_HELMET, null),
            new Recipe("dice_game:defense_big", GROUP_DEFENSE, Items.LAPIS_LAZULI, Items.IRON_HELMET, null),
            new Recipe("dice_game:defense_xl", GROUP_DEFENSE, Items.LAPIS_LAZULI, Items.DIAMOND_HELMET, null),
            new Recipe("dice_game:dodge_counter", GROUP_DEFENSE, Items.LAPIS_LAZULI, Items.WIND_CHARGE, null),

            // 美食（4 张，滤镜 = 黄绿色染料）
            new Recipe("dice_game:feast", GROUP_FOOD, Items.LIME_DYE, Items.MUSHROOM_STEW, null),
            new Recipe("dice_game:burger", GROUP_FOOD, Items.LIME_DYE, Items.BREAD, null),
            new Recipe("dice_game:donut", GROUP_FOOD, Items.LIME_DYE, Items.COOKIE, null),
            new Recipe("dice_game:suspicious_stew", GROUP_FOOD, Items.LIME_DYE, Items.SUSPICIOUS_STEW, null),

            // 增益（3 张，滤镜 = 橙色染料）
            new Recipe("dice_game:immovable", GROUP_BUFF, Items.ORANGE_DYE, Items.GOLDEN_CHESTPLATE, null),
            new Recipe("dice_game:poison_heal", GROUP_BUFF, Items.ORANGE_DYE, Items.POTION, KEY_REGENERATION),
            new Recipe("dice_game:splash_strength", GROUP_BUFF, Items.ORANGE_DYE, Items.SPLASH_POTION, KEY_STRENGTH),

            // 伤害（2 张，滤镜 = 红色染料；标记书页已排除）
            new Recipe("dice_game:demolition", GROUP_DAMAGE, Items.RED_DYE, Items.TNT, null),
            new Recipe("dice_game:destroy", GROUP_DAMAGE, Items.RED_DYE, Items.BRICK, null),

            // 功能（1 张，滤镜 = 淡蓝色染料；星愿之力已排除）
            new Recipe("dice_game:targeted_assault", GROUP_UTILITY, Items.LIGHT_BLUE_DYE, Items.ENDER_PEARL, null));

    private static final Map<String, Recipe> BY_CARD_ID = new HashMap<>(ALL.size() * 2);

    static {
        for (Recipe r : ALL) {
            BY_CARD_ID.put(r.cardId(), r);
        }
    }

    private CardCraftRecipes() {
    }

    /** 返回全部 21 张定稿配方（不可变列表）。 */
    public static List<Recipe> all() {
        return ALL;
    }

    /** 按卡牌 ID 查询配方（兼容完整 ID 与裸 path；不存在返回 {@code null}）。 */
    @Nullable
    public static Recipe byCardId(String cardId) {
        if (cardId == null || cardId.isEmpty()) {
            return null;
        }
        return BY_CARD_ID.get(CardDef.qualify(cardId));
    }

    /**
     * 判断给定物品栈是否满足配方的核心原版物品要求。
     *
     * <p>药水类配方不设时长与等级限制：优先检查 {@link PotionContents#getAllEffects()}
     * 是否包含对应核心效果（力量 {@link MobEffects#DAMAGE_BOOST} / 再生 {@link MobEffects#REGENERATION}），
     * 兼容普通、延长、强化及任意自定义时长药水；并保留 {@code Potion} key 匹配作为兜底。</p>
     */
    public static boolean matchesCore(ItemStack stack, Recipe recipe) {
        if (stack == null || stack.isEmpty() || recipe == null) {
            return false;
        }
        if (!stack.is(recipe.coreItem())) {
            return false;
        }
        ResourceKey<Potion> required = recipe.requiredPotion();
        if (required == null) {
            return true;
        }
        PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
        if (contents == null) {
            return false;
        }
        Holder<MobEffect> requiredEffect = requiredEffectFor(required);
        if (requiredEffect != null) {
            for (MobEffectInstance inst : contents.getAllEffects()) {
                if (inst != null && inst.getEffect().is(requiredEffect)) {
                    return true;
                }
            }
        }
        ResourceKey<Potion> actual = contents.potion().flatMap(Holder::unwrapKey).orElse(null);
        if (actual == null) {
            return false;
        }
        if (KEY_STRENGTH.equals(required)) {
            return actual.equals(KEY_STRENGTH)
                    || actual.equals(KEY_LONG_STRENGTH)
                    || actual.equals(KEY_STRONG_STRENGTH);
        }
        if (KEY_REGENERATION.equals(required)) {
            return actual.equals(KEY_REGENERATION)
                    || actual.equals(KEY_LONG_REGENERATION)
                    || actual.equals(KEY_STRONG_REGENERATION);
        }
        return actual.equals(required);
    }

    @Nullable
    private static Holder<MobEffect> requiredEffectFor(ResourceKey<Potion> requiredPotion) {
        if (KEY_STRENGTH.equals(requiredPotion)) {
            return MobEffects.DAMAGE_BOOST;
        }
        if (KEY_REGENERATION.equals(requiredPotion)) {
            return MobEffects.REGENERATION;
        }
        return null;
    }

    /** 构造用于界面渲染与悬停提示展示的核心物品栈（药水带正确染色与名称）。 */
    public static ItemStack displayCoreStack(Recipe recipe) {
        if (recipe == null) {
            return ItemStack.EMPTY;
        }
        ResourceKey<Potion> required = recipe.requiredPotion();
        if (required == null) {
            return new ItemStack(recipe.coreItem());
        }
        if (KEY_STRENGTH.equals(required)) {
            return PotionContents.createItemStack(recipe.coreItem(), Potions.STRENGTH);
        }
        if (KEY_REGENERATION.equals(required)) {
            return PotionContents.createItemStack(recipe.coreItem(), Potions.REGENERATION);
        }
        return new ItemStack(recipe.coreItem());
    }

    /**
     * 统计玩家背包中满足条件的物品总数量。
     *
     * <p>仅统计主背包（36 格）与副手，刻意跳过穿戴中的盔甲槽，
     * 防止玩家身上的头盔或胸甲被合成屋误计入或误消耗。</p>
     */
    public static int countMatching(Inventory inv, Predicate<ItemStack> pred) {
        if (inv == null || pred == null) {
            return 0;
        }
        int total = 0;
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack st = inv.items.get(i);
            if (!st.isEmpty() && pred.test(st)) {
                total += st.getCount();
            }
        }
        for (int i = 0; i < inv.offhand.size(); i++) {
            ItemStack st = inv.offhand.get(i);
            if (!st.isEmpty() && pred.test(st)) {
                total += st.getCount();
            }
        }
        return total;
    }
}
