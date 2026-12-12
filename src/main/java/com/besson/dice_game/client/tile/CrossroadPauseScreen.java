package com.besson.dice_game.client.tile;

import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;

/** 从岔路界面按 ESC 打开的暂停菜单；关闭后回到岔路界面。 */
public class CrossroadPauseScreen extends PauseScreen {

    private final Screen back;

    public CrossroadPauseScreen(Screen back) {
        super(true);
        this.back = back;
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(back);
        }
    }
}
