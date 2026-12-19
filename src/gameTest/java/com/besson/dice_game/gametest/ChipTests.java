package com.besson.dice_game.gametest;

import java.util.Arrays;
import java.util.List;
import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ChipItem;
import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.net.ChipShopBuyPayload;
import com.besson.dice_game.net.ChipShopClosePayload;
import com.besson.dice_game.net.ChipShopPayload;
import com.besson.dice_game.net.ChipShopPurchasePayload;
import com.besson.dice_game.net.ChipShopRerollPayload;
import com.besson.dice_game.net.CoinStatePayload;
import com.besson.dice_game.net.ShopClosedPayload;
import com.besson.dice_game.shop.ChipShopManager;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(DiceGameMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ChipTests {
    @GameTest(template = "empty")
    public static void chipPurchaseChargesOnce(GameTestHelper h) {
        var p = new TestPlayer(h, "ChipPay");
        try {
            var quote = open(h, p);
            var paid = pay(h, p, quote);
            ChipShopManager.purchase(p, payment(quote));
            h.assertTrue(p.last(ChipShopPayload.class).equals(paid), "连点付款改变货架");
            h.assertTrue(Coins.get(p) == paid.coins() && p.count(CoinStatePayload.class) == 1, "重复扣款");
            h.assertTrue(p.getInventory().isEmpty() && ChipLoadout.pointsTotal(p) == quote.pointsTotal(), "未选择就发奖");
        } finally {
            ChipShopManager.close(p);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void chipRerollAndChooseOnce(GameTestHelper h) {
        var p = new TestPlayer(h, "ChipReroll");
        try {
            var paid = pay(h, p, open(h, p));
            var click = reroll(paid);
            ChipShopManager.reroll(p, click);
            var next = p.last(ChipShopPayload.class);
            h.assertTrue(next.bought() && next.revision() > paid.revision()
                    && next.sessionId() == paid.sessionId() && !next.offers().isEmpty(), "刷新未更新货架");
            boolean free = paid.freeLeft() > 0;
            h.assertTrue(next.rerolls() == paid.rerolls() + (free ? 0 : 1)
                    && next.freeLeft() == paid.freeLeft() - (free ? 1 : 0), "刷新次数异常");
            h.assertTrue(next.coins() == paid.coins() - paid.rerollCost() && Coins.get(p) == next.coins(), "刷新报价不符");
            ChipShopManager.reroll(p, click);
            h.assertTrue(p.last(ChipShopPayload.class).equals(next) && Coins.get(p) == next.coins(), "重复刷新多扣或换货");
            claim(h, p, next);
            claim(h, p, next);
        } finally {
            ChipShopManager.close(p);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void chipReopenKeepsPaidShelf(GameTestHelper h) {
        var p = new TestPlayer(h, "ChipReopen");
        var paid = pay(h, p, open(h, p));
        long remaining = paid.expiresAt() - h.getLevel().getGameTime();
        h.assertTrue(remaining == ChipShopManager.SESSION_TICKS, "初始领取期限异常");
        ChipShopManager.close(p, new ChipShopClosePayload(paid.sessionId()));
        h.assertFalse(ChipShopManager.isOpen(p), "换屏后仍占用队列");
        p.clearPackets();
        h.runAfterDelay(5L, () -> {
            try {
                ChipShopManager.open(p);
                var s = p.last(ChipShopPayload.class);
                long left = s.expiresAt() - h.getLevel().getGameTime();
                h.assertTrue(s.opening() && s.bought() && ChipShopManager.isOpen(p), "未恢复已付款界面");
                h.assertTrue(s.offers().equals(paid.offers()) && s.rerolls() == paid.rerolls()
                        && s.freeLeft() == paid.freeLeft(), "货架或刷新进度丢失");
                h.assertTrue(s.expiresAt() == paid.expiresAt() && left > 0 && left < remaining, "重开改变领取期限");
                h.assertTrue(s.coins() == paid.coins() && Coins.get(p) == paid.coins(), "重开重复扣款");
                claim(h, p, s);
            } finally {
                ChipShopManager.close(p);
            }
            h.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void chipSpectatorCannotTrade(GameTestHelper h) {
        blocked(h, false, false);
        blocked(h, false, true);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void chipDeadCannotTrade(GameTestHelper h) {
        blocked(h, true, false);
        blocked(h, true, true);
        h.succeed();
    }

    private static void blocked(GameTestHelper h, boolean dead, boolean paid) {
        var p = new TestPlayer(h, (dead ? "ChipDead" : "ChipSpec") + (paid ? "Pick" : "Pay"));
        try {
            var quote = open(h, p);
            var s = paid ? pay(h, p, quote) : quote;
            p.clearPackets();
            if (dead) p.setHealth(0.0F);
            else p.spectator(true);
            h.assertTrue(dead ? !p.isAlive() : p.isSpectator(), "状态切换失败");
            if (paid) {
                ChipShopManager.reroll(p, reroll(s));
                h.assertTrue(p.last(ChipShopPayload.class).equals(s), "失去交易资格后仍刷新");
                p.clearPackets();
                ChipShopManager.choose(p, selection(s));
                h.assertTrue(p.last(ChipShopPayload.class).equals(s), "已付款货架被消耗");
            } else {
                ChipShopManager.purchase(p, payment(s));
                h.assertTrue(!ChipShopManager.isOpen(p)
                        && p.last(ShopClosedPayload.class).sessionId() == s.sessionId(), "未付款商店未关闭");
            }
            h.assertTrue(Coins.get(p) == s.coins() && p.count(CoinStatePayload.class) == 0, "失去资格仍扣款");
            h.assertTrue(p.getInventory().isEmpty() && ChipLoadout.pointsTotal(p) == s.pointsTotal(), "失去资格仍发奖");
        } finally {
            ChipShopManager.close(p);
        }
    }

    private static ChipShopPayload open(GameTestHelper h, TestPlayer p) {
        Coins.set(p, 100, false);
        p.clearPackets();
        ChipShopManager.open(p);
        var q = p.last(ChipShopPayload.class);
        h.assertTrue(q.opening() && !q.bought() && q.offers().isEmpty() && ChipShopManager.isOpen(p), "首次进店货架不为空");
        h.assertTrue(q.price() > 0 && q.price() == ChipShopManager.price(p) && q.coins() == 100, "进店报价或余额异常");
        return q;
    }

    private static ChipShopPurchasePayload payment(ChipShopPayload s) {
        return new ChipShopPurchasePayload(s.sessionId(), s.revision(), s.price());
    }

    private static ChipShopPayload pay(GameTestHelper h, TestPlayer p, ChipShopPayload q) {
        ChipShopManager.purchase(p, payment(q));
        var s = p.last(ChipShopPayload.class);
        h.assertTrue(s.bought() && !s.opening() && !s.offers().isEmpty()
                && s.sessionId() == q.sessionId() && s.revision() > q.revision(), "付款未上架");
        h.assertTrue(s.coins() == q.coins() - q.price() && Coins.get(p) == s.coins()
                && p.count(CoinStatePayload.class) == 1
                && p.last(CoinStatePayload.class).delta() == -q.price(), "付款扣费异常");
        return s;
    }

    private static ChipShopRerollPayload reroll(ChipShopPayload s) {
        return new ChipShopRerollPayload(s.sessionId(), s.revision(), s.rerollCost());
    }

    private static ChipShopBuyPayload selection(ChipShopPayload s) {
        List<String> ids = Arrays.asList(s.offers().split("\\|", -1));
        int index = Math.min(1, ids.size() - 1);
        return new ChipShopBuyPayload(s.sessionId(), s.revision(), index, ids.get(index));
    }

    private static void claim(GameTestHelper h, TestPlayer p, ChipShopPayload s) {
        var choice = selection(s);
        ChipShopManager.choose(p, choice);
        var inv = p.getInventory();
        h.assertTrue(inv.items.stream().mapToInt(stack -> stack.getItem() instanceof ChipItem ? stack.getCount() : 0).sum() == 1
                && inv.countItem(DiceGameMod.CHIPS.get(choice.chipId()).get()) == 1, "领取物品或数量不符");
        h.assertTrue(ChipLoadout.pointsTotal(p) == s.pointsTotal() + 1 && Coins.get(p) == s.coins(), "点数或余额异常");
        h.assertTrue(!ChipShopManager.isOpen(p) && p.last(ShopClosedPayload.class).sessionId() == s.sessionId(), "领取后未关店");
    }
}
