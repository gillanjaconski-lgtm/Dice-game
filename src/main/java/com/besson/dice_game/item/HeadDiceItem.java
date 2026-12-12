package com.besson.dice_game.item;

import com.besson.dice_game.dice.DiceItem;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.block.entity.SkullBlockEntity;

/**
 * 玩家头部外观的地块骰；骰点与地块效果沿用普通骰子实现。
 *
 * <p>对齐原版 {@code PlayerHeadItem} 的 {@link ResolvableProfile} 异步解析流程，
 * 但不开放方块放置与头盔槽穿戴。</p>
 */
public final class HeadDiceItem extends DiceItem {

    public HeadDiceItem(Properties properties) {
        super(properties.stacksTo(1));
    }

    @Override
    public void verifyComponentsAfterLoad(ItemStack stack) {
        super.verifyComponentsAfterLoad(stack);
        ResolvableProfile profile = stack.get(DataComponents.PROFILE);
        if (profile != null && !profile.isResolved()) {
            profile.resolve().thenAcceptAsync(
                    resolved -> stack.set(DataComponents.PROFILE, resolved),
                    SkullBlockEntity.CHECKED_MAIN_THREAD_EXECUTOR);
        }
    }
}
