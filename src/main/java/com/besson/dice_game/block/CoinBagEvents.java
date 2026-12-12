package com.besson.dice_game.block;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.net.ModPayloads;
import com.besson.dice_game.util.Notify;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

/**
 * 小钱袋按维度坐标注册表与骰点产出结算，同时在登出/停服时清理城镇设施会话状态。
 *
 * <p>零 tick 扫描：仅由 {@link CoinBagBlockEntity#onLoad()} / {@link CoinBagBlockEntity#setRemoved()}
 * 维护已加载坐标集合，玩家每次骰点结算时遍历本维度已加载且距玩家 6 格内的小钱袋（不限归属），
 * 直接通过 {@link Coins#add} 发放金币（不吃赏金加成）并累积成长经验。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class CoinBagEvents {

    /** 小钱袋生效半径（格）与距离平方阈值 */
    public static final double TRIGGER_RADIUS = 6.0;
    public static final double TRIGGER_RADIUS_SQ = TRIGGER_RADIUS * TRIGGER_RADIUS;

    private static final Map<ResourceKey<Level>, Set<BlockPos>> LOADED_BAGS = new ConcurrentHashMap<>();

    private CoinBagEvents() {
    }

    /** 登记一个已加载的小钱袋位置（由 {@link CoinBagBlockEntity#onLoad()} 调用）。 */
    public static void register(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) {
            return;
        }
        LOADED_BAGS.computeIfAbsent(level.dimension(), k -> ConcurrentHashMap.newKeySet())
                .add(pos.immutable());
    }

    /** 注销一个小钱袋位置（由 {@link CoinBagBlockEntity#setRemoved()} / 区块卸载调用）。 */
    public static void unregister(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) {
            return;
        }
        ResourceKey<Level> dim = level.dimension();
        Set<BlockPos> set = LOADED_BAGS.get(dim);
        if (set != null) {
            set.remove(pos);
            if (set.isEmpty()) {
                LOADED_BAGS.remove(dim, set);
            }
        }
    }

    /**
     * 玩家完成一次地块骰结算后调用：触发当前维度距玩家 6 格内全部已加载小钱袋产币与经验成长（不限归属）。
     */
    public static void onPlayerDiceRoll(ServerPlayer player) {
        if (player == null || player.isRemoved() || !player.isAlive()) {
            return;
        }
        ServerLevel level = player.serverLevel();
        Set<BlockPos> registered = LOADED_BAGS.get(level.dimension());
        if (registered == null || registered.isEmpty()) {
            return;
        }

        Vec3 playerPos = player.position();
        int totalCoins = 0;
        int upgradedLevel = 0;
        int upgradedCoins = 0;
        List<BlockPos> stale = null;

        for (BlockPos pos : registered) {
            if (!level.isLoaded(pos)) {
                continue;
            }
            if (!(level.getBlockEntity(pos) instanceof CoinBagBlockEntity be) || be.isRemoved()) {
                if (stale == null) {
                    stale = new ArrayList<>();
                }
                stale.add(pos);
                continue;
            }
            if (pos.getCenter().distanceToSqr(playerPos) > TRIGGER_RADIUS_SQ) {
                continue;
            }
            totalCoins += be.coinsPerRoll();
            if (be.gainDiceRollExp()) {
                if (be.getBagLevel() > upgradedLevel) {
                    upgradedLevel = be.getBagLevel();
                    upgradedCoins = be.coinsPerRoll();
                }
            }
        }

        if (stale != null) {
            registered.removeAll(stale);
            if (registered.isEmpty()) {
                LOADED_BAGS.remove(level.dimension(), registered);
            }
        }

        if (totalCoins > 0) {
            // 直接走 Coins.add：正常触发金币 HUD 弹窗与音效，不吃赏金倍率
            Coins.add(player, totalCoins);
        }
        if (upgradedLevel > 0) {
            Notify.to(player, "notice.dice_game.coin_bag.level_up", 0xFFFFD84A, upgradedLevel, upgradedCoins);
        }
    }

    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            ModPayloads.clearWorkshopMode(sp.getUUID());
        }
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel sl) {
            LOADED_BAGS.remove(sl.dimension());
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        LOADED_BAGS.clear();
        ModPayloads.clearAllWorkshopModes();
    }
}
