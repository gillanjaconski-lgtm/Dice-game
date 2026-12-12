package com.besson.dice_game.client.tile;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.client.dice.DiceRollAnimation;
import com.besson.dice_game.tile.CrossroadScreenProtocol;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * 岔路界面延迟启动：等骰子动画播到「点数出现」那一刻再弹出，
 * 与地块动画的出现时机保持一致。
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class CrossroadLauncher {

    private static String pending;

    private CrossroadLauncher() {
    }

    public static void request(String data) {
        // 事件二选一（麻烦侦探主动）是技能触发的，没有骰子动画可等：立刻弹。
        if (CrossroadScreenProtocol.isEventPick(data)) {
            CrossroadScreen.openNow(data);
            return;
        }
        pending = data;
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (pending == null) {
            return;
        }
        if (DiceRollAnimation.isActive() && !DiceRollAnimation.inResultPhase()) {
            return;
        }
        String data = pending;
        pending = null;
        CrossroadScreen.openNow(data);
    }
}
