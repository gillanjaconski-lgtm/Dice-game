package com.besson.dice_game.client;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.client.render.CoinAmountRenderer;
import com.besson.dice_game.net.CoinStatePayload;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

/** 使用服务端余额绘制右上角金币余额及其变化弹窗。 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class CoinBalanceHud {

    private static long balance;
    private static boolean initialized;

    private CoinBalanceHud() {
    }

    /** 由 CoinStatePayload 的客户端注册回调调用；音效包不会进入此接口。 */
    public static void accept(CoinStatePayload payload) {
        if (payload == null) {
            return;
        }
        double previousOffset = CoinPopupState.isActive()
                ? CoinPopupState.slideOffset(CoinAmountRenderer.width(Minecraft.getInstance().font,
                        popupText(balance, CoinPopupState.amount()))) : 0.0D;
        balance = payload.balance();
        initialized = true;
        if (!payload.snapshot() && payload.delta() != 0L) {
            CoinPopupState.addDelta(payload.delta(), previousOffset);
        }
    }

    @SubscribeEvent
    public static void onRender(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (!initialized || mc.player == null || mc.options.hideGui) {
            return;
        }
        var font = mc.font;
        var graphics = event.getGuiGraphics();
        int right = mc.getWindow().getGuiScaledWidth() - 10;

        if (CoinPopupState.isActive()) {
            String text = popupText(balance, CoinPopupState.amount());
            int width = CoinAmountRenderer.width(font, text);
            int popupRight = right + (int) Math.round(CoinPopupState.slideOffset(width));
            CoinAmountRenderer.drawAmountRight(graphics, font, popupRight, 24, text);
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        reset();
    }

    public static void reset() {
        balance = 0L;
        initialized = false;
        CoinPopupState.reset();
    }

    private static String popupText(long currentBalance, long delta) {
        String sign = delta > 0L ? "+" : "-";
        return Long.toString(currentBalance) + sign + absoluteValueText(delta);
    }

    private static String absoluteValueText(long value) {
        if (value == Long.MIN_VALUE) {
            return "9223372036854775808";
        }
        return Long.toString(Math.abs(value));
    }
}
