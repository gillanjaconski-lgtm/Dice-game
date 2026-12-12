package com.besson.dice_game.affix;

import java.util.List;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.ChatFormatting;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

/**
 * 词条工坊材料物品：悬浮展示两行提示（倾向方向 + 获取途径，优先读取语言文件并兜底枚举中文）。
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
        String biasKey = "item." + DiceGameMod.MOD_ID + "." + material.id() + ".bias";
        String obtainKey = "item." + DiceGameMod.MOD_ID + "." + material.id() + ".obtain";
        Language lang = Language.getInstance();
        String biasText = lang.has(biasKey) ? lang.getOrDefault(biasKey) : material.biasDesc();
        String obtainText = lang.has(obtainKey) ? lang.getOrDefault(obtainKey) : material.obtainDesc();
        tooltip.add(Component.literal(biasText).withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.literal(obtainText).withStyle(ChatFormatting.GRAY));
    }
}
