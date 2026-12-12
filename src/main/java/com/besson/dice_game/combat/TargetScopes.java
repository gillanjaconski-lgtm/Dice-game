package com.besson.dice_game.combat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.besson.dice_game.entity.YouthMountEntity;
import com.besson.dice_game.mobeffect.Bounty;
import com.besson.dice_game.mobeffect.BountyIndex;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;

/** Loaded-only queries. Call on the server thread; no chunk acquisition or tickets. */
public final class TargetScopes {
    private TargetScopes() { }

    public static List<LivingEntity> collect(ServerPlayer requester, TargetRule rule) {
        Objects.requireNonNull(rule, "rule");
        MinecraftServer server = server(requester);
        if (server == null || !loaded(server, requester)) {
            return List.of();
        }
        Map<UUID, LivingEntity> merged = new LinkedHashMap<>();
        double radius = rule.scope() == TargetRule.Scope.UNLIMITED
                ? server.getPlayerList().getSimulationDistance() * 16.0 : Math.sqrt(rule.maxDistSqr());
        AABB box = requester.getBoundingBox().inflate(radius);
        for (LivingEntity entity : requester.serverLevel().getEntitiesOfClass(LivingEntity.class, box)) {
            merged.putIfAbsent(entity.getUUID(), entity);
        }
        if (rule.scope() == TargetRule.Scope.UNLIMITED) {
            for (LivingEntity entity : BountyIndex.snapshotAliveLoaded()) {
                merged.putIfAbsent(entity.getUUID(), entity);
            }
        }
        if (rule.scope() == TargetRule.Scope.UNLIMITED || rule.allowCrossDimension()) {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                merged.putIfAbsent(player.getUUID(), player);
            }
        }
        return merged.values().stream().filter(target -> matchesNow(requester, target, rule)).toList();
    }

    public static boolean matchesNow(ServerPlayer requester, LivingEntity target, TargetRule rule) {
        Objects.requireNonNull(rule, "rule");
        MinecraftServer server = server(requester);
        if (server == null || !loaded(server, requester) || !loaded(server, target)) {
            return false;
        }
        boolean self = requester.getUUID().equals(target.getUUID());
        if (self && rule.kind() != TargetSessions.KIND_PLAYER_SELF) {
            return false;
        }
        boolean kindMatches = switch (rule.kind()) {
            case TargetSessions.KIND_PLAYER, TargetSessions.KIND_PLAYER_SELF -> target instanceof ServerPlayer;
            case TargetSessions.KIND_MOB -> !(target instanceof Player);
            case TargetSessions.KIND_ANY -> true;
            default -> false;
        };
        if (!kindMatches) {
            return false;
        }
        boolean sameLevel = requester.level() == target.level();
        boolean member;
        if (rule.scope() == TargetRule.Scope.UNLIMITED) {
            member = target instanceof ServerPlayer || Bounty.has(target)
                    || (sameLevel && requester.getBoundingBox()
                            .inflate(server.getPlayerList().getSimulationDistance() * 16.0)
                            .intersects(target.getBoundingBox()));
        } else {
            member = sameLevel ? requester.distanceToSqr(target) <= rule.maxDistSqr()
                    : rule.allowCrossDimension() && target instanceof ServerPlayer;
        }
        return member && rule.predicate().test(requester, target);
    }

    public static LivingEntity resolveLoaded(ServerPlayer requester, UUID targetUuid) {
        MinecraftServer server = server(requester);
        if (server == null || targetUuid == null) {
            return null;
        }
        ServerPlayer online = server.getPlayerList().getPlayer(targetUuid);
        if (online != null && loaded(server, online)) {
            return online;
        }
        for (ServerLevel level : server.getAllLevels()) {
            Entity entity = level.getEntity(targetUuid);
            if (entity instanceof LivingEntity living && loaded(server, living)) {
                return living;
            }
        }
        return null;
    }

    private static MinecraftServer server(ServerPlayer requester) {
        return requester == null ? null : requester.getServer();
    }

    private static boolean loaded(MinecraftServer server, LivingEntity entity) {
        if (entity == null || entity.isRemoved() || !entity.isAlive() || entity.isSpectator()
                || entity instanceof ArmorStand || entity instanceof YouthMountEntity
                || !(entity.level() instanceof ServerLevel level) || level.getServer() != server
                || !level.isLoaded(entity.blockPosition()) || level.getEntity(entity.getUUID()) != entity) {
            return false;
        }
        return !(entity instanceof Player)
                || entity instanceof ServerPlayer player
                    && !player.hasDisconnected()
                    && server.getPlayerList().getPlayer(player.getUUID()) == player;
    }
}
