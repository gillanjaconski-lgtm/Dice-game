package com.besson.dice_game.mixin;

import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * 访问 {@link LivingEntity} 的 {@code swimAmount} / {@code swimAmountO}，
 * 供星斗场「活版门」趴姿渲染在单帧内临时置为 1.0F 并在 {@code finally} 严格还原。
 */
@Mixin(LivingEntity.class)
public interface LivingEntitySwimAccessor {

    @Accessor("swimAmount")
    float dice_game$getSwimAmount();

    @Accessor("swimAmount")
    void dice_game$setSwimAmount(float value);

    @Accessor("swimAmountO")
    float dice_game$getSwimAmountO();

    @Accessor("swimAmountO")
    void dice_game$setSwimAmountO(float value);
}
