package com.besson.dice_game.mixin;

import com.besson.dice_game.chip.ChipGlide;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 滑翔的维持：每 tick 原版会复核胸甲槽，不是鞘翅就把滑翔标志清掉。
 *
 * <p>装配了幻想鞘翅筹码时，这里直接接管：不清标志、跳过原版复核；
 * 方块值扣光后 {@link ChipGlide#allowed} 变 false，原版逻辑照常把滑翔关掉。</p>
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityGlideMixin {

    @Inject(method = "updateFallFlying", at = @At("HEAD"), cancellable = true)
    private void dice_game$keepChipGlide(CallbackInfo ci) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!(self instanceof Player player)) {
            return;
        }
        if (!self.isFallFlying()) {
            return;
        }
        if (self.onGround() || self.isPassenger() || self.isInWater()
                || self.hasEffect(MobEffects.LEVITATION)) {
            return;
        }
        // 胸甲槽里真有鞘翅就交给原版（耐久、滑翔音效都按原版走）
        if (self.getItemBySlot(EquipmentSlot.CHEST).canElytraFly(self)) {
            return;
        }
        if (!ChipGlide.allowed(player)) {
            return;
        }
        if (!self.level().isClientSide()) {
            player.startFallFlying();
        }
        ci.cancel();
    }
}
