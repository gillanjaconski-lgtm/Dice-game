package com.besson.dice_game.data;

import com.besson.dice_game.DiceGameMod;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ResolvableProfile;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/**
 * 首次真实死亡重生时发放绑定死亡玩家头像的头骰。
 *
 * <p>状态保存在玩家持久数据中。LivingDeathEvent 只负责记录真实死亡，
 * Clone 只在死亡克隆时复制这两个键，RespawnEvent 完成交付。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class HeadDiceReward {

    public static final String KEY_PENDING = "dice_game_head_dice_reward_pending";
    public static final String KEY_REWARDED = "dice_game_head_dice_rewarded";

    // 常规克隆（包括末地返回）也会保留该子标签里的终身领取记录。
    private static final String PLAYER_PERSISTED = "PlayerPersisted";

    private HeadDiceReward() {
    }

    /** 只记录未取消的服务端玩家死亡。图腾等取消死亡的路径不会进入 pending。 */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (event.isCanceled() || !(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }

        var server = player.getServer();
        if (server == null || hasReward(player.getPersistentData())) {
            return;
        }
        // 等死亡事件的所有监听器返回，再确认同优先级的取消或复活结果。
        server.tell(new TickTask(server.getTickCount(), () -> {
            var data = player.getPersistentData();
            if (!event.isCanceled() && player.isDeadOrDying() && !hasReward(data)) {
                data.putBoolean(KEY_PENDING, true);
            }
        }));
    }

    /** PlayerDataKeep 会合并整棵持久数据，本类仍只在死亡克隆时明确继承奖励状态。 */
    @SubscribeEvent
    public static void onClone(PlayerEvent.Clone event) {
        if (!event.isWasDeath()
                || !(event.getOriginal() instanceof ServerPlayer original)
                || !(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }

        var oldData = original.getPersistentData();
        var newData = player.getPersistentData();
        if (oldData.getBoolean(KEY_PENDING)) {
            newData.putBoolean(KEY_PENDING, true);
        }
        if (hasReward(oldData)) {
            markRewarded(newData);
        }
    }

    /** 死亡后的首次普通重生交付一枚头骰，末地返回不触发。 */
    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.isEndConquered() || !(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }

        var data = player.getPersistentData();
        if (!data.getBoolean(KEY_PENDING) || hasReward(data)) {
            return;
        }

        ItemStack reward = createReward(player);
        if (!deliver(player, reward)) {
            DiceGameMod.LOGGER.warn("头骰奖励掉落未能加入世界，保留玩家 {} 的待领取标记", player.getUUID());
            return;
        }

        markRewarded(data);
        data.remove(KEY_PENDING);
    }

    @SubscribeEvent
    public static void onPickup(ItemEntityPickupEvent.Pre event) {
        if (event.getPlayer() instanceof ServerPlayer player
                && player.getAbilities().instabuild
                && event.getItemEntity().getItem().is(DiceGameMod.HEAD_DICE.get())
                && player.getInventory().getFreeSlot() < 0) {
            // 创造模式的拾取也会走 Inventory.add，满包时保留地上的头骰。
            event.setCanPickup(TriState.FALSE);
        }
    }

    private static boolean hasReward(CompoundTag data) {
        return data.getCompound(PLAYER_PERSISTED).getBoolean(KEY_REWARDED);
    }

    private static void markRewarded(CompoundTag data) {
        CompoundTag persisted = data.getCompound(PLAYER_PERSISTED);
        persisted.putBoolean(KEY_REWARDED, true);
        data.put(PLAYER_PERSISTED, persisted);
    }

    private static ItemStack createReward(ServerPlayer player) {
        ItemStack stack = new ItemStack(DiceGameMod.HEAD_DICE.get(), 1);
        stack.set(DataComponents.PROFILE, new ResolvableProfile(player.getGameProfile()));
        return stack;
    }

    private static boolean deliver(ServerPlayer player, ItemStack reward) {
        var inventory = player.getInventory();
        int slot = inventory.getFreeSlot();
        if (slot >= 0) {
            // 奖励只有一枚。直接写入空格可避免创造模式满包时 Inventory.add 清空传入栈。
            inventory.setItem(slot, reward);
            inventory.setChanged();
            return true;
        }

        ItemEntity dropped = new ItemEntity(player.serverLevel(), player.getX(),
                player.getY() + 0.25D, player.getZ(), reward);
        dropped.setPickUpDelay(0);
        dropped.setTarget(player.getUUID());
        return player.serverLevel().addFreshEntity(dropped) && !dropped.isRemoved() && !dropped.getItem().isEmpty();
    }
}
