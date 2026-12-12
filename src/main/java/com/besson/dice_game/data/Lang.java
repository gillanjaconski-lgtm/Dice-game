package com.besson.dice_game.data;

import com.besson.dice_game.chip.ChipText;

/**
 * 极简取词助手：{@code Lang.t("key")} → 当前客户端语言下的文本。
 *
 * <p>玩家可见的界面文案统一走 lang 文件，Java 里只留 key；
 * 找不到 key 时原样返回 key，方便一眼看出漏翻。</p>
 */
public final class Lang {

    private Lang() {
    }

    public static String t(String key) {
        return ChipText.resolve(key);
    }
}
