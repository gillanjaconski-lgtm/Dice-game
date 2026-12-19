package com.besson.dice_game.dice;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.CardItem;
import com.besson.dice_game.card.EffectCards;
import com.besson.dice_game.util.GameClock;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/**
 * 原版 ItemCooldowns 只活到玩家实体被替换。按玩家保存实际到期游戏刻，单人关档暂停，
 * 多人离线期间随主世界走。恢复时 ServerItemCooldowns.addCooldown 会同时单播原版冷却包。
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class SharedItemCooldowns {
    private static final String DICE = "dice_game_dice_cd_until";
    private static final String CARDS = "dice_game_effect_cards_cd_until";
    // 沿用旧存档按完整卡牌 id 保存的「使用次数无限」独立冷却。
    private static final String INFINITE_PREFIX = "dice_game_inf_card_cd_";

    private SharedItemCooldowns() {
    }

    private static int remaining(ServerPlayer player, String key) {
        var data = player.getPersistentData();
        long until = data.getLong(key);
        if (until == 0L) return 0;
        long now = GameClock.now();
        if (until <= now) {
            data.remove(key);
            return 0;
        }
        return (int) Math.min(Integer.MAX_VALUE, until - now);
    }

    static void startDice(ServerPlayer player, int ticks) {
        if (ticks <= 0) {
            player.getPersistentData().remove(DICE);
            return;
        }
        player.getPersistentData().putLong(DICE, GameClock.now() + ticks);
        applyDice(player, ticks);
    }

    static boolean restoreDice(ServerPlayer player) {
        int ticks = remaining(player, DICE);
        if (ticks <= 0) return false;
        applyDice(player, ticks);
        return true;
    }

    private static void applyDice(ServerPlayer player, int ticks) {
        // 普通骰、头骰和附属骰共用，即使当下不在背包里也要同步。
        for (Item item : BuiltInRegistries.ITEM) {
            if (item instanceof DiceItem) player.getCooldowns().addCooldown(item, ticks);
        }
    }

    public static void startCards(ServerPlayer player, int ticks, String infiniteCardId) {
        long now = GameClock.now();
        player.getPersistentData().putLong(CARDS, now + ticks);
        if (!infiniteCardId.isEmpty()) {
            player.getPersistentData().putLong(INFINITE_PREFIX + infiniteCardId,
                    now + EffectCards.INFINITE_USE_COOLDOWN_TICKS);
        }
        applyCards(player, ticks, false);
    }

    public static void clearCards(ServerPlayer player) {
        player.getPersistentData().remove(CARDS);
        applyCards(player, 0, true);
    }

    public static int infiniteTicks(ServerPlayer player, Item item) {
        return item instanceof CardItem card ? remaining(player, INFINITE_PREFIX + card.def().id()) : 0;
    }

    private static void applyCards(ServerPlayer player, int sharedTicks, boolean clear) {
        for (Item item : EffectCards.cardItems()) {
            int ticks = Math.max(sharedTicks, infiniteTicks(player, item));
            if (ticks > 0) {
                player.getCooldowns().addCooldown(item, ticks);
            } else if (clear) {
                // 只有显式重置可以移除原版冷却，登录或换维没有存档记录时不动其他来源。
                player.getCooldowns().removeCooldown(item);
            }
        }
    }

    /** 直接使用和选目标确认都要校验，原版临时表缺失时仍以玩家存档为准。 */
    public static boolean isCardCooling(ServerPlayer player, Item item) {
        if (player == null || item == null) return false;
        if (player.getCooldowns().isOnCooldown(item)) return true;
        int ticks = Math.max(remaining(player, CARDS), infiniteTicks(player, item));
        if (ticks <= 0) return false;
        player.getCooldowns().addCooldown(item, ticks);
        return true;
    }

    private static void restore(Player player) {
        if (player instanceof ServerPlayer sp) {
            restoreDice(sp);
            applyCards(sp, remaining(sp, CARDS), false);
        }
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        restore(event.getEntity());
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        restore(event.getEntity());
    }

    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        // 服务端通常沿用原玩家，但客户端刚换了 LocalPlayer，仍需重发剩余时间。
        restore(event.getEntity());
    }

    @SubscribeEvent
    public static void onClone(PlayerEvent.Clone event) {
        // 死亡由 PlayerDataKeep 继承。末地返回也会换实体，只搬这里负责的三个键族。
        if (event.isWasDeath() || !(event.getEntity() instanceof ServerPlayer player)) return;
        var old = event.getOriginal().getPersistentData();
        for (String key : old.getAllKeys()) {
            if (key.equals(DICE) || key.equals(CARDS) || key.startsWith(INFINITE_PREFIX)) {
                player.getPersistentData().putLong(key, old.getLong(key));
            }
        }
    }
}
