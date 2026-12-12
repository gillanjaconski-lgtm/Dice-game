package com.besson.dice_game.data;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import com.besson.dice_game.DiceGameMod;

import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 技能卡的「装备」状态（§135，§138 改为存整张卡）。
 *
 * <p>机制与 Travelers-Backpack 1.21-neoforge 一致：玩家身上挂一个 NeoForge Data Attachment
 * （{@code copyOnDeath}），<b>里面直接放那张卡的 ItemStack</b>。等级等养成数据挂在卡的
 * {@link DiceGameMod#ROLE_DATA} 组件上，所以：</p>
 *
 * <ul>
 *   <li>装备 = 把背包里那张卡原样搬进附件；</li>
 *   <li>取下 = 把附件里那张卡（连同组件）还给背包；</li>
 *   <li>数据跟着卡走，不再存在玩家 NBT 上。</li>
 * </ul>
 */
public final class RoleEquip {

    private RoleEquip() {
    }

    /** 已装备的技能卡（空 Stack = 没装备）。 */
    public static ItemStack stack(ServerPlayer player) {
        ItemStack stack = player.getData(DiceGameMod.ROLE_CARD.get());
        return stack == null ? ItemStack.EMPTY : stack;
    }

    /** 已装备的技能卡编号（1~count），0 = 没装备。 */
    public static int equipped(ServerPlayer player) {
        return RoleState.roleIndex(player);
    }

    public static boolean isEquipped(ServerPlayer player) {
        return equipped(player) > 0;
    }

    /** 直接写附件（不碰背包、不碰等级）。 */
    public static void set(ServerPlayer player, ItemStack stack) {
        player.setData(DiceGameMod.ROLE_CARD.get(), stack == null ? ItemStack.EMPTY : stack);
    }

    /** 该编号对应的技能卡物品（新卡，没有养成数据）。 */
    public static ItemStack cardOf(int index) {
        if (index < 1) {
            return ItemStack.EMPTY;
        }
        var holder = DiceGameMod.ROLE_CARDS.get(RoleCards.id(index - 1));
        return holder == null ? ItemStack.EMPTY : new ItemStack(holder.get());
    }

    /** 玩家状态是否允许装卸技能卡（非移除、存活、非旁观、非决斗中）。 */
    private static boolean canModifyEquip(ServerPlayer player) {
        return player != null && !player.isRemoved() && player.isAlive()
                && !player.isSpectator()
                && !com.besson.dice_game.combat.duel.DuelTag.isDueling(player);
    }

    /**
     * 装备：把这张卡从背包搬进附件（卡上数据原样带走）。
     *
     * @return 是否成功
     */
    public static boolean equipFrom(ServerPlayer player, ItemStack source, int index) {
        if (!canModifyEquip(player) || index < 1 || source.isEmpty()) {
            return false;
        }
        // §149：允许换成「同角色的另一张卡」——每张卡的练度独立，玩家想换哪张就换哪张。
        // 旧的那张会原样退回背包（连同它自己的等级）。
        if (isEquipped(player)) {
            if (source == stack(player)) {
                return false;
            }
            unequip(player);
        }
        // 复制一份进附件，再把背包里那张收走（创造模式也一样，否则「取下」会多一张）
        // copyWithCount(1) 会完整保留卡上的 ROLE_DATA 与 ROLE_SEALS 组件（如锦鲤龙鳞层数）。
        ItemStack card = source.copyWithCount(1);
        if (!card.has(DiceGameMod.ROLE_DATA.get())) {
            card.set(DiceGameMod.ROLE_DATA.get(), RoleCardData.DEFAULT);
        }
        source.shrink(1);
        player.getInventory().setChanged();
        set(player, card);
        // role_04 吸血鬼：若玩家身上仍带有未到期的吸血 MobEffect，重装吸血鬼卡时同步恢复其 HUD 镜像层数
        if (index == com.besson.dice_game.data.role.VampireSkillAdapter.ROLE_VAMPIRE
                && player.hasEffect(DiceGameMod.VAMPIRIC_BLOOD)) {
            RoleSeals.set(player, com.besson.dice_game.seal.SealDef.VAMPIRIC_BLOOD.key(),
                    com.besson.dice_game.data.role.VampireSkillAdapter.VAMPIRIC_BLOOD_LAYERS);
        }
        RoleState.bind(player, index);
        // 修女被动的属性修饰符不在这里单独刷新：RoleState.bind -> RoleBonuses.refresh
        // 是「角色状态变了」的唯一汇合点，修女被动挂在它的末尾（见 RoleBonuses#refresh）。
        // §142：先推新的 roleId/等级/能量/点数（客户端 LayerHud.jobKindColor 依赖 roleId 着色）
        com.besson.dice_game.chip.ChipLoadout.sync(player);
        // ★ 2026-11-25 修复重装技能卡后 HUD 不显示叠层：把新装备卡上的 ROLE_SEALS 立即推给客户端
        // （原实现漏调 ChipLayerSync.push，导致重装带层数的锦鲤卡后 LayerClientState 仍为空）
        com.besson.dice_game.chip.layer.LayerStore.clampChargeToCap(player);
        com.besson.dice_game.chip.layer.ChipLayerSync.push(player);
        // 同步技能冷却表盘状态（登录时未装卡再装卡的场景也能立刻显示技能环）
        com.besson.dice_game.combat.RoleSkills.sync(player);
        // §143：角色属性页开着时，预览等级也要变成卡上的等级
        refreshRoleScreen(player, index);
        PacketDistributor.sendToPlayer(player, com.besson.dice_game.net.NoticePayload.key(
                "notice.dice_game.card_equipped", 0xFF7FE3A0, RoleCards.name(index - 1)));
        return true;
    }

    /**
     * 取下：附件清空、卡（连同等级与印记组件）还给背包；放不下就掉落。等级与经验保留。
     *
     * @return 是否真的取下了一张卡
     */
    public static boolean unequip(ServerPlayer player) {
        if (!canModifyEquip(player)) {
            return false;
        }
        int current = equipped(player);
        if (current <= 0) {
            return false;
        }
        // ★ 2026-11-25 修复卸卡把锦鲤龙鳞等印记直接清零：
        //   印记设计口径为「跟随技能卡」（ROLE_SEALS DataComponent 存在卡上），
        //   卸卡时仅清理明确要求卸卡清零的瞬态键（蛟龙蓄势 / 吸血鬼 HUD 镜像 / 触手单次快照），
        //   其余叠层（如锦鲤龙鳞、反击、狐火、垃圾桶/熊猫/忍者/太刀等卡上成长）全部随卡保留回背包。
        RoleSeals.clearTransientOnUnequip(player);
        ItemStack card = stack(player).copy();
        // §143：保证还回去的这张卡一定带着养成组件（等级跟着卡走）
        if (!card.isEmpty() && !card.has(DiceGameMod.ROLE_DATA.get())) {
            card.set(DiceGameMod.ROLE_DATA.get(), RoleCardData.DEFAULT);
        }
        // 先清空玩家装备槽，使后续 RoleBonuses.refresh / ChipLayerSync.push 读到「未装备」状态
        set(player, ItemStack.EMPTY);
        // 第六批：按原装备角色清理瞬态技能状态，防止卸卡/换卡残留持续效果或黄圆
        if (current == com.besson.dice_game.data.role.NunSkillAdapter.ROLE_NUN) {
            com.besson.dice_game.data.role.NunSkillAdapter.clearActiveState(player);
        } else if (current == com.besson.dice_game.data.role.ShadowHunterSkillAdapter.ROLE_SHADOW_HUNTER) {
            com.besson.dice_game.data.role.ShadowHunterSkillAdapter.clearSubWindow(player);
        } else if (current == com.besson.dice_game.data.role.SweeperSkillAdapter.ROLE_SWEEPER) {
            com.besson.dice_game.data.role.SweeperSkillAdapter.clearTempBuffs(player);
        }
        if (!card.isEmpty()) {
            // K2：统一走加固后的发物品方法（copy + 检查剩余量 + 清除拾取延迟），ROLE_SEALS 原样随卡保留
            com.besson.dice_game.tile.TileEffects.give(player, card);
        }
        RoleBonuses.refresh(player);
        com.besson.dice_game.chip.ChipLoadout.sync(player);
        // ★ 必须在 set(EMPTY) 之后推包：此时 RoleSeals 全部读为 0（筹码印记不受影响），
        //   客户端 HUD 立即隐藏该技能卡的叠层，而卡上的真实层数已完好随卡退回背包。
        com.besson.dice_game.chip.layer.LayerStore.clampChargeToCap(player);
        com.besson.dice_game.chip.layer.ChipLayerSync.push(player);
        // 统一推一次技能冷却/持续环状态，防止任意持续类角色卸卡后残留黄圆
        com.besson.dice_game.combat.RoleSkills.push(player);
        // §143：取下后界面改为预览这张卡，显示的等级就是卡上那一级
        refreshRoleScreen(player, current);
        PacketDistributor.sendToPlayer(player, com.besson.dice_game.net.NoticePayload.key(
                "notice.dice_game.card_unequipped", 0xFF9AA6B4, RoleCards.name(current - 1)));
        return true;
    }

    /** 打开角色属性页（右键技能卡 / 装配页跳转都走这里） */
    public static void openRoleScreen(ServerPlayer player, int pending) {
        PacketDistributor.sendToPlayer(player, roleScreenPacket(player, pending));
    }

    /** 重发一次角色属性页状态（升级/突破后刷新预览数字用）。 */
    public static void refreshRoleScreen(ServerPlayer player, int pending) {
        openRoleScreen(player, pending);
    }

    private static com.besson.dice_game.net.RoleScreenOpenPayload roleScreenPacket(
            ServerPlayer player, int pending) {
        // §149：预览的永远是「你点的那张卡」自己的数据——每张卡练度独立，
        // 不再用已装备那张顶替（那是 §143 的错误修复，已撤销）。
        if (pending > 0) {
            return new com.besson.dice_game.net.RoleScreenOpenPayload(
                    pending, RoleState.heldLevel(player, pending),
                    RoleState.heldPotential(player, pending) ? 1 : 0);
        }

        return new com.besson.dice_game.net.RoleScreenOpenPayload(
                pending, RoleState.level(player), RoleState.potential(player) ? 1 : 0);
    }

    /** 这张物品是不是指定编号的技能卡。 */
    private static boolean matches(ItemStack stack, int index) {
        return !stack.isEmpty()
                && stack.getItem() instanceof com.besson.dice_game.item.RoleCardItem card
                && card.index() == index;
    }

    /**
     * 按编号从背包里找一张技能卡装备上（界面点「装备」时用）。
     *
     * @return 是否找到并装备成功
     */
    public static boolean equipByIndex(ServerPlayer player, int index) {
        if (!canModifyEquip(player) || index < 1 || index > RoleCards.count()) {
            return false;
        }
        // §149：优先装「手上这张」（右键/按键指向的那张），避免背包里有多张同角色卡时
        // 装错成另一张、看起来像等级不同步。
        ItemStack main = player.getMainHandItem();
        if (matches(main, index)) {
            return equipFrom(player, main, index);
        }
        ItemStack off = player.getOffhandItem();
        if (matches(off, index)) {
            return equipFrom(player, off, index);
        }
        var inv = player.getInventory();
        for (int slot = 0; slot < inv.getContainerSize(); slot++) {
            ItemStack candidate = inv.getItem(slot);
            if (matches(candidate, index)) {
                return equipFrom(player, candidate, index);
            }
        }
        PacketDistributor.sendToPlayer(player,
                com.besson.dice_game.net.NoticePayload.key(
                        "notice.dice_game.card_not_in_bag", 0xFFFF7A7A));
        return false;
    }
}
