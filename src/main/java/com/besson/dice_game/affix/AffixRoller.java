package com.besson.dice_game.affix;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.annotation.Nullable;

import com.besson.dice_game.affix.AffixDef.Category;
import com.besson.dice_game.affix.AffixDef.Target;
import com.besson.dice_game.chip.ChipItem;
import com.besson.dice_game.chip.ChipSystem;
import com.besson.dice_game.data.Coins;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * 词条工坊服务端权威结算引擎：附加词条、刷新重铸、锁定切换、材料精炼升档与开启新词条槽。
 */
public final class AffixRoller {

    /** 统一操作结果回包数据（与网络包字段一一对应）。 */
    public record OpResult(boolean ok, Component message, int newCoins, boolean highlightSuccess) {
    }

    private static final int COST_ATTACH = 10;
    private static final int COST_REROLL_BASE = 15;
    private static final int COST_LOCK_ONE = 10;
    private static final int COST_LOCK_TWO = 25;

    private static final int WEIGHT_NORMAL = 10;
    private static final int WEIGHT_BIASED = 35;
    private static final int WEIGHT_GOLD_ONLY_NORMAL = 4;
    private static final int WEIGHT_GOLD_ONLY_SHADOW = 22;
    private static final int WEIGHT_GOLD_ONLY_OTHER_BIAS = 14;

    private AffixRoller() {
    }

    // ------------------------------------------------------------------
    // 静态费用查询（供客户端 GUI 实时预览，与服务端扣费完全同源）
    // ------------------------------------------------------------------

    public static int attachCost() {
        return COST_ATTACH;
    }

    public static int rerollCost(@Nullable AffixComponent comp) {
        int locked = 0;
        if (comp != null) {
            for (AffixEntry e : comp.entries()) {
                // 五行属性永久保留，不计入锁定费
                if (e.locked() && !WuxingRules.isWuxingAffix(e.affixId())) {
                    locked++;
                }
            }
        }
        int lockFee = locked >= 2 ? COST_LOCK_TWO : (locked == 1 ? COST_LOCK_ONE : 0);
        return COST_REROLL_BASE + lockFee;
    }

    public static int refineCoins(@Nullable AffixTier curTier) {
        if (curTier == AffixTier.BLUE) {
            return 20;
        }
        if (curTier == AffixTier.PURPLE) {
            return 40;
        }
        return 0;
    }

    public static int refineDust(@Nullable AffixTier curTier) {
        if (curTier == AffixTier.BLUE) {
            return 2;
        }
        if (curTier == AffixTier.PURPLE) {
            return 5;
        }
        return 0;
    }

    public static int unlockCoins(int curMax) {
        return switch (curMax) {
            case 3 -> 50;
            case 4 -> 100;
            default -> 0;
        };
    }

    public static int unlockShadows(int curMax) {
        return switch (curMax) {
            case 3 -> 3;
            case 4 -> 6;
            default -> 0;
        };
    }

    // ------------------------------------------------------------------
    // 服务端权威操作入口
    // ------------------------------------------------------------------

    /**
     * 附加 1 条新词条（消耗 10 金币 + 可选 1 个倾向材料），直至填满当前槽位上限。
     */
    public static OpResult attach(ServerPlayer sp, int invSlot, @Nullable String materialId) {
        return attach(sp, invSlot, materialId, false);
    }

