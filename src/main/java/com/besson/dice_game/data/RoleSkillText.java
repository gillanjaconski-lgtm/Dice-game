package com.besson.dice_game.data;

/**
 * 技能卡技能文案（主动 / 被动 / 潜能突破 + 专属名词解释）。
 *
 * <p>文案来源：{@code 素材\星光竞技场材质记录\角色卡\角色升级文案.txt} 的「角色技能」段，
 * 由 {@code 工具\review\_gen_role_skill_text.py} 生成，请勿手改本文件。</p>
 *
 * <p>索引与 {@link RoleCards#NAMES} 一一对应（0 = role_01）。</p>
 */
public final class RoleSkillText {

    private static final String[][] TEXT = {
            // 老板娘
            {"role.dice_game.role_01.skill.1", "role.dice_game.role_01.skill.2", "role.dice_game.role_01.skill.3"},
            // 修女
            {"role.dice_game.role_02.skill.1", "role.dice_game.role_02.skill.2", "role.dice_game.role_02.skill.3"},
            // 忍者
            {"role.dice_game.role_03.skill.1", "role.dice_game.role_03.skill.2", "role.dice_game.role_03.skill.3"},
            // 吸血鬼
            {"role.dice_game.role_04.skill.1", "role.dice_game.role_04.skill.2", "role.dice_game.role_04.skill.3"},
            // 仓鼠球
            {"role.dice_game.role_05.skill.1", "role.dice_game.role_05.skill.2", "role.dice_game.role_05.skill.3"},
            // 售货员
            {"role.dice_game.role_06.skill.1", "role.dice_game.role_06.skill.2", "role.dice_game.role_06.skill.3"},
            // 垃圾桶
            {"role.dice_game.role_07.skill.1", "role.dice_game.role_07.skill.2", "role.dice_game.role_07.skill.3"},
            // 好吃熊猫
            {"role.dice_game.role_08.skill.1", "role.dice_game.role_08.skill.2", "role.dice_game.role_08.skill.3"},
            // 暗影猎手
            {"role.dice_game.role_09.skill.1", "role.dice_game.role_09.skill.2", "role.dice_game.role_09.skill.3"},
            // 史莱姆
            {"role.dice_game.role_10.skill.1", "role.dice_game.role_10.skill.2", "role.dice_game.role_10.skill.3"},
            // 中华娘
            {"role.dice_game.role_11.skill.1", "role.dice_game.role_11.skill.2", "role.dice_game.role_11.skill.3"},
            // 占卜少女
            {"role.dice_game.role_12.skill.1", "role.dice_game.role_12.skill.2", "role.dice_game.role_12.skill.3"},
            // 太刀侍卫
            {"role.dice_game.role_13.skill.1", "role.dice_game.role_13.skill.2"},
            // 女王
            {"role.dice_game.role_14.skill.1", "role.dice_game.role_14.skill.2", "role.dice_game.role_14.skill.3"},
            // 清扫机器人
            {"role.dice_game.role_15.skill.1", "role.dice_game.role_15.skill.2", "role.dice_game.role_15.skill.3"},
            // 黑市掌权人（原「地下少主」，2026-11-17 改名）
            {"role.dice_game.role_16.skill.1", "role.dice_game.role_16.skill.2", "role.dice_game.role_16.skill.3"},
            // 青春少女
            {"role.dice_game.role_17.skill.1", "role.dice_game.role_17.skill.2", "role.dice_game.role_17.skill.3"},
            // 网络骇客
            {"role.dice_game.role_18.skill.1", "role.dice_game.role_18.skill.2", "role.dice_game.role_18.skill.3"},
            // 调查员
            {"role.dice_game.role_19.skill.1", "role.dice_game.role_19.skill.2", "role.dice_game.role_19.skill.3"},
            // 机械师
            {"role.dice_game.role_20.skill.1", "role.dice_game.role_20.skill.2", "role.dice_game.role_20.skill.3"},
            // 风水师
            {"role.dice_game.role_21.skill.1", "role.dice_game.role_21.skill.2", "role.dice_game.role_21.skill.3"},
            // 小狐狸
            {"role.dice_game.role_22.skill.1", "role.dice_game.role_22.skill.2"},
            // 枪匠
            {"role.dice_game.role_23.skill.1", "role.dice_game.role_23.skill.2", "role.dice_game.role_23.skill.3"},
            // 蛟龙
            {"role.dice_game.role_24.skill.1", "role.dice_game.role_24.skill.2", "role.dice_game.role_24.skill.3"},
            // 匿行侦探
            {"role.dice_game.role_25.skill.1", "role.dice_game.role_25.skill.2", "role.dice_game.role_25.skill.3"},
            // 巨力怪神
            {"role.dice_game.role_26.skill.1", "role.dice_game.role_26.skill.2", "role.dice_game.role_26.skill.3"},
            // 魔物触手
            {"role.dice_game.role_27.skill.1", "role.dice_game.role_27.skill.2", "role.dice_game.role_27.skill.3"},
            // 麻烦侦探
            {"role.dice_game.role_28.skill.1", "role.dice_game.role_28.skill.2", "role.dice_game.role_28.skill.3"},
            // 收容生物
            {"role.dice_game.role_29.skill.1", "role.dice_game.role_29.skill.2", "role.dice_game.role_29.skill.3"},
            // 锦鲤
            {"role.dice_game.role_30.skill.1", "role.dice_game.role_30.skill.2", "role.dice_game.role_30.skill.3"},
    };

    private RoleSkillText() {
    }

    /** 该角色的技能文案（索引 0 = role_01），越界返回空数组。 */
    public static String[] of(int index) {
        if (index < 0 || index >= TEXT.length) {
            return new String[0];
        }
        String[] keys = TEXT[index];
        String[] out = new String[keys.length];
        for (int i = 0; i < keys.length; i++) {
            out[i] = com.besson.dice_game.chip.ChipText.resolve(keys[i]);
        }
        return out;
    }
}
