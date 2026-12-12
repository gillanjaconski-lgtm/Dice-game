package com.besson.dice_game.mobeffect;

import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;

/**
 * 金币炸弹：180 秒后引爆，对持有者及周围 6 米内生物造成 3 点星斗伤害。
 *
 * <p>转账时转移给收款方并记录上一任持有者；到期检测与引爆逻辑见 {@link CoinBombTracker}。</p>
 */
public class CoinBombEffect extends MobEffect {

    public CoinBombEffect() {
        super(MobEffectCategory.HARMFUL, 0xFFB830);
    }
}
