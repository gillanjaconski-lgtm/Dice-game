package com.besson.dice_game.mobeffect;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.ArenaDamage;
import com.besson.dice_game.combat.ArenaTargets;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * 金币炸弹状态中枢（施加 / 转账转移 / 自然到期引爆 / 死亡登出清理）。
 *
 * <ul>
 *   <li>持久化键 {@code dice_game_coin_bomb_owner} 存在玩家 {@code persistentData} 中，
 *       记录上一任转移者 UUID（首次无来源不写该键），随玩家离线自动落盘保存；
 *       剩余时长由原版 {@link MobEffectInstance} 自身持久化，决斗期间由
 *       {@code ArenaFreeze#onEffectExpired} 与 {@code ArenaEffects} 自动暂停并在离场后恢复。</li>
 *   <li>自然到期采用 {@link #PENDING_CHECK} + {@link ServerTickEvent.Post}（同 {@code FuzeTracker}），
 *       避免 {@code server.execute} 在主线程当场同步执行时 {@code hasEffect} 仍为 {@code true} 的坑。</li>
 * </ul>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class CoinBombTracker {

    /** 持久化在玩家 NBT 中的上一任持有者 UUID（无此键表示首次无来源）。 */
    public static final String KEY_LAST_OWNER = "dice_game_coin_bomb_owner";

    /** 默认持续时长：180 秒（3600 ticks）。 */
    public static final int DURATION_TICKS = 180 * 20;

    /** 爆炸半径：6 米。 */
    public static final double EXPLODE_RADIUS = 6.0D;

    /** 爆炸伤害：3 点星斗伤害。 */
    public static final int EXPLODE_DAMAGE = 3;

    /** 待在 tick 末尾复核是否真正自然到期的玩家 UUID 集合。 */
    private static final Set<UUID> PENDING_CHECK = new HashSet<>();

    private CoinBombTracker() {
    }

    /** 坏事件触发：给指定玩家施加 180 秒金币炸弹，首次无来源（清空 lastOwner）。 */
    public static void applyInitial(ServerPlayer target) {
        if (target == null) {
            return;
        }
        PENDING_CHECK.remove(target.getUUID());
        clearLastOwner(target);
        target.removeEffect(DiceGameMod.COIN_BOMB);
        target.addEffect(new MobEffectInstance(DiceGameMod.COIN_BOMB,
                DURATION_TICKS, 0, false, true, true));
    }

    /**
     * 商店转账成功后调用：若发起方身上有金币炸弹，则将其剩余时长转移继承给收款方，
     * 并把收款方的 {@code lastOwner} 更新为本次转账发起者。
     * 若收款方原本也持有金币炸弹，保留较长时长。
     */
    public static void onTransfer(ServerPlayer from, ServerPlayer to) {
        if (from == null || to == null || from == to) {
            return;
        }
        MobEffectInstance fromInst = from.getEffect(DiceGameMod.COIN_BOMB);
        if (fromInst == null) {
            return;
        }
        int fromDur = Math.max(1, fromInst.getDuration());
        // 先清理发起方状态与 Buff（走非自然移除路径，不引爆）
        PENDING_CHECK.remove(from.getUUID());
        clearLastOwner(from);
        from.removeEffect(DiceGameMod.COIN_BOMB);

        // 收款方若已有炸弹，取较长剩余时长
        MobEffectInstance toInst = to.getEffect(DiceGameMod.COIN_BOMB);
        int finalDur = toInst != null ? Math.max(fromDur, Math.max(1, toInst.getDuration())) : fromDur;

        PENDING_CHECK.remove(to.getUUID());
        setLastOwner(to, from.getUUID());
        to.removeEffect(DiceGameMod.COIN_BOMB);
        to.addEffect(new MobEffectInstance(DiceGameMod.COIN_BOMB,
                finalDur, 0, false, true, true));
    }

    // ------------------------------------------------------------------ 生命周期监听

    /**
     * 自然到期（LOWEST 且未被 ArenaFreeze 取消）：入队等待本 tick 末复核引爆。
     * 决斗期间 ArenaFreeze.onEffectExpired 会 cancel 本事件并重设时长，从而自动暂停倒计时。
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onExpired(MobEffectEvent.Expired event) {
        if (event.isCanceled()) {
            return;
        }
        if (event.getEntity() instanceof ServerPlayer sp && isCoinBomb(event.getEffectInstance())) {
            PENDING_CHECK.add(sp.getUUID());
        }
    }

    /** 喝牛奶或其他非自然方式移除：不引爆，清理来源记录。 */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onRemoved(MobEffectEvent.Remove event) {
        if (event.isCanceled()) {
            return;
        }
        if (event.getEntity() instanceof ServerPlayer sp && isCoinBomb(event.getEffectInstance())) {
            PENDING_CHECK.remove(sp.getUUID());
            clearLastOwner(sp);
        }
    }

    /** 死亡（LOWEST 避开不死图腾）：不引爆，清理记录。 */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (event.isCanceled()) {
            return;
        }
        if (event.getEntity() instanceof ServerPlayer sp) {
            PENDING_CHECK.remove(sp.getUUID());
            clearLastOwner(sp);
        }
    }

    /** 登出：只移出内存待检队列；persistentData 中的 lastOwner 保留到下次上线。 */
    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            PENDING_CHECK.remove(sp.getUUID());
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        PENDING_CHECK.clear();
    }

    /** Tick 末复核：确认效果已从 activeEffects 摘除后才引爆，彻底避开同步执行误判。 */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (PENDING_CHECK.isEmpty()) {
            return;
        }
        MinecraftServer server = event.getServer();
        var ids = new java.util.ArrayList<>(PENDING_CHECK);
        PENDING_CHECK.clear();
        for (UUID id : ids) {
            ServerPlayer holder = server.getPlayerList().getPlayer(id);
            if (holder == null || !holder.isAlive() || holder.hasEffect(DiceGameMod.COIN_BOMB)) {
                continue;
            }
            explode(server, holder);
        }
    }

    // ------------------------------------------------------------------ 内部

    private static void explode(MinecraftServer server, ServerPlayer holder) {
        UUID ownerId = getLastOwner(holder);
        clearLastOwner(holder);
        Entity attacker = ownerId == null ? null : server.getPlayerList().getPlayer(ownerId);

        double rSq = EXPLODE_RADIUS * EXPLODE_RADIUS;
        var box = holder.getBoundingBox().inflate(EXPLODE_RADIUS);
        Set<UUID> hit = new HashSet<>();

        // 持有者本人
        hit.add(holder.getUUID());
        if (ArenaTargets.isHarmableBy(attacker, holder)) {
            ArenaDamage.apply(holder, attacker, EXPLODE_DAMAGE);
        }

        // 周围 6 米内可伤害生物（无来源时以 holder 作为归属保护同主宠物/女仆与非 PvP 玩家）
        Entity aoeAttacker = attacker != null ? attacker : holder;
        for (LivingEntity e : holder.serverLevel().getEntitiesOfClass(LivingEntity.class, box)) {
            if (!hit.add(e.getUUID())) {
                continue;
            }
            if (e.distanceToSqr(holder) <= rSq && ArenaTargets.isHarmableBy(aoeAttacker, e)) {
                ArenaDamage.apply(e, attacker, EXPLODE_DAMAGE);
            }
        }
        DiceGameMod.LOGGER.info("[金币炸弹] {} 身上炸弹引爆（来源={}），对周围 6m 造成 {} 点星斗伤害",
                holder.getName().getString(), ownerId, EXPLODE_DAMAGE);
    }

    private static boolean isCoinBomb(MobEffectInstance inst) {
        return inst != null && inst.getEffect().value() == DiceGameMod.COIN_BOMB.get();
    }

    private static UUID getLastOwner(ServerPlayer player) {
        var tag = player.getPersistentData();
        if (!tag.hasUUID(KEY_LAST_OWNER)) {
            return null;
        }
        return tag.getUUID(KEY_LAST_OWNER);
    }

    private static void setLastOwner(ServerPlayer player, UUID owner) {
        if (owner == null) {
            clearLastOwner(player);
        } else {
            player.getPersistentData().putUUID(KEY_LAST_OWNER, owner);
        }
    }

    private static void clearLastOwner(ServerPlayer player) {
        player.getPersistentData().remove(KEY_LAST_OWNER);
    }
}
