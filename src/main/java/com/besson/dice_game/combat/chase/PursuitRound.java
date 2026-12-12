package com.besson.dice_game.combat.chase;

import java.util.Objects;
import java.util.UUID;
import com.besson.dice_game.battle.BattleRules;

/** Immutable original A -> K context. Counter/CA direction must never replace it. */
public record PursuitRound(UUID battleId, int sid, int round, long actionId, long chainId,
        UUID holderId, UUID targetId, BattleRules.DefenseBreakdown defense,
        boolean zeroAllDefense, boolean firstValidBonus, long mainCompleteTick) {
    public PursuitRound {
        Objects.requireNonNull(battleId);
        Objects.requireNonNull(holderId);
        Objects.requireNonNull(targetId);
        Objects.requireNonNull(defense);
        if (sid <= 0 || actionId <= 0 || chainId <= 0 || holderId.equals(targetId)) {
            throw new IllegalArgumentException("Invalid pursuit round identity");
        }
    }
}