    /**
     * 附加 1 条新词条；当 {@code ignoreMaterial == true} 或 {@code materialId} 为空时仅扣基础 10 金币、不消耗材料。
     */
    public static OpResult attach(ServerPlayer sp, int invSlot, @Nullable String materialId, boolean ignoreMaterial) {
        ItemStack stack = getEligibleStack(sp, invSlot);
        if (stack == null) {
            return fail(sp, Component.translatable("gui.dice_game.workshop.forge.select"));
        }
        Target target = InherentAffixes.targetOf(stack);
        if (target == null) {
            return fail(sp, resultMessage("attach.unsupported"));
        }
        AffixComponent comp = AffixComponent.of(stack);
        if (!comp.hasEmptySlot()) {
            return fail(sp, resultMessage("attach.full"));
        }
        AffixMaterial mat = null;
        if (!ignoreMaterial && materialId != null && !materialId.isBlank()) {
            mat = AffixMaterial.byId(materialId);
            if (mat == null) {
                return fail(sp, resultMessage("unknown_material"));
            }
            if (countItem(sp, mat.item()) < 1) {
                return fail(sp, Component.translatable("gui.dice_game.workshop.cost.missing", mat.displayName()));
            }
        }
        int cost = attachCost();
        if (!Coins.canPay(sp, cost)) {
            return fail(sp, insufficientCoinsMsg(sp, cost));
        }

        Set<String> blockedMechanics = new HashSet<>(InherentAffixes.of(stack));
        for (AffixEntry existing : comp.entries()) {
            AffixDef def = AffixRegistry.byId(existing.affixId());
            if (def != null && def.category() == Category.MECHANIC) {
                blockedMechanics.add(def.id());
            }
            if (WuxingRules.isWuxingAffix(existing.affixId())) {
                blockAllWuxing(blockedMechanics);
            }
        }
        ChipSystem chipSystem = chipSystemOf(stack);
        AffixEntry rolled = rollSingle(target, chipSystem, mat, blockedMechanics, sp.getRandom());
        if (rolled == null) {
            return fail(sp, resultMessage("attach.no_candidates"));
        }

        if (stack.getCount() != 1) {
            return fail(sp, resultMessage("split_stack"));
        }
        if (!Coins.pay(sp, cost)) {
            return fail(sp, insufficientCoinsMsg(sp, cost));
        }
        if (mat != null) {
            consumeItem(sp, mat.item(), 1);
        }

        List<AffixEntry> next = new ArrayList<>(comp.entries());
        next.add(rolled);
        AffixComponent.set(stack, comp.withEntries(next));
        syncInventory(sp);

        return ok(sp, resultMessage("attach.success", tierName(rolled.tier()), affixDescription(rolled)), true);
    }

    /**
     * 刷新重铸未锁定的全部非五行词条（15 金币 + 锁 1 条 10 币 / 锁 2 条 25 币 + 可选 1 个倾向材料）；
     * 五行词条强制永久保留且不可洗掉或覆盖。
     */
    public static OpResult reroll(ServerPlayer sp, int invSlot, @Nullable String materialId) {
        return reroll(sp, invSlot, materialId, false);
    }

