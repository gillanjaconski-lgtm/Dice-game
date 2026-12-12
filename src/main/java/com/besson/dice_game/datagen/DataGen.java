package com.besson.dice_game.datagen;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import net.minecraft.core.HolderLookup;
import net.minecraft.data.DataGenerator;
import net.minecraft.data.PackOutput;
import net.minecraft.data.loot.LootTableProvider;
import net.minecraft.data.tags.TagsProvider;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.data.ExistingFileHelper;
import net.neoforged.neoforge.data.event.GatherDataEvent;

import com.besson.dice_game.DiceGameMod;

/** 数据生成入口（运行 gradlew runData 生成到 src/generated/resources）。 */
@SuppressWarnings("removal")
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class DataGen {

    private DataGen() {
    }

    @SubscribeEvent
    public static void gatherData(GatherDataEvent event) {
        DataGenerator generator = event.getGenerator();
        PackOutput output = generator.getPackOutput();
        ExistingFileHelper existing = event.getExistingFileHelper();
        CompletableFuture<HolderLookup.Provider> lookup = event.getLookupProvider();

        // 服务端：战利品表（方块掉落自身）
        generator.addProvider(event.includeServer(), new LootTableProvider(output, Set.of(),
                List.of(new LootTableProvider.SubProviderEntry(ModBlockLoot::new,
                        LootContextParamSets.BLOCK)),
                lookup));

        // 服务端：物品 tag 自动派生（技术债第 7 项）。
        // 项目没有 BlockTagsProvider：本 provider 不调用 copy(...)，blockTags 这个 future
        // 在 ItemTagsProvider#createContentsProvider 里只会被 thenCombine 挂上、不会被求值，
        // 所以 TagLookup.empty() 是安全的（不是占位符凑数，是真的用不到）。
        CompletableFuture<TagsProvider.TagLookup<Block>> blockTags =
                CompletableFuture.completedFuture(TagsProvider.TagLookup.empty());
        generator.addProvider(event.includeServer(),
                new ModItemTagsProvider(output, lookup, blockTags, existing));
    }
}
