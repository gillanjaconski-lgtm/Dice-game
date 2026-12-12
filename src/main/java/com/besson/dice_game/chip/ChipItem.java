package com.besson.dice_game.chip;

import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

/** 筹码物品（效果待实装，仅承载定义与提示）。 */
public class ChipItem extends Item {

    private final ChipDef def;

    public ChipItem(ChipDef def, Properties properties) {
        super(properties);
        this.def = def;
    }

    public ChipDef def() {
        return def;
    }

    /** 按定义取物品堆（1 个）。 */
    public static ItemStack of(ChipDef def) {
        return new ItemStack(com.besson.dice_game.DiceGameMod.CHIPS.get(def.id()).get());
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip,
                                  TooltipFlag flag) {
        ChipSystem system = def.system();
        String sys = system == ChipSystem.NONE ? "无体系" : system.label();
        // 企划 2026-11-10 §7：不显示品质，点数改用「●」表示，数量 = 占用点数。
        // 2026-11-16：品质系统已移除，点数符号颜色改随「体系」（system.color()）。
        MutableComponent line = Component.literal(sys + " ")
                .withStyle(style -> style.withColor(TextColor.fromRgb(system.color())));
        line.append(Component.literal("●".repeat(def.cost()))
                .withStyle(style -> style.withColor(TextColor.fromRgb(system.color()))));
        tooltip.add(line);
        // 说明文字在 lang 里（chip.dice_game.<id>.desc），支持 § 代码与 {#RRGGBB}…{/}
        tooltip.add(com.besson.dice_game.chip.ChipText.parse(
                com.besson.dice_game.chip.ChipText.colorSystems(
                        com.besson.dice_game.chip.ChipText.resolve(def.desc()))));
        if (net.neoforged.fml.loading.FMLEnvironment.dist
                == net.neoforged.api.distmarker.Dist.CLIENT
                && com.besson.dice_game.chip.ChipStackCount.isStackable(def.id())) {
            int layers = com.besson.dice_game.client.chip.ChipStackClient.of(def.id());
            if (layers > 0) {
                tooltip.add(Component.translatable("tooltip.dice_game.chip_layers", layers)
                        .withStyle(style -> style.withColor(TextColor.fromRgb(def.system().color()))));
            }
        }
        // 词条与词条槽提示（蓝/紫/金彩色）
        com.besson.dice_game.affix.AffixComponent affix = com.besson.dice_game.affix.AffixComponent.of(stack);
        if (!affix.isEmpty() || affix.maxSlots() > com.besson.dice_game.affix.AffixComponent.DEFAULT_MAX_SLOTS) {
            tooltip.addAll(affix.buildTooltipLines());
        }
    }
}
