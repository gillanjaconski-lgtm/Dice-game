package com.besson.dice_game.mobeffect;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.duel.DuelTag;

/**
 * 雷暴将至：每 10 秒判定一次，50% 概率在自身位置落雷。
 *
 * <p>落雷点取该 x/z 上最高的阻挡方块（有屋顶时劈屋顶）。</p>
 */
public class LightningStormEffect extends MobEffect {

    public LightningStormEffect() {
        super(MobEffectCategory.HARMFUL, 0xFFE066);
    }

    @Override
    public boolean shouldApplyEffectTickThisTick(int duration, int amplifier) {
        // 每 10 秒（200 tick）判定一次
        return duration % 200 == 0;
    }

    @Override
    public boolean applyEffectTick(LivingEntity entity, int amplifier) {
        if (!(entity.level() instanceof ServerLevel level)) {
            return true;
        }
        if (entity instanceof Player player && (player.isCreative() || player.isSpectator())) {
            return true;
        }
        if (DuelTag.isDueling(entity)) {
            return true;
        }
        float chance = com.besson.dice_game.Config.f(
                com.besson.dice_game.Config.THUNDER_STORM_CHANCE, 0.5);
        if (entity.getRandom().nextFloat() >= chance) {
            return true;
        }
        BlockPos base = entity.blockPosition();
        BlockPos strike = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, base);
        LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(level);
        if (bolt != null) {
            bolt.moveTo(Vec3.atBottomCenterOf(strike));
            level.addFreshEntity(bolt);
            DiceGameMod.LOGGER.info("[事件] 雷暴将至：{} 被落雷命中", entity.getName().getString());
        }
        return true;
    }
}
