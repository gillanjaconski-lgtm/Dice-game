package com.besson.dice_game.affix;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.annotation.Nullable;

import com.besson.dice_game.chip.ChipDef;
import com.besson.dice_game.chip.ChipDefs;
import com.besson.dice_game.chip.ChipItem;
import com.besson.dice_game.chip.ChipSystem;
import com.besson.dice_game.chip.ChipText;
import com.besson.dice_game.data.Coins;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/**
 * 筹码精炼服务（《美食大战老鼠》强化屋规则：1 核心主筹 + 最多 3 副筹垫槽 + 可选保险金）。
 *
 * <p>概率与垫筹增幅严格遵循《2026.11.28计划文档.txt》第 35~41 行。现役筹码最高 3 点（3★），
 * 已预留 3★→4★ 概率表，但现役 3★ 筹码返回 {@code valid=false} 提示暂不可继续精炼。</p>
 */
public final class ChipRefineService {

    /** 最多可放入 3 枚垫筹 */
    public static final int MAX_FEEDERS = 3;
    /** 现役筹码最高星级 */
    public static final int CURRENT_MAX_STAR = 3;

    /**
     * 精炼预览数据（供客户端实时展示概率与费用，以及服务端执行时复算）。
     *
     * <p>{@code insureCoins} 始终为 {@code Math.round(baseCoins * 1.5f)}，便于界面勾选框实时展示保费；
     * 实际总花费为 {@code insured ? baseCoins + insureCoins : baseCoins}。</p>
     */
    public record Preview(
            boolean valid,
            String reason,
            int fromStar,
            int toStar,
            int sameSysPct,
            int diffSysPct,
            int failSamePct,
            int failDiffPct,
            int baseCoins,
            int insureCoins) {

        /** 总升星成功率（同体系 + 异体系）。 */
        public int totalSuccessPct() {
            return sameSysPct + diffSysPct;
        }

        /** 按是否投保计算总金币消耗。 */
        public int totalCoins(boolean insured) {
            return insured ? baseCoins + insureCoins : baseCoins;
        }
    }

    private ChipRefineService() {
    }

    /**
     * 计算核心筹码与垫筹组合的精炼预览概率与金币消耗。
     */
    public static Preview preview(@Nullable ChipDef core, @Nullable List<ChipDef> feeders, boolean insured) {
        if (core == null) {
            return new Preview(false, "请先放入核心筹码", 0, 0, 0, 0, 0, 0, 0, 0);
        }
        int fromStar = core.cost();
        if (fromStar < 1) {
            return new Preview(false, "该筹码星级无效，无法精炼", fromStar, fromStar, 0, 0, 0, 0, 0, 0);
        }

        int feederCount = feeders == null ? 0 : Math.min(MAX_FEEDERS, feeders.size());
        int baseCoins = baseFee(fromStar) + feederCount * 10;
        int insureCoins = Math.round(baseCoins * 1.5F);

        int baseSameSucc;
        int baseDiffSucc;
        int baseFailSame;
        int baseFailDiff;
        switch (fromStar) {
            case 1 -> {
                baseSameSucc = 47;
                baseDiffSucc = 3;
                baseFailSame = 47;
                baseFailDiff = 3;
            }
            case 2 -> {
                baseSameSucc = 25;
                baseDiffSucc = 12;
                baseFailSame = 48;
                baseFailDiff = 15;
            }
            default -> {
                // 3★→4★ 概率表按文档第 40-41 行保留，供未来 4 点筹码开放
                baseSameSucc = 23;
                baseDiffSucc = 24;
                baseFailSame = 27;
                baseFailDiff = 26;
            }
        }

        int bonusPct = 0;
        if (feeders != null) {
            int limit = Math.min(MAX_FEEDERS, feeders.size());
            for (int i = 0; i < limit; i++) {
                ChipDef feeder = feeders.get(i);
                if (feeder == null) {
                    continue;
                }
                boolean sameSys = feeder.system() == core.system();
                bonusPct += feederBonus(fromStar, feeder.cost(), sameSys);
            }
        }

        int baseSucc = baseSameSucc + baseDiffSucc;
        int baseFail = baseFailSame + baseFailDiff;
        int totalSucc = Math.min(100, baseSucc + bonusPct);
        int totalFail = 100 - totalSucc;

        int diffSysPct = (int) Math.round(totalSucc * (baseDiffSucc / (double) baseSucc));
        diffSysPct = Math.max(0, Math.min(totalSucc, diffSysPct));
        int sameSysPct = totalSucc - diffSysPct;

        int failDiffPct = totalFail <= 0 ? 0
                : (int) Math.round(totalFail * (baseFailDiff / (double) baseFail));
        failDiffPct = Math.max(0, Math.min(totalFail, failDiffPct));
        int failSamePct = totalFail - failDiffPct;

        if (fromStar >= CURRENT_MAX_STAR) {
            return new Preview(
                    false,
                    "当前最高 3★，暂不可继续精炼",
                    fromStar,
                    fromStar + 1,
                    sameSysPct,
                    diffSysPct,
                    failSamePct,
                    failDiffPct,
                    baseCoins,
                    insureCoins);
        }

        return new Preview(
                true,
                insured ? "已启用保险金：失败时保留原核心筹码" : "",
                fromStar,
                fromStar + 1,
                sameSysPct,
                diffSysPct,
                failSamePct,
                failDiffPct,
                baseCoins,
                insureCoins);
    }

