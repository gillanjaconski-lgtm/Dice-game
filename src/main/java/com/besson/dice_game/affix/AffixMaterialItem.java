package com.besson.dice_game.affix;

import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

/**
 * 词条工坊材料物品：与工坊共用抽取倾向及用途提示。
 */
public class AffixMaterialItem extends Item {

    private final AffixMaterial material;

    public AffixMaterialItem(AffixMaterial material, Properties properties) {
        super(properties);
        this.material = material;
    }

    public AffixMaterial material() {
        return material;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(material.biasText().withStyle(ChatFormatting.AQUA));
        tooltip.add(material.usageText().withStyle(ChatFormatting.GRAY));
    }
}