    /**
     * 刷新重铸未锁定的全部非五行词条；当 {@code ignoreMaterial == true} 或 {@code materialId} 为空时不消耗材料。
     */
    public static OpResult reroll(ServerPlayer sp, int invSlot, @Nullable String materialId, boolean ignoreMaterial) {
        ItemStack stack = getEligibleStack(sp, invSlot);
        if (stack == null) {
            return fail(sp, Component.translatable("gui.dice_game.workshop.forge.select"));
        }
        Target target = InherentAffixes.targetOf(stack);
        if (target == null) {
            return fail(sp, resultMessage("reroll.unsupported"));
        }
        AffixComponent comp = AffixComponent.of(stack);
        if (comp.isEmpty()) {
            return fail(sp, resultMessage("reroll.empty"));
        }
        int rerollableCount = 0;
        int nonWuxingTotal = 0;
        for (AffixEntry e : comp.entries()) {
            if (!WuxingRules.isWuxingAffix(e.affixId())) {
                nonWuxingTotal++;
                if (!e.locked()) {
                    rerollableCount++;
                }
            }
        }
        if (rerollableCount <= 0) {
            if (nonWuxingTotal <= 0) {
                return fail(sp, Component.translatable("gui.dice_game.workshop.forge.only_permanent"));
            }
            return fail(sp, Component.translatable("gui.dice_game.workshop.forge.all_locked"));
        }

        AffixMaterial mat = null;
        if (!ignoreMaterial && materialId != null && !materialId.isBlank()) {
            mat = AffixMaterial.byId(materialId);
            if (mat == null) {
                return fail(sp, resultMessage("unknown_material"));
            }
            if (countItem(sp, mat.item()) < 1) {
                return fail(sp, Component.translatable("gui.dice_game.workshop.cost.missing", mat.displayName()));
            }
        }
        int cost = rerollCost(comp);
        if (!Coins.canPay(sp, cost)) {
            return fail(sp, insufficientCoinsMsg(sp, cost));
        }

        Set<String> blockedMechanics = new HashSet<>(InherentAffixes.of(stack));
        for (AffixEntry e : comp.entries()) {
            boolean isWuxing = WuxingRules.isWuxingAffix(e.affixId());
            if (e.locked() || isWuxing) {
                AffixDef def = AffixRegistry.byId(e.affixId());
                if (def != null && def.category() == Category.MECHANIC) {
                    blockedMechanics.add(def.id());
                }
            }
            if (isWuxing) {
                blockAllWuxing(blockedMechanics);
            }
        }

        ChipSystem chipSystem = chipSystemOf(stack);
        List<AffixEntry> next = new ArrayList<>(comp.entries().size());
        boolean hitGold = false;
        for (AffixEntry e : comp.entries()) {
            boolean isWuxing = WuxingRules.isWuxingAffix(e.affixId());
            if (isWuxing) {
                // 五行词条强制永久保留；若旧存档残留锁定标记顺手清掉，避免占锁位/收锁费
                next.add(e.locked() ? e.withLocked(false) : e);
            } else if (e.locked()) {
                next.add(e);
            } else {
                AffixEntry rolled = rollSingle(target, chipSystem, mat, blockedMechanics, sp.getRandom());
                if (rolled == null) {
                    return fail(sp, resultMessage("reroll.no_candidates"));
                }
                AffixDef def = AffixRegistry.byId(rolled.affixId());
                if (def != null && def.category() == Category.MECHANIC) {
                    blockedMechanics.add(def.id());
                }
                if (WuxingRules.isWuxingAffix(rolled.affixId())) {
                    blockAllWuxing(blockedMechanics);
                }
                if (rolled.tier() == AffixTier.GOLD) {
                    hitGold = true;
                }
                next.add(rolled);
            }
        }

        if (stack.getCount() != 1) {
            return fail(sp, resultMessage("split_stack"));
        }
        if (!Coins.pay(sp, cost)) {
            return fail(sp, insufficientCoinsMsg(sp, cost));
        }
        if (mat != null) {
            consumeItem(sp, mat.item(), 1);
        }
        AffixComponent.set(stack, comp.withEntries(next));
        syncInventory(sp);

        Component msg = hitGold ? resultMessage("reroll.gold") : resultMessage("reroll.success", rerollableCount);
        return ok(sp, msg, true);
    }

    /**
     * 切换指定索引词条的锁定状态（最多同时锁定 {@code min(2, maxSlots - 1)} 且至少保留 1 条可重铸的非五行词条）；
     * 五行词条永久保留，无需锁定。
     */
    public static OpResult toggleLock(ServerPlayer sp, int invSlot, int entryIndex) {
        ItemStack stack = getEligibleStack(sp, invSlot);
        if (stack == null) {
            return fail(sp, Component.translatable("gui.dice_game.workshop.action.select"));
        }
        AffixComponent comp = AffixComponent.of(stack);
        if (entryIndex < 0 || entryIndex >= comp.entries().size()) {
            return fail(sp, resultMessage("lock.invalid"));
        }
        AffixEntry target = comp.entries().get(entryIndex);
        if (WuxingRules.isWuxingAffix(target.affixId())) {
            if (target.locked() && stack.getCount() == 1) {
                List<AffixEntry> next = new ArrayList<>(comp.entries());
                next.set(entryIndex, target.withLocked(false));
                AffixComponent.set(stack, comp.withEntries(next));
                syncInventory(sp);
                return ok(sp, resultMessage("lock.cleared"), false);
            }
            return fail(sp, Component.translatable("gui.dice_game.workshop.forge.permanent_hint"));
        }
        boolean nextLock = !target.locked();
        if (nextLock) {
            int nonWuxingCount = 0;
            int currentLocks = 0;
            for (AffixEntry e : comp.entries()) {
                if (!WuxingRules.isWuxingAffix(e.affixId())) {
                    nonWuxingCount++;
                    if (e.locked()) {
                        currentLocks++;
                    }
                }
            }
            int maxAllowedLocks = Math.min(2, Math.min(comp.maxSlots() - 1, nonWuxingCount - 1));
            if (maxAllowedLocks <= 0 || currentLocks >= maxAllowedLocks) {
                return fail(sp, resultMessage("lock.limit"));
            }
        }
        if (stack.getCount() != 1) {
            return fail(sp, resultMessage("split_stack"));
        }
        List<AffixEntry> next = new ArrayList<>(comp.entries());
        next.set(entryIndex, target.withLocked(nextLock));
        AffixComponent.set(stack, comp.withEntries(next));
        syncInventory(sp);
        return ok(sp, nextLock ? resultMessage("lock.locked") : resultMessage("lock.unlocked"), false);
    }

