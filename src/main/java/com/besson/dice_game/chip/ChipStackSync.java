package com.besson.dice_game.chip;

import com.besson.dice_game.net.ChipStackPayload;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/** 筹码层数同步：只在层数变化时调用（事件驱动，无 tick）。 */
public final class ChipStackSync {

    private ChipStackSync() {
    }

    public static void push(ServerPlayer player) {
        if (player == null) {
            return;
        }
        try {
            Map<String, Integer> map = new HashMap<>();
            for (String id : ChipLoadout.equippedIds(player)) {
                if (!ChipStackCount.isStackable(id)) {
                    continue;
                }
                int n = ChipStackCount.of(player, id);
                if (n > 0) {
                    map.put(id, n);
                }
            }
            PacketDistributor.sendToPlayer(player, new ChipStackPayload(map));
        } catch (Throwable t) {
            com.besson.dice_game.DiceGameMod.LOGGER.warn("[筹码] 层数同步失败", t);
        }
    }
}
