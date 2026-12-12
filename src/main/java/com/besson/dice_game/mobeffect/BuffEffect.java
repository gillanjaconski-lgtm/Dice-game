package com.besson.dice_game.mobeffect;

import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;

/**
 * 通用效果：自身不带 tick 逻辑，只承载属性加成或作为状态标记。
 *
 * <p>属性加成在 {@code DiceGameMod} 注册时通过
 * {@link MobEffect#addAttributeModifier} 挂上，效果消失后由原版自动移除。</p>
 *
 * <p>用途：岿然不动（护甲）、狂暴（攻击）、王之力（伤害）、高升炮 / 是他干的（纯标记）。</p>
 */
public class BuffEffect extends MobEffect {

    public BuffEffect(MobEffectCategory category, int color) {
        super(category, color);
    }
}