    /**
     * 服务端权威执行筹码精炼：校验槽位唯一与合法性、扣金币与必耗垫筹、按概率掷骰替换核心筹码。
     */
    public static AffixRoller.OpResult execute(ServerPlayer sp,
                                               int coreSlot,
                                               @Nullable List<Integer> feederSlots,
                                               boolean insured) {
        if (sp == null) {
            return new AffixRoller.OpResult(false, "玩家状态无效", 0, false);
        }
        Inventory inv = sp.getInventory();
        if (coreSlot < 0 || coreSlot >= inv.getContainerSize()) {
            return new AffixRoller.OpResult(false, "核心筹码槽位无效", Coins.get(sp), false);
        }
        ItemStack coreStack = inv.getItem(coreSlot);
        if (coreStack.isEmpty() || !(coreStack.getItem() instanceof ChipItem coreItem)) {
            return new AffixRoller.OpResult(false, "请放入有效的核心筹码", Coins.get(sp), false);
        }
        if (coreStack.getCount() != 1) {
            return new AffixRoller.OpResult(false, "核心筹码须为单个物品，不可异常堆叠", Coins.get(sp), false);
        }
        ChipDef coreDef = coreItem.def();

        List<Integer> cleanFeederSlots = new ArrayList<>(MAX_FEEDERS);
        List<ChipDef> feederDefs = new ArrayList<>(MAX_FEEDERS);
        Set<Integer> seenSlots = new HashSet<>();
        seenSlots.add(coreSlot);

        if (feederSlots != null) {
            if (feederSlots.size() > MAX_FEEDERS) {
                return new AffixRoller.OpResult(false, "最多放入 3 枚副筹垫槽", Coins.get(sp), false);
            }
            for (Integer slot : feederSlots) {
                if (slot == null || slot < 0 || slot >= inv.getContainerSize()) {
                    return new AffixRoller.OpResult(false, "副筹槽位无效", Coins.get(sp), false);
                }
                if (!seenSlots.add(slot)) {
                    return new AffixRoller.OpResult(false, "不可重复选择同一背包槽位", Coins.get(sp), false);
                }
                ItemStack fStack = inv.getItem(slot);
                if (fStack.isEmpty() || !(fStack.getItem() instanceof ChipItem fItem)) {
                    return new AffixRoller.OpResult(false, "副筹槽中必须为有效筹码", Coins.get(sp), false);
                }
                if (fStack.getCount() != 1) {
                    return new AffixRoller.OpResult(false, "副筹须为单个物品，不可异常堆叠", Coins.get(sp), false);
                }
                cleanFeederSlots.add(slot);
                feederDefs.add(fItem.def());
            }
        }

        Preview pv = preview(coreDef, feederDefs, insured);
        if (!pv.valid()) {
            return new AffixRoller.OpResult(false, pv.reason(), Coins.get(sp), false);
        }

        int totalCost = pv.totalCoins(insured);
        if (!Coins.canPay(sp, totalCost)) {
            String msg = Coins.isQueen(sp)
                    ? "已达负债上限（" + Coins.QUEEN_FLOOR + " 金币），无法支付 " + totalCost + " 金币"
                    : "金币不足（需要 " + totalCost + " 金币）";
            return new AffixRoller.OpResult(false, msg, Coins.get(sp), false);
        }

        // 扣金币 + 必定消耗全部垫筹（按统一超额支付口径）
        if (!Coins.pay(sp, totalCost)) {
            String msg = Coins.isQueen(sp)
                    ? "已达负债上限（" + Coins.QUEEN_FLOOR + " 金币），无法支付 " + totalCost + " 金币"
                    : "金币不足（需要 " + totalCost + " 金币）";
            return new AffixRoller.OpResult(false, msg, Coins.get(sp), false);
        }
        for (int fSlot : cleanFeederSlots) {
            ItemStack fStack = inv.getItem(fSlot);
            fStack.shrink(1);
            if (fStack.isEmpty()) {
                inv.setItem(fSlot, ItemStack.EMPTY);
            }
        }

        // 保留核心筹码上已锻造的词条组件
        AffixComponent savedAffixes = AffixComponent.of(coreStack);

        RandomSource random = sp.getRandom();
        int roll = random.nextInt(100);
        int sameBound = pv.sameSysPct();
        int diffBound = sameBound + pv.diffSysPct();
        int failSameBound = diffBound + pv.failSamePct();

        if (roll < sameBound) {
            ChipDef result = pickChip(pv.toStar(), coreDef.system(), true, coreDef.id(), random);
            replaceCore(inv, coreSlot, result, savedAffixes);
            AffixRoller.syncInventory(sp);
            return new AffixRoller.OpResult(true,
                    "精炼成功（同体系升星）！获得 " + pv.toStar() + "★ " + chipDisplayName(result),
                    Coins.get(sp), true);
        }
        if (roll < diffBound) {
            ChipDef result = pickChip(pv.toStar(), coreDef.system(), false, coreDef.id(), random);
            replaceCore(inv, coreSlot, result, savedAffixes);
            AffixRoller.syncInventory(sp);
            return new AffixRoller.OpResult(true,
                    "精炼成功（异体系升星）！获得 " + pv.toStar() + "★ " + chipDisplayName(result),
                    Coins.get(sp), true);
        }

        // 精炼失败分支
        if (insured) {
            AffixRoller.syncInventory(sp);
            return new AffixRoller.OpResult(true,
                    "精炼失败！保险金生效，原核心筹码完好保留",
                    Coins.get(sp), false);
        }

        int failStar = Math.max(1, pv.fromStar() - 1);
        boolean sameSysFail = roll < failSameBound;
        ChipDef result = pickChip(failStar, coreDef.system(), sameSysFail, coreDef.id(), random);
        replaceCore(inv, coreSlot, result, savedAffixes);
        AffixRoller.syncInventory(sp);

        String tag = sameSysFail ? "同体系" : "转体系";
        String change = failStar < pv.fromStar() ? "降级" : "重铸";
        return new AffixRoller.OpResult(true,
                "精炼失败（" + tag + change + "）！核心筹码变为 " + failStar + "★ " + chipDisplayName(result),
                Coins.get(sp), false);
    }

