package com.besson.dice_game.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.Holder;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

/**
 * 界面音效统一播放入口（沿用星斗场总音量倍率）。
 *
 * <p>§134 起，<b>所有按钮音效一律用原版的选项点击音</b>
 * （{@link SoundEvents#UI_BUTTON_CLICK}），模组不再自带点击音文件，
 * 也就不带那部分素材版权。</p>
 */
public final class UiSound {

    /** 原版「点击选项」音高（原版界面里普通按钮就是 1.0） */
    private static final float CLICK_PITCH = 1.0F;
    /** 取消 / 关闭用低一点的音高，听感更像「退出」 */
    private static final float CANCEL_PITCH = 0.8F;

    private UiSound() {
    }

    public static void play(SoundEvent sound, float pitch, float volumeScale) {
        if (sound == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.getSoundManager() == null) {
            return;
        }
        mc.getSoundManager().play(
                SimpleSoundInstance.forUI(sound, pitch, volumeScale * ArenaSound.MASTER_VOLUME));
    }

    public static void play(Holder<SoundEvent> sound, float pitch, float volumeScale) {
        if (sound == null) {
            return;
        }
        play(sound.value(), pitch, volumeScale);
    }

    public static void play(Holder<SoundEvent> sound, float pitch) {
        play(sound, pitch, 1.0F);
    }

    public static void play(Holder<SoundEvent> sound) {
        play(sound, 1f);
    }

    /** 普通按钮点击（原版 ui.button.click） */
    public static void click() {
        playVanilla(SoundEvents.UI_BUTTON_CLICK, CLICK_PITCH);
    }

    /** 确认 / 选中等正向操作（同样是原版点击音，音高略高） */
    public static void confirm() {
        playVanilla(SoundEvents.UI_BUTTON_CLICK, 1.2F);
    }

    /** 取消 / 关闭 / 返回（原版点击音，音高略低） */
    public static void cancel() {
        playVanilla(SoundEvents.UI_BUTTON_CLICK, CANCEL_PITCH);
    }

    private static void playVanilla(Holder<SoundEvent> sound, float pitch) {
        play(sound, pitch);
    }
}