    private static void blockAllWuxing(Set<String> blockedMechanics) {
        blockedMechanics.add(AffixRegistry.WUXING_FIRE);
        blockedMechanics.add(AffixRegistry.WUXING_WATER);
        blockedMechanics.add(AffixRegistry.WUXING_METAL);
        blockedMechanics.add(AffixRegistry.WUXING_WOOD);
        blockedMechanics.add(AffixRegistry.WUXING_EARTH);
    }

    /**
     * 纯材料词条精炼：蓝→紫（20 币 + 2 月光之尘）、紫→金（40 币 + 5 月光之尘），保留原 roll。
     */
    public static OpResult refineAffix(ServerPlayer sp, int invSlot, int entryIndex) {
        ItemStack stack = getEligibleStack(sp, invSlot);
        if (stack == null) {
            return fail(sp, Component.translatable("gui.dice_game.workshop.forge.select"));
        }
        AffixComponent comp = AffixComponent.of(stack);
        if (entryIndex < 0 || entryIndex >= comp.entries().size()) {
            return fail(sp, Component.translatable("gui.dice_game.workshop.refine.choose"));
        }
        AffixEntry target = comp.entries().get(entryIndex);
        AffixTier nextTier = target.tier().next();
        if (nextTier == null) {
            return fail(sp, resultMessage("refine.max"));
        }
        int coins = refineCoins(target.tier());
        int dustNeed = refineDust(target.tier());
        if (!Coins.canPay(sp, coins)) {
            return fail(sp, insufficientCoinsMsg(sp, coins));
        }
        Item dustItem = AffixMaterial.MOONLIGHT_DUST.item();
        if (countItem(sp, dustItem) < dustNeed) {
            return fail(sp, resultMessage("material_required", AffixMaterial.MOONLIGHT_DUST.displayName(), dustNeed));
        }

        if (stack.getCount() != 1) {
            return fail(sp, resultMessage("split_stack"));
        }
        if (!Coins.pay(sp, coins)) {
            return fail(sp, insufficientCoinsMsg(sp, coins));
        }
        consumeItem(sp, dustItem, dustNeed);

        AffixEntry upgraded = target.withTier(nextTier);
        List<AffixEntry> next = new ArrayList<>(comp.entries());
        next.set(entryIndex, upgraded);
        AffixComponent.set(stack, comp.withEntries(next));
        syncInventory(sp);

        return ok(sp, resultMessage("refine.success", tierName(nextTier), affixDescription(upgraded)), true);
    }

