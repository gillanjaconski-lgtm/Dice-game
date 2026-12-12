package com.besson.dice_game.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.PauseScreen;

/**
 * 星斗场里按 ESC 打开的原版暂停/设置界面。
 *
 * <p><b>刻意不暂停</b>（{@link #isPauseScreen()} 返回 false）：
 * 星斗场是回合制对抗，允许一方按 ESC 冻结时间就等于允许拖时长。
 * 所以打开设置时游戏照常运行，单轮 25 秒 / 整场 70 秒的安全阀继续走；
 * 超时由服务端按「守方默认防御」结算，并通过 {@code ArenaClosePayload} 关掉本界面。</p>
 *
 * <p>原版「返回游戏」按钮是直接 {@code setScreen(null)}，不走 {@link #onClose()}，
 * 所以这里在 {@link #removed()} 里挂一个下一 tick 的检查：如果离开后没有界面了，
 * 就把星斗场重新放回去。</p>
 */
public class ArenaPauseScreen extends PauseScreen {

    private final ArenaScreen parent;

    public ArenaPauseScreen(ArenaScreen parent) {
        super(true);
        this.parent = parent;
    }

    /** 不暂停：单机也不冻结服务端，否则 ESC 就成了拖时间的漏洞 */
    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        // 「返回游戏」/ ESC：直接回到星斗场
        Minecraft.getInstance().setScreen(parent);
    }

    @Override
    public void removed() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            // 退出世界：会话已由服务端收尾，界面不需要恢复
            ArenaScreen.clearInstance();
            return;
        }
        // 交给客户端 tick 在下一帧把星斗场放回去：
        // 原版「返回游戏」是 setScreen(null)，此刻还在 setScreen 内部，当场再开会话被外层覆盖
        ArenaScreen.markReopen();
    }
}
