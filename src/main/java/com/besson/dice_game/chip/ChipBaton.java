package com.besson.dice_game.chip;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;
import com.besson.dice_game.combat.ArenaDamage;
import com.besson.dice_game.combat.ArenaTargets;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/**
 * 警用电棍（金·科技）：自身发起的决斗结束后，消耗 10 电量，
 * 对 3 米内所有目标造成「此次决斗对守方造成的实际伤害」的 50%。
 *
 * <p>「此次决斗伤害」只算攻方本体打出的实际扣血（结算时 applied），
 * <b>不含追击伤害</b>；追击计入攻方的伤害归属是 ChaseEngine 那边的事。</p>
 */
public final class ChipBaton {

    public static final String CHIP = "tech_baton";
    public static final int COST = 10;
    public static final double RADIUS = 3.0D;
    public static final double RATIO = 0.5D;

    private ChipBaton() {
    }

    public static void applyOnEnd(ServerPlayer player, int dealtThisDuel) {
        if (player == null || dealtThisDuel <= 0) {
            return;
        }
        if (!ChipLoadout.equippedIds(player).contains(CHIP)) {
            return;
        }
        if (LayerStore.get(player, LayerKind.CHARGE) < COST) {
            return;
        }
        LayerStore.spend(player, LayerKind.CHARGE, COST);
        int dmg = Math.max(1, (int) Math.round(dealtThisDuel * RATIO));
        var list = player.serverLevel().getEntitiesOfClass(LivingEntity.class,
                player.getBoundingBox().inflate(RADIUS),
                e -> e != player && ArenaTargets.isHarmableBy(player, e));
        for (LivingEntity e : list) {
            ArenaDamage.apply(e, player, dmg);
        }
    }
}
