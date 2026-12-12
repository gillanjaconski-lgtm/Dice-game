package com.besson.dice_game.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/**
 * 由服务端（地块效果 / 商店 / 选择器）触发的界面接管。
 *
 * <p>§133 修「骰点结果出来后界面被卡掉、之后又一直阻塞地块链」：</p>
 *
 * <p>以前各个界面都是 {@code if (mc.screen == null) setScreen(...)} —— 玩家在骰子演出期间顺手开了背包/聊天，
 * 服务端照样把会话开起来（{@code ShopManager.isOpen} 之类的表），客户端却因为有别的界面而<b>直接丢掉</b>这次打开，
 * 而且再也不重试。结果是：服务端一直认为「玩家还在界面里」，{@code TileApplyQueue} 停在那一格不动，
 * 之后所有骰点触发的效果都排在后面执行不出来。</p>
 *
 * <p>现在改成「地块触发的界面优先」：先把玩家自己开着的界面顶掉，再开我们的。这样服务端会话与客户端界面
 * 永远是同步的，队列也不会被一个从未出现过的界面卡死。</p>
 */
public final class UiTakeover {

    private UiTakeover() {
    }

    /** 打开一个由服务端驱动的界面（必要时顶掉当前界面） */
    public static void open(Screen screen) {
        if (screen == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen == screen) {
            return;
        }
        // 直接换屏：Minecraft#setScreen 内部会替我们调旧屏的 removed()、新屏的 added()/init()
        mc.setScreen(screen);
    }
}
