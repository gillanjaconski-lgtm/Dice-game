package com.besson.dice_game.data;

/**
 * 玩家 / 实体 persistentData 里跨文件共用的 NBT 键。
 *
 * <p>以前各处各自按字面量写一份，键名一漂移就静默读不到值（不报错、只是功能失效）。
 * 集中到这里，改键名只改一处。</p>
 */
public final class NbtKeys {

    /** 主动技能到期 gameTime（{@code RoleSkills.KEY_CD}、{@code ChipAbilities.KEY_SKILL_CD} 共用）。 */
    public static final String SKILL_CD = "dice_game_skill_cd";

    private NbtKeys() {
    }
}
