package com.besson.dice_game.data;

import java.util.List;

/**
 * 技能卡名称表。角色系统重做中：目前只有物品与贴图，没有数据组件与界面。
 *
 * <p>id 固定为 {@code role_01} … {@code role_29}，顺序与
 * {@code 素材/卡牌/角色卡} 的排列一致，后续重做时按 id 接回数据即可。</p>
 */
public final class RoleCards {

    /** 顺序表：索引 0 对应 role_01。 */
    public static final List<String> NAMES = List.of(
            "role.dice_game.role_01.name",
            "role.dice_game.role_02.name",
            "role.dice_game.role_03.name",
            "role.dice_game.role_04.name",
            "role.dice_game.role_05.name",
            "role.dice_game.role_06.name",
            "role.dice_game.role_07.name",
            "role.dice_game.role_08.name",
            "role.dice_game.role_09.name",
            "role.dice_game.role_10.name",
            "role.dice_game.role_11.name",
            "role.dice_game.role_12.name",
            "role.dice_game.role_13.name",
            "role.dice_game.role_14.name",
            "role.dice_game.role_15.name",
            "role.dice_game.role_16.name",
            "role.dice_game.role_17.name",
            "role.dice_game.role_18.name",
            "role.dice_game.role_19.name",
            "role.dice_game.role_20.name",
            "role.dice_game.role_21.name",
            "role.dice_game.role_22.name",
            "role.dice_game.role_23.name",
            "role.dice_game.role_24.name",
            "role.dice_game.role_25.name",
            "role.dice_game.role_26.name",
            "role.dice_game.role_27.name",
            "role.dice_game.role_28.name",
            "role.dice_game.role_29.name",
            "role.dice_game.role_30.name");

    private RoleCards() {
    }

    /** role_01 … role_29 */
    public static String id(int index) {
        return String.format("role_%02d", index + 1);
    }

    public static int count() {
        return NAMES.size();
    }

    /** 取显示名（索引 0 = role_01），越界返回「未知技能卡」。 */
    public static String name(int index) {
        if (index < 0 || index >= NAMES.size()) {
            return "未知技能卡";
        }
        return com.besson.dice_game.chip.ChipText.resolve(NAMES.get(index));
    }
}
