package com.besson.dice_game.combat;

import java.util.Objects;
import java.util.function.BiPredicate;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/** Immutable server authority for both discovery and confirmation. */
public record TargetRule(Scope scope, double maxDistSqr, int kind,
        boolean allowCrossDimension, boolean allowDynamicTargets,
        BiPredicate<ServerPlayer, LivingEntity> predicate) {
    public enum Scope { FINITE, UNLIMITED }

    public TargetRule {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(predicate, "predicate");
        if (kind < TargetSessions.KIND_PLAYER || kind > TargetSessions.KIND_PLAYER_SELF) {
            throw new IllegalArgumentException("Unknown target kind: " + kind);
        }
        if (scope == Scope.UNLIMITED) {
            if (maxDistSqr != 0.0 || !allowCrossDimension) {
                throw new IllegalArgumentException("Unlimited requires zero distance and cross-dimension membership");
            }
        } else {
            if (!Double.isFinite(maxDistSqr) || maxDistSqr <= 0.0) {
                throw new IllegalArgumentException("Finite distance squared must be positive and finite");
            }
            if (allowCrossDimension && kind != TargetSessions.KIND_PLAYER
                    && kind != TargetSessions.KIND_PLAYER_SELF) {
                throw new IllegalArgumentException("Finite cross-dimension rules are player-only");
            }
        }
    }

    public static TargetRule unlimited(int kind, BiPredicate<ServerPlayer, LivingEntity> predicate) {
        return new TargetRule(Scope.UNLIMITED, 0.0, kind, true, true, predicate);
    }

    public static TargetRule finite(double maxDistSqr, int kind, boolean crossDimension,
            BiPredicate<ServerPlayer, LivingEntity> predicate) {
        return new TargetRule(Scope.FINITE, maxDistSqr, kind, crossDimension, true, predicate);
    }

    public TargetRule withDynamicTargets(boolean enabled) {
        return new TargetRule(scope, maxDistSqr, kind, allowCrossDimension, enabled, predicate);
    }
}
