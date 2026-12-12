package com.besson.dice_game.data.role;

import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.ArenaDamage;
import com.besson.dice_game.combat.ArenaTargets;
import com.besson.dice_game.combat.duel.ArenaStartEvent;
import com.besson.dice_game.net.ChineseGirlBurstPayload;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** 服务端权威的中华娘延迟聚拢、AOE 与红环时间线。 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class ChineseGirlBurstScheduler {

    private static final int AOE_TICK = 4;
    private static final int EFFECT_END_TICK = 10;
    private static final Map<UUID, UUID> CLAIMED_DUEL_ENDS = new ConcurrentHashMap<>();
    private static final Map<UUID, Pending> PENDING = new ConcurrentHashMap<>();

    private static final class Pending {
        private final UUID token;
        private final UUID owner;
        private final ResourceKey<Level> dimension;
        private final AABB bounds;
        private final long startGameTick;
        private final int damage;
        private boolean aoeApplied;

        private Pending(UUID token, UUID owner, ResourceKey<Level> dimension,
                        AABB bounds, long startGameTick, int damage) {
            this.token = token;
            this.owner = owner;
            this.dimension = dimension;
            this.bounds = bounds;
            this.startGameTick = startGameTick;
            this.damage = damage;
        }
    }

    private ChineseGirlBurstScheduler() {
    }

    /** 幂等领取一次决斗结算，满层与非满层分支都必须先经过这里。 */
    public static boolean claimDuelEnd(ServerPlayer player, UUID duelToken) {
        if (player == null || duelToken == null) {
            return false;
        }
        UUID previous = CLAIMED_DUEL_ENDS.put(player.getUUID(), duelToken);
        return !duelToken.equals(previous);
    }

    /** 在结束结算时登记一条新的服务端时间线。 */
    public static void schedule(ServerPlayer player, UUID token, int damage) {
        if (player == null || token == null || damage <= 0 || !player.isAlive()
                || player.isRemoved() || player.hasDisconnected() || player.connection == null
                || !player.server.isRunning() || !ChineseGirlSkillAdapter.isChineseGirl(player)) {
            return;
        }
        cancel(player.getUUID());
        long start = player.serverLevel().getGameTime();
        Pending pending = new Pending(token, player.getUUID(), player.level().dimension(),
                player.getBoundingBox().inflate(ChineseGirlSkillAdapter.AOE_RADIUS), start, damage);
        PENDING.put(player.getUUID(), pending);
        send(player, pending, ChineseGirlBurstPayload.ACTION_START);
        DiceGameMod.LOGGER.debug("[中华娘] {} 登记延迟爆发 token={} damage={} start={}",
                player.getName().getString(), token, damage, start);
    }

    /** 取消玩家当前时间线，并通知仍在观察该实体的客户端。 */
    public static void cancel(UUID playerId) {
        if (playerId == null) {
            return;
        }
        Pending pending = PENDING.remove(playerId);
        if (pending == null) {
            return;
        }
        ServerPlayer player = findPlayer(pending.owner);
        if (player != null) {
            send(player, pending, ChineseGirlBurstPayload.ACTION_CANCEL);
        }
    }

    public static void cancelAll() {
        for (UUID owner : new ArrayList<>(PENDING.keySet())) {
            cancel(owner);
        }
        PENDING.clear();
        CLAIMED_DUEL_ENDS.clear();
    }

    @SubscribeEvent
    public static void onArenaStart(ArenaStartEvent event) {
        if (event.player() != null) {
            cancel(event.player().getUUID());
        }
        if (event.target() instanceof ServerPlayer target) {
            cancel(target.getUUID());
        }
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (PENDING.isEmpty()) {
            return;
        }
        for (Pending pending : new ArrayList<>(PENDING.values())) {
            ServerPlayer player = findPlayer(event.getServer(), pending.owner);
            if (!isValid(player, pending)) {
                cancel(pending.owner);
                continue;
            }
            long elapsed = player.serverLevel().getGameTime() - pending.startGameTick;
            if (!pending.aoeApplied && elapsed >= AOE_TICK) {
                pending.aoeApplied = true;
                applyAoe(player, pending);
            }
            if (elapsed >= EFFECT_END_TICK) {
                cancel(pending.owner);
            }
        }
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            cancel(player.getUUID());
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID owner = event.getEntity().getUUID();
        cancel(owner);
        CLAIMED_DUEL_ENDS.remove(owner);
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        cancel(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        cancel(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            cancel(player.getUUID());
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        cancelAll();
    }

    private static boolean isValid(ServerPlayer player, Pending pending) {
        return player != null && player.isAlive() && !player.isRemoved() && !player.hasDisconnected()
                && ChineseGirlSkillAdapter.isChineseGirl(player)
                && player.level().dimension().equals(pending.dimension);
    }

    private static void applyAoe(ServerPlayer player, Pending pending) {
        for (LivingEntity target : player.serverLevel().getEntitiesOfClass(
                LivingEntity.class, pending.bounds,
                entity -> !pending.owner.equals(entity.getUUID())
                        && ArenaTargets.isHarmableBy(player, entity))) {
            ArenaDamage.apply(target, player, pending.damage);
        }
        DiceGameMod.LOGGER.debug("[中华娘] 延迟爆发落地 token={} damage={} targetsBounds={}",
                pending.token, pending.damage, pending.bounds);
    }

    private static void send(ServerPlayer player, Pending pending, int action) {
        ResourceLocation dimension = pending.dimension.location();
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(player,
                new ChineseGirlBurstPayload(pending.token, pending.owner, dimension,
                        player.getX(), player.getY(), player.getZ(), pending.startGameTick, action));
    }

    private static ServerPlayer findPlayer(UUID owner) {
        return findPlayer(net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer(), owner);
    }

    private static ServerPlayer findPlayer(net.minecraft.server.MinecraftServer server, UUID owner) {
        return server == null || owner == null ? null : server.getPlayerList().getPlayer(owner);
    }
}
