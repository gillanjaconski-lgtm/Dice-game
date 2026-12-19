package com.besson.dice_game.affix;

import java.util.ArrayList;
import java.util.List;

import com.besson.dice_game.DiceGameMod;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.ChatFormatting;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;

/**
 * 物品词条数据组件（挂在筹码与效果牌 {@link ItemStack} 上）。
 *
 * @param maxSlots 已解锁词条槽上限（默认 3，最高 5）
 * @param entries  已附加的词条列表
 */
public record AffixComponent(int maxSlots, List<AffixEntry> entries) {

    /** 默认词条槽上限 */
    public static final int DEFAULT_MAX_SLOTS = 3;
    /** 词条槽硬上限 */
    public static final int HARD_MAX_SLOTS = 5;
    /** 空词条组件单例 */
    public static final AffixComponent EMPTY = new AffixComponent(DEFAULT_MAX_SLOTS, List.of());

    public static final Codec<AffixComponent> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.optionalFieldOf("max_slots", DEFAULT_MAX_SLOTS).forGetter(AffixComponent::maxSlots),
            AffixEntry.CODEC.listOf().optionalFieldOf("entries", List.of()).forGetter(AffixComponent::entries))
            .apply(i, AffixComponent::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, AffixComponent> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, AffixComponent::maxSlots,
                    AffixEntry.STREAM_CODEC.apply(ByteBufCodecs.list()), AffixComponent::entries,
                    AffixComponent::new);

    public AffixComponent {
        maxSlots = Math.max(DEFAULT_MAX_SLOTS, Math.min(HARD_MAX_SLOTS, maxSlots));
        if (entries == null || entries.isEmpty()) {
            entries = List.of();
        } else if (entries.size() > maxSlots) {
            entries = List.copyOf(entries.subList(0, maxSlots));
        } else {
            entries = List.copyOf(entries);
        }
    }

    /** 安全读取物品上的词条组件，永不返回 null。 */
    public static AffixComponent of(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return EMPTY;
        }
        AffixComponent comp = stack.get(DiceGameMod.AFFIX_DATA.get());
        return comp == null ? EMPTY : comp;
    }

    /** 写入词条组件；为空且默认槽位上限时自动清理组件以保持 NBT 干净。 */
    public static void set(ItemStack stack, AffixComponent comp) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        if (comp == null || (comp.isEmpty() && comp.maxSlots() == DEFAULT_MAX_SLOTS)) {
            stack.remove(DiceGameMod.AFFIX_DATA.get());
            return;
        }
        stack.set(DiceGameMod.AFFIX_DATA.get(), comp);
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    public int usedSlots() {
        return entries.size();
    }

    public boolean hasEmptySlot() {
        return entries.size() < maxSlots;
    }

    public boolean canUnlockSlot() {
        return maxSlots < HARD_MAX_SLOTS;
    }

    public AffixComponent withMaxSlots(int nextMaxSlots) {
        return new AffixComponent(nextMaxSlots, entries);
    }

    public AffixComponent withEntries(List<AffixEntry> nextEntries) {
        return new AffixComponent(maxSlots, nextEntries);
    }

    /**
     * 构建悬浮提示行（槽位标题 + 蓝/紫/金彩色词条行 + 空槽提示），供筹码/卡牌 Tooltip 直接追加。
     */
    public List<Component> buildTooltipLines() {
        List<Component> lines = new ArrayList<>();
        lines.add(Component.translatable("tooltip.dice_game.affix.slots", usedSlots(), maxSlots)
                .withStyle(ChatFormatting.GRAY));
        for (AffixEntry entry : entries) {
            AffixDef def = AffixRegistry.byId(entry.affixId());
            AffixTier tier = entry.tier();
            MutableComponent line = Component.literal("  [")
                    .append(Component.translatable(tierTranslationKey(tier)))
                    .append("] ")
                    .append(def != null
                            ? def.formatComponent(tier, entry.roll())
                            : Component.literal(entry.affixId()))
                    .withStyle(style -> style.withColor(TextColor.fromRgb(tier.rgb())));
            if (entry.locked()) {
                line.append(Component.translatable("tooltip.dice_game.affix.locked")
                        .withStyle(ChatFormatting.GOLD));
            }
            lines.add(line);
        }
        int emptyCount = maxSlots - usedSlots();
        if (emptyCount > 0) {
            lines.add(Component.translatable("tooltip.dice_game.affix.empty_slots", emptyCount)
                    .withStyle(ChatFormatting.DARK_GRAY));
        }
        return lines;
    }

    private static String tierTranslationKey(AffixTier tier) {
        return switch (tier) {
            case BLUE -> "tooltip.dice_game.affix.tier.blue";
            case PURPLE -> "tooltip.dice_game.affix.tier.purple";
            case GOLD -> "tooltip.dice_game.affix.tier.gold";
        };
    }
}