    /**
     * 开启新词条槽：3→4 槽（50 币 + 3 阴影之核）、4→5 槽（100 币 + 6 阴影之核）。
     */
    public static OpResult unlockSlot(ServerPlayer sp, int invSlot) {
        ItemStack stack = getEligibleStack(sp, invSlot);
        if (stack == null) {
            return fail(sp, Component.translatable("gui.dice_game.workshop.forge.select"));
        }
        AffixComponent comp = AffixComponent.of(stack);
        if (!comp.canUnlockSlot()) {
            return fail(sp, resultMessage("slot.limit", AffixComponent.HARD_MAX_SLOTS));
        }
        int curMax = comp.maxSlots();
        int coins = unlockCoins(curMax);
        int shadowsNeed = unlockShadows(curMax);
        if (coins <= 0 || shadowsNeed <= 0) {
            return fail(sp, resultMessage("slot.unavailable"));
        }
        if (!Coins.canPay(sp, coins)) {
            return fail(sp, insufficientCoinsMsg(sp, coins));
        }
        Item shadowItem = AffixMaterial.SHADOW_CORE.item();
        if (countItem(sp, shadowItem) < shadowsNeed) {
            return fail(sp, resultMessage("material_required", AffixMaterial.SHADOW_CORE.displayName(), shadowsNeed));
        }

        if (stack.getCount() != 1) {
            return fail(sp, resultMessage("split_stack"));
        }
        if (!Coins.pay(sp, coins)) {
            return fail(sp, insufficientCoinsMsg(sp, coins));
        }
        consumeItem(sp, shadowItem, shadowsNeed);

        AffixComponent.set(stack, comp.withMaxSlots(curMax + 1));
        syncInventory(sp);
        return ok(sp, resultMessage("slot.success", curMax + 1), true);
    }

    // ------------------------------------------------------------------
    // 内部随机抽取与背包工具（部分方法供命令调试复用）
    // ------------------------------------------------------------------

    @Nullable
    public static ChipSystem chipSystemOf(@Nullable ItemStack stack) {
        if (stack != null && stack.getItem() instanceof ChipItem chipItem) {
            return chipItem.def().system();
        }
        return null;
    }

    /** 按目标类型、可选材料倾向与互斥机制集合随机生成单条词条（无体系上下文时不含体系专属五行）。 */
    @Nullable
    public static AffixEntry rollSingle(Target target,
                                        @Nullable AffixMaterial material,
                                        Set<String> blockedMechanics,
                                        RandomSource random) {
        return rollSingle(target, null, material, blockedMechanics, random);
    }

    /** 按目标类型、筹码体系、可选材料倾向与互斥机制集合随机生成单条词条。 */
    @Nullable
    public static AffixEntry rollSingle(Target target,
                                        @Nullable ChipSystem chipSystem,
                                        @Nullable AffixMaterial material,
                                        Set<String> blockedMechanics,
                                        RandomSource random) {
        List<AffixDef> pool = AffixRegistry.forTarget(target);
        List<AffixDef> candidates = new ArrayList<>(pool.size());
        int[] weights = new int[pool.size()];
        int totalWeight = 0;

        for (AffixDef def : pool) {
            if (target == Target.CHIP && !def.supportsChipSystem(chipSystem)) {
                continue;
            }
            if (def.category() == Category.MECHANIC && blockedMechanics.contains(def.id())) {
                continue;
            }
            int w;
            boolean biased = material != null && material.biasedAffixes().contains(def.id());
            if (def.goldOnly()) {
                if (material == AffixMaterial.SHADOW_CORE) {
                    w = WEIGHT_GOLD_ONLY_SHADOW;
                } else if (biased) {
                    w = WEIGHT_GOLD_ONLY_OTHER_BIAS;
                } else {
                    w = WEIGHT_GOLD_ONLY_NORMAL;
                }
            } else {
                w = biased ? WEIGHT_BIASED : WEIGHT_NORMAL;
            }
            weights[candidates.size()] = w;
            candidates.add(def);
            totalWeight += w;
        }
        if (candidates.isEmpty() || totalWeight <= 0) {
            // 防御兜底：仍严格遵守筹码体系过滤，仅回退到该目标的合法属性类词条
            if (pool.isEmpty()) {
                return null;
            }
            for (AffixDef def : pool) {
                if (target == Target.CHIP && !def.supportsChipSystem(chipSystem)) {
                    continue;
                }
                if (def.category() == Category.ATTRIBUTE) {
                    candidates.add(def);
                }
            }
            if (candidates.isEmpty()) {
                return null;
            }
            AffixDef fallback = candidates.get(random.nextInt(candidates.size()));
            AffixTier tier = fallback.goldOnly() ? AffixTier.GOLD : rollTier(material, random);
            return new AffixEntry(fallback.id(), tier, random.nextFloat(), false);
        }

        int pick = random.nextInt(totalWeight);
        AffixDef chosen = candidates.get(candidates.size() - 1);
        for (int i = 0; i < candidates.size(); i++) {
            pick -= weights[i];
            if (pick < 0) {
                chosen = candidates.get(i);
                break;
            }
        }

        AffixTier tier = chosen.goldOnly() ? AffixTier.GOLD : rollTier(material, random);
        float roll = random.nextFloat();
        return new AffixEntry(chosen.id(), tier, roll, false);
    }

