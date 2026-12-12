package com.besson.dice_game.data;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/**
 * 死亡重生时把「模组的持久数据」搬过去。
 *
 * <p>1.21.1 的 {@code Entity#getPersistentData()} 直接挂在实体的 {@code NeoForgeData} 上，
 * 而 {@code ServerPlayer#restoreFrom} 只搬运旧的 {@code PlayerPersisted} 子标签，
 * 对新版的持久数据不生效 —— 表现就是「死亡后金币回到 6、已装配筹码全没了」。
 * 这里用标准的 {@link PlayerEvent.Clone} 补一次合并。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class PlayerDataKeep {

    private PlayerDataKeep() {
    }

    @SubscribeEvent
    public static void onClone(PlayerEvent.Clone event) {
        if (!event.isWasDeath()) {
            return;
        }
        Player oldPlayer = event.getOriginal();
        Player newPlayer = event.getEntity();
        if (oldPlayer == null || newPlayer == null) {
            return;
        }
        try {
            CompoundTag old = oldPlayer.getPersistentData();
            CompoundTag now = newPlayer.getPersistentData();
            // merge 会用旧值的同名键覆盖新值，正是我们要的「带到新实体」
            now.merge(old);
            // 追击属于死亡前实体生命周期；必须在merge之后剔除复制的来源和暂停状态。
            com.besson.dice_game.combat.chase.PursuitLifecycle.clearCopiedState(newPlayer);
            DiceGameMod.LOGGER.debug("[数据] 死亡重生继承持久数据 {} 个键", old.size());
        } catch (RuntimeException ex) {
            DiceGameMod.LOGGER.error("[数据] 死亡重生继承持久数据失败", ex);
        }
    }
}
