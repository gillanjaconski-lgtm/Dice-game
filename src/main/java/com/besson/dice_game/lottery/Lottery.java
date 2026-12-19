package com.besson.dice_game.lottery;

import com.besson.dice_game.config.Economy;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.net.LotteryOpenPayload;
import com.besson.dice_game.net.NoticePayload;
import com.besson.dice_game.shop.TradeAccess;
import com.besson.dice_game.util.Sessions;

import java.util.UUID;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 抽奖格（原「保障点」，§126 起；§128 改为独立界面）。
 *
 * <p>单抽、十连都逐张发牌，保留 5% 技能卡 + 40 抽大保底 + 每玩家一次性首 10 抽保底与首张自选卡。</p>
 *
 * <p>隐藏机制「贷款」：奖金不足但<b>不是负数</b>时照样可以买，买完余额变负；
 * 余额已经是负数时禁止购买（{@link Coins#canBuy}）。</p>
 */
public final class Lottery {

    /** 会话有效期（与客户端倒计时统一为 75 秒 = 1500 tick） */
    public static final long SESSION_TICKS = 1500L;

    /** ★ 2026-11-18：会话截止改用 getGameTime() 口径（TICK 基） */
    private static final Sessions<UUID, Long> OPEN = Sessions.ofTicks();

    private Lottery() {
    }

    public static int priceOne() {
        Economy.ensureLoaded();
        return Economy.lotteryPriceOne;
    }

    public static int priceTen() {
        Economy.ensureLoaded();
        return Economy.lotteryPriceTen;
    }

    public static boolean isOpen(ServerPlayer player) {
        return OPEN.live(player.getUUID(), player.level().getGameTime()) != null;
    }

    /** 打开抽奖界面 */
    public static void open(ServerPlayer player) {
        if (!TradeAccess.allowed(player)) return;
        long now = player.level().getGameTime();
        OPEN.sweep(now);
        OPEN.put(player.getUUID(), now + SESSION_TICKS);
        sync(player);
    }

    private static void sync(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player,
                new LotteryOpenPayload(Coins.get(player), priceOne(), priceTen()));
    }

    /** 关闭会话 */
    public static void close(ServerPlayer player) {
        OPEN.remove(player.getUUID());
    }

    /** 真正扣钱 + 发卡包 */
    public static boolean buy(ServerPlayer player, int count) {
        if (!TradeAccess.allowed(player)) return false;
        long now = player.level().getGameTime();
        if (OPEN.live(player.getUUID(), now) == null) {
            return false;
        }
        int want = count >= 10 ? 10 : 1;
        int price = want >= 10 ? priceTen() : priceOne();
        if (!Coins.canPay(player, price)) {
            PacketDistributor.sendToPlayer(player,
                    NoticePayload.key("text.dice_game.lottery.1", 0xFFFF5555));
            return false;
        }
        if (!Coins.pay(player, price)) {
            PacketDistributor.sendToPlayer(player,
                    NoticePayload.key("text.dice_game.lottery.1", 0xFFFF5555));
            return false;
        }
        // 卡包物品已删除（m02899）：直接发牌，仍走 Packs 的 5% 技能卡 + 40 抽保底逻辑
        // （连续 39 张没出技能卡 → 第 40 张必出；十连没有额外保底，10 张只是逐张按概率滚）
        ItemStack pack = new ItemStack(net.minecraft.world.item.Items.PAPER);
        Packs.fill(player, pack, want);
        Packs.open(player, pack);
        PacketDistributor.sendToPlayer(player, NoticePayload.key(
                "text.dice_game.lottery.buy", 0xFFD58CFF,
                want, price, Coins.get(player)));
        sync(player);
        return true;
    }
}