    private static AffixTier rollTier(@Nullable AffixMaterial material, RandomSource random) {
        int r = random.nextInt(100);
        if (material == AffixMaterial.SHADOW_CORE) {
            // 阴影之核略微提升高品质概率：金 20% / 紫 35% / 蓝 45%
            if (r < 20) {
                return AffixTier.GOLD;
            }
            return r < 55 ? AffixTier.PURPLE : AffixTier.BLUE;
        }
        // 标准分布：金 13% / 紫 32% / 蓝 55%
        if (r < 13) {
            return AffixTier.GOLD;
        }
        return r < 45 ? AffixTier.PURPLE : AffixTier.BLUE;
    }

    @Nullable
    private static ItemStack getEligibleStack(ServerPlayer sp, int invSlot) {
        if (sp == null) {
            return null;
        }
        Inventory inv = sp.getInventory();
        if (invSlot < 0 || invSlot >= inv.getContainerSize()) {
            return null;
        }
        ItemStack stack = inv.getItem(invSlot);
        if (stack.isEmpty() || stack.getCount() != 1) {
            return null;
        }
        return InherentAffixes.isEligibleForAffix(stack) ? stack : null;
    }

    static int countItem(ServerPlayer sp, Item item) {
        int count = 0;
        Inventory inv = sp.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && st.is(item)) {
                count += st.getCount();
            }
        }
        return count;
    }

    static boolean consumeItem(ServerPlayer sp, Item item, int amount) {
        if (amount <= 0) {
            return true;
        }
        if (countItem(sp, item) < amount) {
            return false;
        }
        int remaining = amount;
        Inventory inv = sp.getInventory();
        for (int i = 0; i < inv.getContainerSize() && remaining > 0; i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && st.is(item)) {
                int take = Math.min(remaining, st.getCount());
                st.shrink(take);
                if (st.isEmpty()) {
                    inv.setItem(i, ItemStack.EMPTY);
                }
                remaining -= take;
            }
        }
        inv.setChanged();
        return remaining == 0;
    }

    static void syncInventory(ServerPlayer sp) {
        sp.getInventory().setChanged();
        sp.containerMenu.broadcastChanges();
    }

    static Component resultMessage(String key, Object... args) {
        return Component.translatable("gui.dice_game.workshop.result." + key, args);
    }

    private static Component tierName(AffixTier tier) {
        return Component.translatable("gui.dice_game.workshop.tier." + tier.name().toLowerCase(Locale.ROOT));
    }

    private static Component affixDescription(AffixEntry entry) {
        AffixDef def = AffixRegistry.byId(entry.affixId());
        return def != null ? def.formatComponent(entry.tier(), entry.roll()) : Component.literal(entry.affixId());
    }

    static Component insufficientCoinsMsg(ServerPlayer sp, int cost) {
        if (Coins.isQueen(sp)) {
            return resultMessage("debt_limit", Coins.QUEEN_FLOOR, cost);
        }
        return resultMessage("coins_required", cost);
    }

    private static OpResult ok(ServerPlayer sp, Component msg, boolean highlight) {
        return new OpResult(true, msg, Coins.get(sp), highlight);
    }

    static OpResult fail(ServerPlayer sp, Component msg) {
        return new OpResult(false, msg, Coins.get(sp), false);
    }
}
