package com.besson.dice_game.data;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * 技能卡的养成状态（§138 起改版）。
 *
 * <p><b>数据存在卡上</b>：等级与潜能突破写在卡物品的 {@link com.besson.dice_game.DiceGameMod#ROLE_DATA}
 * 组件里，玩家身上只挂一个「已装备的那张卡」的附件（{@link com.besson.dice_game.DiceGameMod#ROLE_CARD}）。
 * 因此卡被取下、放进箱子、丢在地上再捡回来，等级都跟着卡走——与 Travelers-Backpack 1.21-neoforge
 * 把背包内容放进 {@code DataComponent} 的做法一致。</p>
 *
 * <p><b>升级消耗的是玩家的原版经验点数</b>（{@link ServerPlayer#totalExperience}）：
 * 1→6 级各需要 27 / 55 / 160 / 315 / 550 点，潜能突破需要 1395 点（约等于原版 30 级）+ 100 星币。</p>
 */
public final class RoleState {

    private RoleState() {
    }

    /** 已装备的卡（空 Stack = 没装备）。 */
    public static ItemStack card(ServerPlayer player) {
        ItemStack stack = player.getData(com.besson.dice_game.DiceGameMod.ROLE_CARD.get());
        return stack == null ? ItemStack.EMPTY : stack;
    }

    /** 当前装备的技能卡编号（1~count），0 = 未装备。 */
    public static int roleIndex(ServerPlayer player) {
        ItemStack stack = card(player);
        if (stack.isEmpty() || !(stack.getItem() instanceof com.besson.dice_game.item.RoleCardItem item)) {
            return 0;
        }
        return Math.max(0, Math.min(RoleCards.count(), item.index()));
    }

    /** 读卡上的养成数据（没有组件时给默认值，不写回）。 */
    public static RoleCardData data(ServerPlayer player) {
        ItemStack stack = card(player);
        if (stack.isEmpty()) {
            return RoleCardData.DEFAULT;
        }
        return stack.getOrDefault(com.besson.dice_game.DiceGameMod.ROLE_DATA.get(), RoleCardData.DEFAULT);
    }

    /** 读任意一张卡上的养成数据（预览用）。 */
    public static RoleCardData data(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return RoleCardData.DEFAULT;
        }
        return stack.getOrDefault(com.besson.dice_game.DiceGameMod.ROLE_DATA.get(),
                RoleCardData.DEFAULT);
    }

    /** 写回任意一张卡上的养成数据（预览时改背包里那张卡）。 */
    public static void setData(ItemStack stack, RoleCardData value) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        stack.set(com.besson.dice_game.DiceGameMod.ROLE_DATA.get(), value);
    }

    /** 在背包里按编号找一张技能卡（含快捷栏）。 */
    public static ItemStack held(ServerPlayer player, int index) {
        if (index <= 0) {
            return ItemStack.EMPTY;
        }
        var inv = player.getInventory();
        for (int slot = 0; slot < inv.getContainerSize(); slot++) {
            ItemStack s = inv.getItem(slot);
            if (!s.isEmpty()
                    && s.getItem() instanceof com.besson.dice_game.item.RoleCardItem card
                    && card.index() == index) {
                return s;
            }
        }
        return ItemStack.EMPTY;
    }

    /** 背包里那张卡的等级（找不到回 1）。 */
    public static int heldLevel(ServerPlayer player, int index) {
        ItemStack stack = held(player, index);
        return stack.isEmpty() ? 1 : data(stack).level();
    }

    /** 背包里那张卡是否已突破。 */
    public static boolean heldPotential(ServerPlayer player, int index) {
        ItemStack stack = held(player, index);
        return !stack.isEmpty() && data(stack).potential();
    }

    /** 写回卡上的养成数据（只有装备了卡才生效）。 */
    public static void setData(ServerPlayer player, RoleCardData value) {
        ItemStack stack = card(player);
        if (stack.isEmpty()) {
            return;
        }
        // §143：写到一个「新副本」再塞回附件。
        // 直接改附件里那个 ItemStack 实例再 setData 同一个对象，NeoForge 侧不一定判定为变更，
        // 出现过「升了级、装备/取下后等级又回到旧值」的现象。
        ItemStack updated = stack.copy();
        updated.set(com.besson.dice_game.DiceGameMod.ROLE_DATA.get(), value);
        player.setData(com.besson.dice_game.DiceGameMod.ROLE_CARD.get(), updated);
    }

    /**
     * 兼容旧调用：确保「装备的那张卡」上有养成数据。
     *
     * <p>§138 之前这里是「换角色就把等级重置为 1」；现在等级跟着卡走，
     * 新卡天生没有组件，所以在装备动作里补一个 {@link RoleCardData#DEFAULT}。</p>
     */
    public static void bind(ServerPlayer player, int index) {
        ItemStack stack = card(player);
        if (!stack.isEmpty() && !stack.has(com.besson.dice_game.DiceGameMod.ROLE_DATA.get())) {
            setData(player, RoleCardData.DEFAULT);
        }
        RoleBonuses.refresh(player);
    }

    public static int level(ServerPlayer player) {
        return data(player).level();
    }

    public static void setLevel(ServerPlayer player, int level) {
        setData(player, data(player).withLevel(level));
        RoleBonuses.refresh(player);
    }

    /**
     * 当前可用的经验点数（玩家身上的原版经验）。
     *
     * <p>{@code totalExperience} 只统计 {@code giveExperiencePoints}（经验球、{@code /xp add <n>} 点数）
     * 那条路径；{@code /xp add <n> levels} 走的是 {@code giveExperienceLevels}，
     * <b>不会改 totalExperience</b>（1.21.1 源码 {@code Player#giveExperienceLevels} 只动
     * {@code experienceLevel}/{@code experienceProgress}）。所以这里取「等级+进度折算的点数」
     * 与 {@code totalExperience} 的较大值，两条来源都能读到。</p>
     */
    public static int exp(ServerPlayer player) {
        return Math.max(0, Math.max(player.totalExperience, barPoints(player)));
    }

    /** 把「当前等级 + 当前进度」折算成经验点数（与原版升级曲线一致）。 */
    private static int barPoints(ServerPlayer player) {
        int total = 0;
        for (int lv = 0; lv < player.experienceLevel; lv++) {
            total += xpNeeded(lv);
        }
        total += Math.round(player.experienceProgress * xpNeeded(player.experienceLevel));
        return total;
    }

    /** 原版 {@code Player#getXpNeededForNextLevel} 的同一公式，按等级独立计算。 */
    private static int xpNeeded(int level) {
        if (level >= 30) {
            return 112 + (level - 30) * 9;
        }
        return level >= 15 ? 37 + (level - 15) * 5 : 7 + level * 2;
    }

    public static boolean potential(ServerPlayer player) {
        return data(player).potential();
    }

    public static void setPotential(ServerPlayer player, boolean value) {
        setData(player, data(player).withPotential(value));
        RoleBonuses.refresh(player);
    }

    /** 直接给玩家原版经验（调试指令用）。 */
    public static void addExp(ServerPlayer player, int amount) {
        if (amount > 0) {
            player.giveExperiencePoints(amount);
        }
    }

    /** 当前玩家状态是否允许执行升级/突破等写操作（非移除、存活、非旁观、非决斗中）。 */
    private static boolean canUpgradeNow(ServerPlayer player) {
        return player != null && !player.isRemoved() && player.isAlive()
                && !player.isSpectator()
                && !com.besson.dice_game.combat.duel.DuelTag.isDueling(player);
    }

    /**
     * 升一级：原版经验点数与金币都够才扣。
     *
     * @return 是否成功
     */
    public static boolean tryUpgrade(ServerPlayer player) {
        if (!canUpgradeNow(player)) {
            return false;
        }
        int level = level(player);
        if (level >= RoleCurve.MAX_LEVEL || roleIndex(player) <= 0) {
            return false;
        }
        int needExp = RoleCurve.expToNext(level);
        // §135：升级金币按四定位分别计算（不再走全局 RoleCurve.LEVEL_COINS）
        int needCoins = com.besson.dice_game.config.Skills.coinsForLevel(
                com.besson.dice_game.config.Skills.kindOf(roleIndex(player)), level);
        if (exp(player) < needExp || !Coins.canPay(player, needCoins)) {
            return false;
        }
        if (!Coins.pay(player, needCoins)) {
            return false;
        }
        player.giveExperiencePoints(-needExp);
        setData(player, data(player).withLevel(level + 1));
        RoleBonuses.refresh(player);
        return true;
    }

    /**
     * 预览状态下升级：改的是背包里那张卡（还没装备），规则与装备后完全一致。
     *
     * @return 是否成功
     */
    public static boolean tryUpgradeHeld(ServerPlayer player, int index) {
        if (!canUpgradeNow(player)) {
            return false;
        }
        ItemStack stack = held(player, index);
        if (stack.isEmpty()) {
            return false;
        }
        int level = data(stack).level();
        if (level >= RoleCurve.MAX_LEVEL) {
            return false;
        }
        int needExp = RoleCurve.expToNext(level);
        int needCoins = com.besson.dice_game.config.Skills.coinsForLevel(
                com.besson.dice_game.config.Skills.kindOf(index), level);
        if (exp(player) < needExp || !Coins.canPay(player, needCoins)) {
            return false;
        }
        if (!Coins.pay(player, needCoins)) {
            return false;
        }
        player.giveExperiencePoints(-needExp);
        setData(stack, data(stack).withLevel(level + 1));
        player.getInventory().setChanged();
        return true;
    }

    /** 预览状态下潜能突破（改背包里那张卡）。 */
    public static boolean tryBreakthroughHeld(ServerPlayer player, int index) {
        if (!canUpgradeNow(player)) {
            return false;
        }
        ItemStack stack = held(player, index);
        if (stack.isEmpty()) {
            return false;
        }
        RoleCardData d = data(stack);
        if (d.level() < RoleCurve.MAX_LEVEL || d.potential()) {
            return false;
        }
        if (exp(player) < RoleCurve.BREAK_EXP || !Coins.canPay(player, RoleCurve.BREAK_COINS)) {
            return false;
        }
        if (!Coins.pay(player, RoleCurve.BREAK_COINS)) {
            return false;
        }
        player.giveExperiencePoints(-RoleCurve.BREAK_EXP);
        setData(stack, d.withPotential(true));
        player.getInventory().setChanged();
        return true;
    }

    /** 潜能突破：满级、未突破、原版经验与金币足够。 */
    public static boolean tryBreakthrough(ServerPlayer player) {
        if (!canUpgradeNow(player) || roleIndex(player) <= 0) {
            return false;
        }
        if (level(player) < RoleCurve.MAX_LEVEL || potential(player)) {
            return false;
        }
        if (exp(player) < RoleCurve.BREAK_EXP || !Coins.canPay(player, RoleCurve.BREAK_COINS)) {
            return false;
        }
        if (!Coins.pay(player, RoleCurve.BREAK_COINS)) {
            return false;
        }
        player.giveExperiencePoints(-RoleCurve.BREAK_EXP);
        setData(player, data(player).withPotential(true));
        RoleBonuses.refresh(player);
        return true;
    }

    /* ---------------- 卡上的长驻资源（§160） ---------------- */
    //
    // 2026-11-17：狐火与「收容生物印记」都已迁出 RoleCardData，统一存到
    // RoleSeals 的 Map<String,Integer> 组件上（用户要求「统一印记存储」）。
    // 这里的方法保留为**转发入口**，语义与迁移前完全一致：
    //   · foxfire / addFoxfire / spendFoxfire → RoleSeals.KEY_FOXFIRE（无上限）
    //   · seal 系列 → 已删除：grep 全仓确认零调用，是纯死字段
    //
    // 新代码请直接用 RoleSeals.*；保留这几个转发只是为了不改决斗链路上的调用点
    // （ChaseEngine 三处），降低回归面。

    /** 狐火层数（小狐狸，无上限、决斗结束不清零、永久存卡）。 */
    public static int foxfire(ServerPlayer player) {
        return RoleSeals.foxfire(player);
    }

    /** 加狐火（可为负，钳到 0）。返回加完之后的值。 */
    public static int addFoxfire(ServerPlayer player, int delta) {
        return RoleSeals.addFoxfire(player, delta);
    }

    /** 扣一层狐火；层数不足返回 false（不扣）。 */
    public static boolean spendFoxfire(ServerPlayer player) {
        return RoleSeals.spendFoxfire(player);
    }
}
