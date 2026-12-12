package com.besson.dice_game.mobeffect;

import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;

/**
 * 天降神兵：期间获得创造飞行 + 伤害免疫。
 *
 * <p>能力开关见 {@link DivineHandler}（监听获得/结束事件）。</p>
 */
public class DivineEffect extends MobEffect {

    public DivineEffect() {
        super(MobEffectCategory.BENEFICIAL, 0xFFD966);
    }
}
