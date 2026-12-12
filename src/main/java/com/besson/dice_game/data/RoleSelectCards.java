package com.besson.dice_game.data;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.item.RoleSelectCardItem;
import com.besson.dice_game.net.NoticePayload;
import com.besson.dice_game.net.RoleSelectOpenPayload;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 自选卡的服务端逻辑（发放与兑换）。
 *
 * <p>自选卡来自抽奖格：玩家从抽奖格拿到的第一张技能卡会被换成这张卡（每玩家只生效一次，
 * 见 {@code lottery.Packs}）。右键 → 客户端打开自选界面 → 确认后回包 → 这里校验、消耗、发放。</p>
 *
 * <p><b>服务端权威</b>：客户端只能送回一个技能卡编号；能不能换、换哪张、卡上带什么组件
 * 全部由这里说了算（{@link #redeem}）。</p>
 */
public final class RoleSelectCards {

    private RoleSelectCards() {
    }

    /** 右键自选卡：服务端校验持有后让客户端打开自选界面 */
    public static void open(ServerPlayer player) {
        if (player == null) {
            return;
        }
        if (find(player) == null) {
            PacketDistributor.sendToPlayer(player, NoticePayload.key(
                    "notice.dice_game.role_select_missing", 0xFFFF7A7A));
            return;
        }
        PacketDistributor.sendToPlayer(player, new RoleSelectOpenPayload(RoleCards.count()));
    }

    /**
     * 玩家在界面上确认选择：校验持有 → 消耗 1 张自选卡 → 发放对应的技能卡。
     *
     * @param index 技能卡编号（1 基，{@code role_01} = 1）
     * @return 是否兑换成功
     */
    public static boolean redeem(ServerPlayer player, int index) {
        if (player == null || index < 1 || index > RoleCards.count()) {
            return false;
        }
        // 先确认目标卡拿得到，再动玩家手里的自选卡（顺序反了会把卡吞掉）
        ItemStack card = RoleEquip.cardOf(index);
        if (card.isEmpty()) {
            return false;
        }
        ItemStack held = find(player);
        if (held == null) {
            PacketDistributor.sendToPlayer(player, NoticePayload.key(
                    "notice.dice_game.role_select_missing", 0xFFFF7A7A));
            return false;
        }
        held.shrink(1);
        player.getInventory().setChanged();
        // 新卡必须带养成组件（等级 1 / 未突破），否则装备时读不到数据
        card.set(DiceGameMod.ROLE_DATA.get(), RoleCardData.DEFAULT);
        com.besson.dice_game.tile.TileEffects.give(player, card);
        PacketDistributor.sendToPlayer(player, new NoticePayload(
                Component.translatable("notice.dice_game.role_select_ok")
                        .append(Component.translatable(RoleCards.NAMES.get(index - 1))),
                0xFF7FE3A0));
        return true;
    }

    /** 玩家身上有没有自选卡（主手 → 副手 → 背包）。 */
    public static boolean has(ServerPlayer player) {
        return player != null && find(player) != null;
    }

    /** 找一张自选卡：主手优先，其次副手，最后背包；没有返回 {@code null}。 */
    private static ItemStack find(ServerPlayer player) {
        ItemStack main = player.getMainHandItem();
        if (isSelectCard(main)) {
            return main;
        }
        ItemStack off = player.getOffhandItem();
        if (isSelectCard(off)) {
            return off;
        }
        var inv = player.getInventory();
        for (int slot = 0; slot < inv.getContainerSize(); slot++) {
            ItemStack candidate = inv.getItem(slot);
            if (isSelectCard(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private static boolean isSelectCard(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() instanceof RoleSelectCardItem;
    }
}
