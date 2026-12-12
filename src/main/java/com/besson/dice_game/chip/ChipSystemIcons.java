package com.besson.dice_game.chip;

import javax.annotation.Nullable;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.resources.ResourceLocation;

/** 体系图标工具（贴图位于 textures/gui/chip/system_*.png，原始 160×160）。 */
public final class ChipSystemIcons {

    /** 图标原始边长 */
    public static final int RAW_SIZE = 128;

    private ChipSystemIcons() {
    }

    @Nullable
    public static ResourceLocation of(ChipSystem system) {
        if (!system.hasIcon()) {
            return null;
        }
        return ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID,
                "textures/gui/chip/" + system.iconName() + ".png");
    }
}
