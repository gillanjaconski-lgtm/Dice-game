package com.besson.dice_game.client.cardfx;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

/**
 * 效果牌使用动画的入口。
 *
 * <p>服务端在对某个玩家施加效果牌时发 {@code CardFxPayload}，客户端收到后调 {@link #show(String)}；
 * 动画本身在 {@link CardActivation}（把原版不死图腾那段代码整段搬过来的副本），这里只做两件事：
 * 收包 → 起播、每帧 → 交给 {@code CardActivation} 画。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class CardFx {

    private CardFx() {
    }

    /** 收到服务端通知：用这张牌播一次动画 */
    public static void show(String cardId) {
        if (cardId == null || cardId.isEmpty()) {
            return;
        }
        var holder = DiceGameMod.cardItem(cardId);
        if (holder == null) {
            return;
        }
        CardActivation.display(new ItemStack(holder.get()));
    }

    @SubscribeEvent
    public static void onRender(RenderGuiEvent.Post event) {
        if (CardActivation.active()) {
            CardActivation.render(event.getGuiGraphics());
        }
    }
}
