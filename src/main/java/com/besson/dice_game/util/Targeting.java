package com.besson.dice_game.util;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * 目标检索的公共小工具（附近玩家 / 附近生物 / 最近玩家 / 水平距离）。
 *
 * <p>把散落在各技能适配器、卡牌效果里的
 * {@code getEntitiesOfClass(...) + distanceToSqr(...)} 手写过滤收拢到一处，
 * 语义统一、减少复制粘贴。所有方法都是纯查询，无副作用。</p>
 *
 * <p><b>距离口径</b>：{@link #nearPlayers} / {@link #nearLiving} 用<b>三维</b>
 * {@code distanceToSqr}；{@link #nearPlayersHorizontal} 用<b>水平</b>距离
 * （{@code dx²+dz²}，忽略高度差）。调用方按各自原有口径选用，勿混用。</p>
 */
public final class Targeting {

    private Targeting() {
    }

    /** 两实体的水平距离平方（忽略 Y） */
    public static double horizontalDistSqr(Entity a, Entity b) {
        double dx = a.getX() - b.getX();
        double dz = a.getZ() - b.getZ();
        return dx * dx + dz * dz;
    }

    /** 两点间的水平距离平方（忽略 Y） */
    public static double horizontalDistSqr(Vec3 a, Vec3 b) {
        double dx = a.x - b.x;
        double dz = a.z - b.z;
        return dx * dx + dz * dz;
    }

    /**
     * {@code center} 周围 {@code range} 格内的玩家（<b>三维</b>距离），可含/不含自己。
     *
     * <p>与原 {@code EffectCards.playersNear} 逐字节等价：含自己时先加入 center，
     * 再遍历同维度内 {@code != center && isAlive && distanceToSqr <= range²} 的玩家。</p>
     */
    public static List<ServerPlayer> nearPlayers(ServerPlayer center, double range, boolean includeSelf) {
        List<ServerPlayer> out = new ArrayList<>();
        if (center == null) {
            return out;
        }
        if (includeSelf) {
            out.add(center);
        }
        double max = range * range;
        for (ServerPlayer p : center.serverLevel().getPlayers(
                p -> p != center && p.isAlive() && p.distanceToSqr(center) <= max)) {
            out.add(p);
        }
        return out;
    }

    /**
     * {@code center} 周围 {@code range} 格内的玩家（<b>水平</b>距离，忽略高度差），可含/不含自己。
     *
     * <p>与原 {@code SlimeSkillAdapter.healNearbyPlanar} 的口径一致（{@code dx²+dz²}）。</p>
     */
    public static List<ServerPlayer> nearPlayersHorizontal(ServerPlayer center, double range, boolean includeSelf) {
        List<ServerPlayer> out = new ArrayList<>();
        if (center == null) {
            return out;
        }
        double max = range * range;
        if (includeSelf) {
            out.add(center);
        }
        for (ServerPlayer p : center.serverLevel().getPlayers(
                p -> p != center && p.isAlive() && horizontalDistSqr(p, center) <= max)) {
            out.add(p);
        }
        return out;
    }

    /** {@code center} 周围 {@code range} 格内最近的玩家（不含自己）；没有则 null */
    public static ServerPlayer nearestPlayer(ServerPlayer center, double range) {
        if (center == null) {
            return null;
        }
        double max = range * range;
        ServerPlayer best = null;
        double bestSqr = Double.MAX_VALUE;
        for (ServerPlayer p : center.serverLevel().getPlayers(
                p -> p != center && p.isAlive() && p.distanceToSqr(center) <= max)) {
            double d = p.distanceToSqr(center);
            if (d < bestSqr) {
                bestSqr = d;
                best = p;
            }
        }
        return best;
    }

    /**
     * 以 {@code center} 为中心、{@code range} 为立方半边的盒内所有满足 {@code filter} 的生物
     * （<b>三维</b>距离再过滤一次，避免盒角处超出 range）。
     */
    public static List<LivingEntity> nearLiving(Level level, Vec3 center, double range,
            Predicate<? super LivingEntity> filter) {
        AABB box = new AABB(center.x - range, center.y - range, center.z - range,
                center.x + range, center.y + range, center.z + range);
        double max = range * range;
        return level.getEntitiesOfClass(LivingEntity.class, box,
                e -> e != null && e.isAlive() && e.distanceToSqr(center) <= max
                        && (filter == null || filter.test(e)));
    }

    /** 同 {@link #nearLiving}，但围绕某实体（取其实体中心与包围盒），便于以玩家为圆心调用 */
    public static List<LivingEntity> nearLiving(Entity center, double range, Predicate<? super LivingEntity> filter) {
        ServerLevel level = (ServerLevel) center.level();
        double max = range * range;
        return level.getEntitiesOfClass(LivingEntity.class, center.getBoundingBox().inflate(range),
                e -> e != null && e.isAlive() && e.distanceToSqr(center) <= max
                        && (filter == null || filter.test(e)));
    }
}
