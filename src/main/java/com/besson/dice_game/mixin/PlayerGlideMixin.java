package com.besson.dice_game.mixin;

import com.besson.dice_game.chip.ChipGlide;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 起滑翔的入口：原版只看胸甲槽，这里补上「装配了幻想鞘翅筹码」这条。
 *
 * <p>原版逻辑（{@code Player#tryToStartFallFlying}）：
 * 空中 + 未滑翔 + 不在水里 + 无漂浮 → 取胸甲槽物品 → {@code canElytraFly} → 起滑翔。</p>
 */
@Mixin(Player.class)
public abstract class PlayerGlideMixin {

    @Inject(method = "tryToStartFallFlying", at = @At("HEAD"), cancellable = true)
    private void dice_game$startChipGlide(CallbackInfoReturnable<Boolean> cir) {
        Player self = (Player) (Object) this;
        if (self.isFallFlying() || self.onGround() || self.isInWater() || self.isPassenger()
                || self.hasEffect(MobEffects.LEVITATION)) {
            return;
        }
        if (!ChipGlide.allowed(self)) {
            return;
        }
        self.startFallFlying();
        cir.setReturnValue(true);
    }
}
