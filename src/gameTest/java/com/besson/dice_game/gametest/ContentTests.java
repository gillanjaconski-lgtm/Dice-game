package com.besson.dice_game.gametest;

import java.util.List;
import com.besson.dice_game.DiceGameMod;
import net.minecraft.advancements.critereon.InventoryChangeTrigger;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** 从本次数据包加载的配方、标签和进度读取实际判定。 */
@GameTestHolder(DiceGameMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ContentTests {
    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, path);
    }

    private static TagKey<Item> checkTag(GameTestHelper h, String path, int expected) {
        var key = TagKey.create(Registries.ITEM, id(path));
        int actual = BuiltInRegistries.ITEM.getTag(key).orElseThrow().size();
        h.assertTrue(actual == expected, path + " 数量 " + actual + "，预期 " + expected);
        return key;
    }

    private static void craft(GameTestHelper h, String name, int width, List<ItemStack> slots) {
        var level = h.getLevel();
        var input = CraftingInput.of(width, slots.size() / width, slots);
        var recipe = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level).orElseThrow();
        h.assertTrue(recipe.id().equals(id(name)), "配方不符 " + recipe.id());
        ItemStack result = recipe.value().assemble(input, level.registryAccess());
        h.assertTrue(result.getCount() == 1 && BuiltInRegistries.ITEM.getKey(result.getItem()).equals(id(name)),
                "产物不符 " + result);
    }

    @GameTest(template = "empty")
    public static void synthesisHouseCards(GameTestHelper h) {
        var cards = checkTag(h, "cards", 42);
        h.assertTrue(DiceGameMod.CARDS.size() == 42, "卡牌注册数量不符");
        h.assertFalse(DiceGameMod.BLANK_CARD.toStack().is(cards), "白卡不应计入成品牌");
        for (var card : DiceGameMod.CARDS.values()) {
            h.assertTrue(card.toStack().is(cards), "标签缺少 " + card.getId());
            craft(h, "synthesis_house", 3, List.of(card.toStack(), card.toStack(), card.toStack(),
                    ItemStack.EMPTY, DiceGameMod.BLANK_CARD.toStack(), ItemStack.EMPTY,
                    new ItemStack(Items.BONE_MEAL), new ItemStack(Items.OAK_SAPLING), new ItemStack(Items.BONE_MEAL)));
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void reforgeAndAdvancement(GameTestHelper h) {
        int expected = ModList.get().isLoaded("create") ? 56 : 54;
        var chips = checkTag(h, "chips", expected);
        h.assertTrue(DiceGameMod.CHIPS.size() == expected, "筹码注册数量不符");
        var advancement = h.getLevel().getServer().getAdvancements().get(id("combat_chip"));
        var trigger = (InventoryChangeTrigger.TriggerInstance) advancement.value().criteria().get("chip").triggerInstance();
        var inv = new TestPlayer(h, "ChipProgress").getInventory();
        h.assertFalse(trigger.matches(inv, new ItemStack(Items.APPLE), 0, 35, 1), "普通物品不应触发筹码进度");
        for (var chip : DiceGameMod.CHIPS.values()) {
            ItemStack stack = chip.toStack();
            h.assertTrue(stack.is(chips), "标签缺少 " + chip.getId());
            craft(h, "reforge_table", 2, List.of(new ItemStack(Items.ANVIL), stack));
            inv.setItem(0, stack);
            h.assertTrue(trigger.matches(inv, stack, 1, 35, 1), "进度条件未识别 " + chip.getId());
        }
        h.succeed();
    }
}
