package com.besson.dice_game.item;

import net.minecraft.world.item.Item;

/** 普通材料白卡；单组最多堆叠 16 张，不作为战斗牌或效果牌注册。 */
public final class BlankCardItem extends Item {

    public BlankCardItem(Properties properties) {
        super(properties.stacksTo(16));
    }
}
