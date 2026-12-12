package com.besson.dice_game.mobeffect;

import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;

/**
 * 改造：倒计时结束时，对生效目标造成「当前血量」的星斗伤害。
 *
 * <p>触发逻辑见 {@link ModificationHandler}（监听到期事件，不需要 tick）。</p>
 */
public class ModificationEffect extends MobEffect {

    public ModificationEffect() {
        super(MobEffectCategory.HARMFUL, 0x8B5CF6);
    }
}
