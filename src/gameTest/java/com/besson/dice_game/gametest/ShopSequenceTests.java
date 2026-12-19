package com.besson.dice_game.gametest;

import java.util.List;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ChipItem;
import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.lottery.Lottery;
import com.besson.dice_game.net.ChipShopBuyPayload;
import com.besson.dice_game.net.ChipShopClosePayload;
import com.besson.dice_game.net.ChipShopPayload;
import com.besson.dice_game.net.ChipShopPurchasePayload;
import com.besson.dice_game.net.ChipShopRerollPayload;
import com.besson.dice_game.net.LotteryOpenPayload;
import com.besson.dice_game.net.ShopOpenPayload;
import com.besson.dice_game.shop.ChipShopManager;
import com.besson.dice_game.shop.ShopManager;
import com.besson.dice_game.tile.CrossroadPayload;
import com.besson.dice_game.tile.CrossroadSession;
import com.besson.dice_game.tile.TileApplyQueue;
import com.besson.dice_game.tile.TileEffect;
import com.besson.dice_game.tile.TileResultPayload;
import com.besson.dice_game.util.Sessions;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** 反馈 #1。只推进当前模拟玩家的队列，不改世界时间，不依赖随机掷出指定路径。 */
@GameTestHolder(DiceGameMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShopSequenceTests {
    private static TestPlayer player(GameTestHelper h, String name) {
        var p = new TestPlayer(h, name);
        Coins.set(p, 100, false);
        p.clearPackets();
        return p;
    }

    private static void clear(TestPlayer p) {
        TileApplyQueue.clear(p.getUUID());
        CrossroadSession.clear(p.getUUID());
        Sessions.clearKeyAll(p.getUUID());
    }

    private static long icon(GameTestHelper h, TestPlayer p, int number, TileEffect expected, boolean branch) {
        var step = p.last(TileResultPayload.class);
        h.assertTrue(p.count(TileResultPayload.class) == number && expected.id().equals(step.effects())
                && step.sequential() == branch && (step.stepId() > 0) == branch, "地块图标顺序错误 " + step);
        return step.stepId();
    }

    private static ChipShopPayload pay(GameTestHelper h, TestPlayer p) {
        var quote = p.last(ChipShopPayload.class);
        h.assertTrue(quote.opening() && !quote.bought() && quote.price() > 0, "首次进店应等待付款");
        var payment = new ChipShopPurchasePayload(quote.sessionId(), quote.revision(), quote.price());
        ChipShopManager.purchase(p, payment);
        var paid = p.last(ChipShopPayload.class);
        ChipShopManager.purchase(p, payment);
        h.assertTrue(paid.bought() && !paid.offers().isEmpty() && paid.equals(p.last(ChipShopPayload.class))
                && paid.coins() == 100 - quote.price() && Coins.get(p) == paid.coins(), "应只付款一次并生成货架");
        h.assertTrue(p.getInventory().isEmpty() && ChipLoadout.pointsTotal(p) == quote.pointsTotal(), "未选择就发奖");
        return paid;
    }

    private static ChipShopBuyPayload choice(ChipShopPayload s) {
        String[] offers = s.offers().split("\\|");
        int index = Math.min(1, offers.length - 1);
        return new ChipShopBuyPayload(s.sessionId(), s.revision(), index, offers[index]);
    }

    private static void checkGrant(GameTestHelper h, TestPlayer p, ChipShopPayload s, String id) {
        int chips = p.getInventory().items.stream()
                .mapToInt(stack -> stack.getItem() instanceof ChipItem ? stack.getCount() : 0).sum();
        h.assertTrue(chips == 1 && p.getInventory().countItem(DiceGameMod.CHIPS.get(id).get()) == 1,
                "应交付且仅交付一枚指定筹码");
        h.assertTrue(ChipLoadout.pointsTotal(p) == s.pointsTotal() + 1 && Coins.get(p) == s.coins()
                && !ChipShopManager.hasSession(p), "筹码点、余额或会话结算异常");
    }

    @GameTest(template = "empty")
    public static void shopBranchWaitsForChipChoice(GameTestHelper h) {
        var p = player(h, "BranchChip");
        long now = p.level().getGameTime();
        try {
            CrossroadSession.start(p, List.of(List.of(TileEffect.CHIP, TileEffect.SHOP)));
            CrossroadSession.pick(p, 0);
            long chip = icon(h, p, 1, TileEffect.CHIP, true);
            CrossroadSession.next(p, chip);
            // 玩家在第 95 tick 付款。旧实现会在第 100 tick 因下一格缺少回执强行开卡牌店。
            CrossroadSession.tickSequence(p, now + 95);
            var paid = pay(h, p);
            CrossroadSession.next(p, chip);
            CrossroadSession.tickSequence(p, now + 101);
            CrossroadSession.tickSequence(p, now + 250);
            icon(h, p, 1, TileEffect.CHIP, true);
            h.assertTrue(ChipShopManager.isOpen(p) && CrossroadSession.isWaiting(p)
                    && p.count(ShopOpenPayload.class) == 0 && p.getInventory().isEmpty(), "动画超时顶掉已付货架");
            var chosen = choice(paid);
            ChipShopManager.choose(p, chosen);
            ChipShopManager.choose(p, chosen);
            CrossroadSession.tickSequence(p, now + 251);
            long shop = icon(h, p, 2, TileEffect.SHOP, true);
            CrossroadSession.next(p, chip);
            h.assertFalse(ShopManager.isOpen(p), "旧回执提前触发下一格");
            CrossroadSession.next(p, shop);
            CrossroadSession.next(p, shop);
            CrossroadSession.start(p, List.of(List.of(TileEffect.COIN)));
            CrossroadSession.tickSequence(p, now + 400);
            h.assertTrue(p.count(ShopOpenPayload.class) == 1 && p.count(CrossroadPayload.class) == 1,
                    "卡牌店重复触发或被下一组岔路覆盖");
            ShopManager.close(p);
            CrossroadSession.tickSequence(p, now + 401);
            h.assertTrue(p.count(CrossroadPayload.class) == 2, "关店后未恢复排队的岔路");
            ChipShopManager.tick(p, paid.expiresAt());
            checkGrant(h, p, paid, chosen.chipId());
        } finally {
            clear(p);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void shopMainResumesPaidShelfBeforeNextTile(GameTestHelper h) {
        var p = player(h, "MainChip");
        long now = p.level().getGameTime();
        try {
            TileApplyQueue.queuePending(p, List.of(new TileApplyQueue.Pending(TileEffect.CHIP, true),
                    new TileApplyQueue.Pending(TileEffect.SHOP, true)), true);
            TileApplyQueue.ack(p, -1L);
            TileApplyQueue.tick(p, now);
            icon(h, p, 1, TileEffect.CHIP, false);
            TileApplyQueue.tick(p, now + 21);
            var paid = pay(h, p);
            var oldClose = new ChipShopClosePayload(paid.sessionId());
            ChipShopManager.close(p, oldClose);
            TileApplyQueue.tick(p, now + 22);
            icon(h, p, 1, TileEffect.CHIP, false);
            h.assertTrue(!ChipShopManager.isOpen(p) && ChipShopManager.hasSession(p), "换屏丢失已付交易");
            ChipShopManager.tick(p, now + 23);
            var restored = p.last(ChipShopPayload.class);
            h.assertTrue(restored.opening() && restored.bought() && restored.sessionId() != paid.sessionId()
                    && restored.offers().equals(paid.offers()) && restored.expiresAt() == paid.expiresAt()
                    && restored.coins() == paid.coins(), "未恢复同一货架、原期限和余额");
            ChipShopManager.close(p, oldClose);
            ChipShopManager.choose(p, choice(paid));
            TileApplyQueue.tick(p, now + 150);
            h.assertTrue(ChipShopManager.isOpen(p) && p.getInventory().isEmpty()
                    && p.count(ShopOpenPayload.class) == 0, "旧会话包影响恢复后的货架");
            var chosen = choice(restored);
            ChipShopManager.choose(p, chosen);
            TileApplyQueue.tick(p, now + 151);
            icon(h, p, 2, TileEffect.SHOP, false);
            // 已经发过图标、尚未执行时又有界面打开，也必须复查。
            Lottery.open(p);
            TileApplyQueue.tick(p, now + 200);
            h.assertTrue(TileApplyQueue.hasPending(p) && !ShopManager.isOpen(p), "已播图标的格子覆盖抽奖");
            Lottery.close(p);
            TileApplyQueue.tick(p, now + 201);
            TileApplyQueue.tick(p, now + 300);
            h.assertTrue(!TileApplyQueue.hasPending(p) && p.count(ShopOpenPayload.class) == 1
                    && p.count(TileResultPayload.class) == 2, "主线漏发、重播或重复开店");
            h.assertTrue(p.getInventory().items.stream().mapToInt(stack -> stack.getCount()).sum() == 2,
                    "主线应只额外送一张随机效果牌");
            checkGrant(h, p, paid, chosen.chipId());
        } finally {
            clear(p);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void shopBranchLotteryTimeoutAndUnpaidLeave(GameTestHelper h) {
        var p = player(h, "BranchLottery");
        long now = p.level().getGameTime();
        try {
            CrossroadSession.start(p, List.of(List.of(TileEffect.LOTTERY, TileEffect.CHIP, TileEffect.SHOP)));
            CrossroadSession.pick(p, 0);
            long lottery = icon(h, p, 1, TileEffect.LOTTERY, true);
            CrossroadSession.tickSequence(p, now + 100); // 丢回执，仍应打开抽奖
            CrossroadSession.next(p, lottery);
            CrossroadSession.tickSequence(p, now + 250);
            h.assertTrue(Lottery.isOpen(p) && p.count(LotteryOpenPayload.class) == 1
                    && !ChipShopManager.isOpen(p), "抽奖超时推进错误");
            Lottery.close(p);
            CrossroadSession.tickSequence(p, now + 251);
            long chip = icon(h, p, 2, TileEffect.CHIP, true);
            Lottery.open(p); // 另一交互在动画中途出现，回执和超时都不得覆盖它
            CrossroadSession.next(p, chip);
            CrossroadSession.tickSequence(p, now + 400);
            h.assertFalse(ChipShopManager.isOpen(p), "回执绕过交互占用");
            Lottery.close(p);
            CrossroadSession.tickSequence(p, now + 401);
            var quote = p.last(ChipShopPayload.class);
            ChipShopManager.close(p, new ChipShopClosePayload(quote.sessionId()));
            ChipShopManager.purchase(p, new ChipShopPurchasePayload(quote.sessionId(), quote.revision(), quote.price()));
            CrossroadSession.tickSequence(p, now + 402);
            long shop = icon(h, p, 3, TileEffect.SHOP, true);
            CrossroadSession.next(p, shop);
            ShopManager.close(p);
            CrossroadSession.tickSequence(p, now + 403);
            ChipShopManager.tick(p, quote.expiresAt());
            h.assertTrue(!CrossroadSession.isWaiting(p) && p.count(ShopOpenPayload.class) == 1
                    && Coins.get(p) == 100 && p.getInventory().isEmpty()
                    && ChipLoadout.pointsTotal(p) == quote.pointsTotal(), "未付离开不应结算或卡住后续格子");
        } finally {
            clear(p);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void shopPaidExpiryOrLogoutSettlesLatestOnce(GameTestHelper h) {
        for (boolean logout : new boolean[] {false, true}) {
            var p = player(h, logout ? "ChipLogout" : "ChipExpiry");
            try {
                ChipShopManager.open(p);
                var paid = pay(h, p);
                ChipShopManager.reroll(p, new ChipShopRerollPayload(paid.sessionId(), paid.revision(), paid.rerollCost()));
                var last = p.last(ChipShopPayload.class);
                h.assertTrue(last.revision() > paid.revision() && last.coins() == paid.coins() - paid.rerollCost(),
                        "刷新未按报价更新");
                ChipShopManager.tick(p, last.expiresAt() - 1);
                h.assertTrue(p.getInventory().isEmpty(), "领取期限内自动代选");
                if (logout) {
                    Sessions.clearKeyAll(p.getUUID()); // 下线统一清表可能先于商店监听器
                    ChipShopManager.close(p);
                }
                p.spectator(true);
                ChipShopManager.tick(p, last.expiresAt());
                h.assertTrue(p.getInventory().isEmpty(), "旁观期间应暂缓交付");
                p.spectator(false);
                ChipShopManager.tick(p, last.expiresAt() + 1);
                ChipShopManager.choose(p, choice(last));
                ChipShopManager.close(p, new ChipShopClosePayload(last.sessionId()));
                ChipShopManager.tick(p, last.expiresAt() + 2);
                checkGrant(h, p, last, last.offers().split("\\|")[0]);
            } finally {
                clear(p);
            }
        }
        h.succeed();
    }
}
