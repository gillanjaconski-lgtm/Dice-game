package com.besson.dice_game.chip;

import net.minecraft.server.level.ServerPlayer;

/**
 * 「这个筹码身上叠了几层」的统一查询。
 *
 * <p>没有层数概念的筹码返回 0；有但当前为 0 也返回 0（不画角标）。</p>
 */
public final class ChipStackCount {

    private ChipStackCount() {
    }

    /** 有「层数」这个概念的筹码（决定要不要画角标 / tooltip 行）。 */
    public static boolean isStackable(String chipId) {
        return "heal_handshake".equals(chipId)
                || "bounty_small".equals(chipId) || "bounty_big".equals(chipId)
                || "bounty_gold_block".equals(chipId) || "bounty_coin_bag".equals(chipId);
    }

    public static int of(ServerPlayer player, String chipId) {
        if (player == null || chipId == null) {
            return 0;
        }
        return switch (chipId) {
            case "heal_handshake" -> GuardProtocol.layers(player);
            case "bounty_small" -> 4;
            case "bounty_big" -> 7;
            case "bounty_gold_block" -> 10;
            case "bounty_coin_bag" -> 6;
            default -> 0;
        };
    }
}
