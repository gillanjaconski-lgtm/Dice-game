package com.besson.dice_game.datagen;

import java.util.Set;

import net.minecraft.core.HolderLookup;
import net.minecraft.data.loot.BlockLootSubProvider;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;

import com.besson.dice_game.DiceGameMod;

/** 方块战利品表：骰子方块掉落自身。 */
public class ModBlockLoot extends BlockLootSubProvider {

    protected ModBlockLoot(HolderLookup.Provider registries) {
        super(Set.<Item>of(), FeatureFlags.REGISTRY.allFlags(), registries);
    }

    @Override
    protected void generate() {
        for (var holder : DiceGameMod.DICE_BLOCKS) {
            Block block = holder.get();
            dropSelf(block);
        }
    }

    @Override
    protected Iterable<Block> getKnownBlocks() {
        return DiceGameMod.DICE_BLOCKS.stream().map(h -> (Block) h.get()).toList();
    }
}
