package com.besson.dice_game.mob;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;

/** 怪物蛋：右键方块生成一只小浣熊。 */
public class MonsterEggItem extends Item {

    public MonsterEggItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        var level = context.getLevel();
        if (level.isClientSide()) {
            return InteractionResult.sidedSuccess(true);
        }
        if (!(level instanceof ServerLevel serverLevel)) {
            return InteractionResult.FAIL;
        }
        BlockPos pos = context.getClickedPos().relative(context.getClickedFace());
        var raccoon = DiceGameMod.RACCOON_THIEF.get().create(serverLevel);
        if (raccoon == null) {
            return InteractionResult.FAIL;
        }
        raccoon.moveTo(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D,
                context.getPlayer() != null ? context.getPlayer().getYRot() : 0.0F, 0.0F);
        serverLevel.addFreshEntity(raccoon);
        level.playSound(null, pos, net.minecraft.sounds.SoundEvents.CHICKEN_EGG,
                net.minecraft.sounds.SoundSource.NEUTRAL, 1.0F, 1.0F);
        if (context.getPlayer() != null && !context.getPlayer().getAbilities().instabuild) {
            context.getItemInHand().shrink(1);
        }
        return InteractionResult.sidedSuccess(false);
    }
}
