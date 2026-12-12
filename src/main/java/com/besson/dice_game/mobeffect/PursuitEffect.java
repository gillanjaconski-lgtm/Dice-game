package com.besson.dice_game.mobeffect;

import com.besson.dice_game.combat.chase.PursuitLifecycle;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.LivingEntity;

/** Ordinary, curable beneficial potion; provenance lives in PursuitLifecycle. */
public final class PursuitEffect extends MobEffect {
    public PursuitEffect() { super(MobEffectCategory.BENEFICIAL, 0xF3AC6E); }
    @Override public boolean shouldApplyEffectTickThisTick(int duration, int amplifier) { return true; }
    @Override public boolean applyEffectTick(LivingEntity holder, int amplifier) {
        PursuitLifecycle.tickFromEffect(holder);
        return true;
    }
}
