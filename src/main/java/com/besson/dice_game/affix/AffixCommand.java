package com.besson.dice_game.affix;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.affix.AffixDef.Category;
import com.besson.dice_game.affix.AffixDef.Target;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.net.AffixWorkshopOpenPayload;
import com.besson.dice_game.net.ModPayloads;
import com.besson.dice_game.tile.TileEffects;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 词条工坊与调试命令 {@code /diceaffix}：
 * <ul>
 *   <li>{@code /diceaffix open [tab]}：所有玩家可用，打开词条工坊界面；</li>
 *   <li>{@code /diceaffix mats [count]}：OP 2 级，发放全部 7 种材料；</li>
 *   <li>{@code /diceaffix roll [materialId]}：OP 2 级，为主手筹码/效果牌无消耗补满并重掷词条；</li>
 *   <li>{@code /diceaffix add <affixId> <tier>}：OP 2 级，为主手物品添加指定词条与档位；</li>
 *   <li>{@code /diceaffix clear}：OP 2 级，清空主手物品词条；</li>
 *   <li>{@code /diceaffix slot <n>}：OP 2 级，设置主手物品词条槽上限（3~5）。</li>
 * </ul>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class AffixCommand {

    private AffixCommand() {
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("diceaffix")
                .then(Commands.literal("open")
                        .executes(ctx -> openWorkshop(ctx.getSource(), 0))
                        .then(Commands.argument("tab", IntegerArgumentType.integer(0, 2))
                                .executes(ctx -> openWorkshop(ctx.getSource(),
                                        IntegerArgumentType.getInteger(ctx, "tab")))))
                .then(Commands.literal("workshop")
                        .executes(ctx -> openWorkshop(ctx.getSource(), 0))
                        .then(Commands.argument("tab", IntegerArgumentType.integer(0, 2))
                                .executes(ctx -> openWorkshop(ctx.getSource(),
                                        IntegerArgumentType.getInteger(ctx, "tab")))))
                .then(Commands.literal("mats")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> giveMaterials(ctx.getSource(), 16))
                        .then(Commands.argument("count", IntegerArgumentType.integer(1, 64))
                                .executes(ctx -> giveMaterials(ctx.getSource(),
                                        IntegerArgumentType.getInteger(ctx, "count")))))
                .then(Commands.literal("roll")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> debugRoll(ctx.getSource(), null))
                        .then(Commands.argument("materialId", StringArgumentType.word())
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(
                                        materialIds(), builder))
                                .executes(ctx -> debugRoll(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "materialId")))))
                .then(Commands.literal("add")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.argument("affixId", StringArgumentType.word())
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(
                                        affixIds(), builder))
                                .then(Commands.argument("tier", StringArgumentType.word())
                                        .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(
                                                List.of("blue", "purple", "gold"), builder))
                                        .executes(ctx -> debugAdd(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "affixId"),
                                                StringArgumentType.getString(ctx, "tier"))))))
                .then(Commands.literal("clear")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> debugClear(ctx.getSource())))
                .then(Commands.literal("slot")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.argument("n", IntegerArgumentType.integer(
                                AffixComponent.DEFAULT_MAX_SLOTS, AffixComponent.HARD_MAX_SLOTS))
                                .executes(ctx -> debugSetSlot(ctx.getSource(),
                                        IntegerArgumentType.getInteger(ctx, "n"))))));
    }

    private static int openWorkshop(CommandSourceStack src, int tab) throws CommandSyntaxException {
        ServerPlayer sp = src.getPlayerOrException();
        int clampedTab = Math.max(0, Math.min(2, tab));
        ModPayloads.setWorkshopMode(sp, AffixWorkshopOpenPayload.MODE_ALL);
        PacketDistributor.sendToPlayer(sp, new AffixWorkshopOpenPayload(
                Coins.get(sp), clampedTab, AffixWorkshopOpenPayload.MODE_ALL));
        return 1;
    }

    private static int giveMaterials(CommandSourceStack src, int count) throws CommandSyntaxException {
        ServerPlayer sp = src.getPlayerOrException();
        for (AffixMaterial mat : AffixMaterial.values()) {
            TileEffects.give(sp, new ItemStack(mat.item(), count));
        }
        src.sendSuccess(() -> Component.literal("已发放全部 7 种词条材料 ×" + count), false);
        return 1;
    }

    private static int debugRoll(CommandSourceStack src, String materialId) throws CommandSyntaxException {
        ServerPlayer sp = src.getPlayerOrException();
        ItemStack stack = sp.getMainHandItem();
        Target target = InherentAffixes.targetOf(stack);
        if (target == null) {
            src.sendFailure(Component.literal("请先在主手持有一枚筹码或一张效果牌"));
            return 0;
        }
        AffixMaterial mat = null;
        if (materialId != null && !materialId.isBlank()) {
            mat = AffixMaterial.byId(materialId);
            if (mat == null) {
                src.sendFailure(Component.literal("未知材料 ID：" + materialId));
                return 0;
            }
        }
        AffixComponent comp = AffixComponent.of(stack);
        var chipSystem = AffixRoller.chipSystemOf(stack);
        Set<String> blocked = new HashSet<>(InherentAffixes.of(stack));
        List<AffixEntry> rolled = new ArrayList<>(comp.maxSlots());
        for (int i = 0; i < comp.maxSlots(); i++) {
            AffixEntry entry = AffixRoller.rollSingle(target, chipSystem, mat, blocked, sp.getRandom());
            if (entry == null) {
                break;
            }
            AffixDef def = AffixRegistry.byId(entry.affixId());
            if (def != null && def.category() == Category.MECHANIC) {
                blocked.add(def.id());
            }
            rolled.add(entry);
        }
        AffixComponent.set(stack, comp.withEntries(rolled));
        AffixRoller.syncInventory(sp);
        src.sendSuccess(() -> Component.literal("已为主手物品随机生成 " + rolled.size() + " 条词条"), false);
        return 1;
    }

    private static int debugAdd(CommandSourceStack src, String affixId, String tierArg) throws CommandSyntaxException {
        ServerPlayer sp = src.getPlayerOrException();
        ItemStack stack = sp.getMainHandItem();
        Target target = InherentAffixes.targetOf(stack);
        if (target == null) {
            src.sendFailure(Component.literal("请先在主手持有一枚筹码或一张效果牌"));
            return 0;
        }
        AffixDef def = AffixRegistry.byId(affixId);
        if (def == null) {
            src.sendFailure(Component.literal("未知词条 ID：" + affixId));
            return 0;
        }
        if (def.target() != target) {
            src.sendFailure(Component.literal("词条 " + affixId + " 不适用于当前主手物品类型"));
            return 0;
        }
        if (target == Target.CHIP && !def.supportsChipSystem(AffixRoller.chipSystemOf(stack))) {
            var req = def.requiredChipSystem();
            src.sendFailure(Component.literal("词条 " + affixId + " 仅适用于「"
                    + (req == null ? "指定" : req.label()) + "」体系筹码"));
            return 0;
        }
        AffixTier tier = parseTier(tierArg);
        if (tier == null) {
            src.sendFailure(Component.literal("无效档位：" + tierArg + "（请使用 blue / purple / gold）"));
            return 0;
        }
        if (def.goldOnly()) {
            tier = AffixTier.GOLD;
        }
        AffixComponent comp = AffixComponent.of(stack);
        if (!comp.hasEmptySlot()) {
            src.sendFailure(Component.literal("主手物品词条槽已满（" + comp.usedSlots() + "/" + comp.maxSlots() + "）"));
            return 0;
        }
        AffixEntry entry = new AffixEntry(def.id(), tier, 0.5F, false);
        List<AffixEntry> next = new ArrayList<>(comp.entries());
        next.add(entry);
        AffixComponent.set(stack, comp.withEntries(next));
        AffixRoller.syncInventory(sp);
        final AffixTier finalTier = tier;
        src.sendSuccess(() -> Component.literal(
                "已添加词条：[" + finalTier.label() + "] " + def.formatText(finalTier, entry.roll())), false);
        return 1;
    }

    private static int debugClear(CommandSourceStack src) throws CommandSyntaxException {
        ServerPlayer sp = src.getPlayerOrException();
        ItemStack stack = sp.getMainHandItem();
        if (!InherentAffixes.isEligibleForAffix(stack)) {
            src.sendFailure(Component.literal("请先在主手持有一枚筹码或一张效果牌"));
            return 0;
        }
        AffixComponent.set(stack, AffixComponent.EMPTY);
        AffixRoller.syncInventory(sp);
        src.sendSuccess(() -> Component.literal("已清空主手物品全部词条并重置槽位上限"), false);
        return 1;
    }

    private static int debugSetSlot(CommandSourceStack src, int slots) throws CommandSyntaxException {
        ServerPlayer sp = src.getPlayerOrException();
        ItemStack stack = sp.getMainHandItem();
        if (!InherentAffixes.isEligibleForAffix(stack)) {
            src.sendFailure(Component.literal("请先在主手持有一枚筹码或一张效果牌"));
            return 0;
        }
        AffixComponent comp = AffixComponent.of(stack);
        AffixComponent.set(stack, comp.withMaxSlots(slots));
        AffixRoller.syncInventory(sp);
        src.sendSuccess(() -> Component.literal("已将主手物品词条槽上限设为 " + slots), false);
        return 1;
    }

    private static AffixTier parseTier(String raw) {
        if (raw == null) {
            return null;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "0", "blue", "b", "蓝" -> AffixTier.BLUE;
            case "1", "purple", "p", "紫" -> AffixTier.PURPLE;
            case "2", "gold", "g", "金" -> AffixTier.GOLD;
            default -> null;
        };
    }

    private static List<String> materialIds() {
        List<String> ids = new ArrayList<>(AffixMaterial.values().length);
        for (AffixMaterial m : AffixMaterial.values()) {
            ids.add(m.id());
        }
        return ids;
    }

    private static List<String> affixIds() {
        List<String> ids = new ArrayList<>(AffixRegistry.all().size());
        for (AffixDef def : AffixRegistry.all()) {
            ids.add(def.id());
        }
        return ids;
    }
}
