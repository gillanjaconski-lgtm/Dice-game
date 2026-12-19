package com.besson.dice_game.shop;

import com.besson.dice_game.combat.duel.DuelTag;
import net.minecraft.server.level.ServerPlayer;

/** 服务端主动交易的共同条件。只读查询、关闭、系统发奖不经过此处。 */
public final class TradeAccess {
    private TradeAccess() {}

    public static boolean allowed(ServerPlayer player) {
        return player != null && allowed(player.isRemoved(), player.isAlive(),
                player.isSpectator(), DuelTag.isDueling(player));
    }

    static boolean allowed(boolean removed, boolean alive, boolean spectator, boolean dueling) {
        return !removed && alive && !spectator && !dueling;
    }
}