    private static int baseFee(int fromStar) {
        return switch (fromStar) {
            case 1 -> 15;
            case 2 -> 30;
            default -> 50;
        };
    }

    private static int feederBonus(int fromStar, int feederStar, boolean sameSys) {
        int s = Math.max(1, Math.min(4, feederStar));
        if (fromStar == 1) {
            return sameSys
                    ? switch (s) { case 1 -> 25; case 2 -> 60; default -> 100; }
                    : switch (s) { case 1 -> 20; case 2 -> 55; case 3 -> 93; default -> 99; };
        }
        if (fromStar == 2) {
            return sameSys
                    ? switch (s) { case 1 -> 10; case 2 -> 25; case 3 -> 45; default -> 100; }
                    : switch (s) { case 1 -> 8; case 2 -> 21; case 3 -> 36; default -> 80; };
        }
        // 3★→4★ 保留表
        return sameSys
                ? switch (s) { case 1 -> 2; case 2 -> 13; case 3 -> 20; default -> 35; }
                : switch (s) { case 1 -> 1; case 2 -> 8; case 3 -> 13; default -> 20; };
    }

    private static ChipDef pickChip(int targetStar,
                                    ChipSystem coreSystem,
                                    boolean sameSystem,
                                    String excludeId,
                                    RandomSource random) {
        List<ChipDef> preferred = new ArrayList<>();
        List<ChipDef> fallbackSameFilter = new ArrayList<>();
        List<ChipDef> fallbackAnyStar = new ArrayList<>();
        for (ChipDef def : ChipDefs.ALL) {
            if (def.cost() != targetStar) {
                continue;
            }
            fallbackAnyStar.add(def);
            boolean matchesSys = sameSystem ? (def.system() == coreSystem) : (def.system() != coreSystem);
            if (matchesSys) {
                fallbackSameFilter.add(def);
                if (!def.id().equals(excludeId)) {
                    preferred.add(def);
                }
            }
        }
        if (!preferred.isEmpty()) {
            return preferred.get(random.nextInt(preferred.size()));
        }
        if (!fallbackSameFilter.isEmpty()) {
            return fallbackSameFilter.get(random.nextInt(fallbackSameFilter.size()));
        }
        if (!fallbackAnyStar.isEmpty()) {
            return fallbackAnyStar.get(random.nextInt(fallbackAnyStar.size()));
        }
        return ChipDefs.ALL.get(random.nextInt(ChipDefs.ALL.size()));
    }

    private static void replaceCore(Inventory inv, int coreSlot, ChipDef newDef, AffixComponent savedAffixes) {
        ItemStack current = inv.getItem(coreSlot);
        if (current.isEmpty() || current.getCount() != 1) {
            return;
        }
        ItemStack out = ChipItem.of(newDef);
        if (savedAffixes != null && (!savedAffixes.isEmpty() || savedAffixes.maxSlots() > AffixComponent.DEFAULT_MAX_SLOTS)) {
            AffixComponent.set(out, savedAffixes);
        }
        inv.setItem(coreSlot, out);
    }

    private static String chipDisplayName(ChipDef def) {
        String resolved = ChipText.resolve(def.label());
        return resolved.isEmpty() ? def.id() : resolved;
    }
}
