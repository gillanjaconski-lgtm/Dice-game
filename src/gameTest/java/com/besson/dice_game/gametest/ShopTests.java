package com.besson.dice_game.gametest;

import java.util.List;
import java.util.UUID;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.chip.ChipTransfer;
import com.besson.dice_game.data.BountyFormula;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.data.RoleEquip;
import com.besson.dice_game.item.BankCardItem;
import com.besson.dice_game.net.ChipStatePayload;
import com.besson.dice_game.net.ShopOpenPayload;
import com.besson.dice_game.net.TransferInfoPayload;
import com.besson.dice_game.shop.ShopManager;
import com.besson.dice_game.tile.TileEffects;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(DiceGameMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShopTests {
    private static ShopOpenPayload open(GameTestHelper h, TestPlayer p) {
        p.clearPackets();
        ShopManager.open(p);
        h.assertTrue(ShopManager.isOpen(p) && p.count(ShopOpenPayload.class) == 1, "应下发一次开店报价");
        var s = p.last(ShopOpenPayload.class);
        h.assertTrue(!s.quotes().isEmpty() && !s.quotes().getFirst().sold(), "应有可售商品");
        h.assertTrue(s.coins() == Coins.get(p), "开店余额应与钱包一致");
        return s;
    }

    @GameTest(template = "empty")
    public static void shopBuyQuotedSlotOnce(GameTestHelper h) {
        var p = new TestPlayer(h, "ShopBuyer");
        Coins.set(p, 100, false);
        try {
            var s = open(h, p);
            var q = s.quotes().getFirst();
            boolean blank = "dice_game:blank_card".equals(q.id());
            var item = blank ? DiceGameMod.BLANK_CARD : DiceGameMod.cardItem(q.id());
            h.assertTrue(item != null && q.count() == (blank ? 3 : 1), "报价异常 " + q);
            h.assertTrue(q.price() > 0 && s.coins() == 100 && p.getInventory().isEmpty(), "购买前状态异常");
            ShopManager.buy(p, s.sessionId(), 0);
            var after = p.last(ShopOpenPayload.class);
            h.assertTrue(s.sessionId().equals(after.sessionId()) && after.quotes().getFirst().sold(), "购买槽应售罄");
            int left = s.coins() - q.price();
            h.assertTrue(Coins.get(p) == left && after.coins() == left, "应按整槽报价扣款并同步");
            h.assertTrue(p.getInventory().countItem(item.get()) == q.count(), "背包交付异常 " + q);
            ShopManager.buy(p, s.sessionId(), 0);
            h.assertTrue(Coins.get(p) == left && p.getInventory().countItem(item.get()) == q.count(), "售罄槽重复结算");
        } finally {
            ShopManager.close(p);
        }
        h.succeed();
    }

    private static TestPlayer bankPlayer(GameTestHelper h, String name) {
        var p = new TestPlayer(h, name);
        Coins.set(p, 100, false);
        ChipLoadout.setEquippedIds(p, List.of(ChipTransfer.CHIP_BANK_CARD));
        h.assertTrue(ChipTransfer.hasBankCard(p) && ChipTransfer.isValidTransferAmount(p, 20), "应可存 20");
        return p;
    }

    private static void deposits(GameTestHelper h, TestPlayer p, int count) {
        int balance = 100 - 20 * count;
        h.assertTrue(Coins.get(p) == balance && p.last(ShopOpenPayload.class).coins() == balance
                && p.last(ChipStatePayload.class).coins() == balance, "各处余额应为 " + balance);
        var inv = p.getInventory();
        h.assertTrue(inv.countItem(DiceGameMod.BANK_CARD.get()) == count, "银行卡张数应为 " + count);
        for (var stack : inv.items) {
            if (stack.is(DiceGameMod.BANK_CARD.get())) {
                h.assertTrue(BankCardItem.getStoredCoins(stack) == 20, "每张银行卡应存入 20");
            }
        }
    }

    @GameTest(template = "empty")
    public static void shopStoreOncePerVisit(GameTestHelper h) {
        var p = bankPlayer(h, "ShopBank");
        try {
            open(h, p);
            deposits(h, p, 0);
            ShopManager.storeToBankCard(p, 20);
            deposits(h, p, 1);
            h.assertTrue(ChipTransfer.isValidTransferAmount(p, 20), "第二次金额仍应符合额度规则");
            ShopManager.storeToBankCard(p, 20);
            deposits(h, p, 1);
            ShopManager.close(p);
            open(h, p);
            ShopManager.storeToBankCard(p, 20);
            deposits(h, p, 2);
        } finally {
            ShopManager.close(p);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void shopStateChanges(GameTestHelper h) {
        for (boolean spectator : new boolean[] {true, false}) {
            var p = bankPlayer(h, spectator ? "ShopViewer" : "ShopDead");
            try {
                var s = open(h, p);
                if (spectator) p.spectator(true);
                else p.setHealth(0);
                h.assertTrue(p.isSpectator() == spectator && p.isAlive() == spectator, "玩家状态未生效");
                ShopManager.buy(p, s.sessionId(), 0);
                ShopManager.storeToBankCard(p, 20);
                h.assertTrue(Coins.get(p) == 100 && p.getInventory().isEmpty(), "不应结算购买或存币");
                ShopManager.close(p);
                p.clearPackets();
                ShopManager.open(p);
                h.assertTrue(!ShopManager.isOpen(p) && p.count(ShopOpenPayload.class) == 0, "不能新开商店");
            } finally {
                ShopManager.close(p);
            }
        }
        h.succeed();
    }

    private static TestPlayer role(GameTestHelper h, String name, int role) {
        var p = new TestPlayer(h, name);
        TileEffects.give(p, RoleEquip.cardOf(role));
        h.assertTrue(RoleEquip.equipByIndex(p, role) && RoleEquip.equipped(p) == role, "装备失败 " + role);
        Coins.set(p, 100, false);
        return p;
    }

    private static void query(GameTestHelper h, TestPlayer p, boolean merchant) {
        p.clearPackets();
        for (int i = 0; i < 4; i++) ShopManager.sendTransferInfo(p);
        h.assertTrue(p.count(TransferInfoPayload.class) == 1 && p.count(ChipStatePayload.class) == 1,
                "连续查询只应回一次金币表和自身状态");
        h.assertTrue(p.last(ChipStatePayload.class).coins() == Coins.get(p), "自身余额同步错误");
        boolean empty = !merchant || p.server.getPlayerList().getPlayers().isEmpty();
        h.assertTrue(p.last(TransferInfoPayload.class).lines().isEmpty() == empty, "金币表与角色或在线人数不符");
    }

    @GameTest(template = "empty")
    public static void shopOrdinaryTransferInfo(GameTestHelper h) {
        var p = role(h, "ShopRegular", 2);
        try {
            p.clearPackets();
            ShopManager.sendTransferInfo(p);
            h.assertTrue(p.count(TransferInfoPayload.class) == 0 && p.count(ChipStatePayload.class) == 0, "未进店不回包");
            h.assertTrue(open(h, p).coins() == 100, "普通角色不应有进店奖励");
            query(h, p, false);
        } finally {
            ShopManager.close(p);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void shopMerchantTransferInfoPerVisit(GameTestHelper h) {
        var p = role(h, "ShopMerchant", ShopManager.MERCHANT_ROLE_INDEX);
        int bonus = BountyFormula.apply(p, ShopManager.LANDLADY_ENTRY_COINS);
        var first = open(h, p);
        h.assertTrue(first.coins() == 100 + bonus, "商人进店奖励应在首次报价前到账");
        query(h, p, true);
        h.runAfterDelay(40L, () -> {
            try {
                h.assertTrue(ShopManager.isOpen(p), "原商店仍应有效");
                ShopManager.sendTransferInfo(p);
                h.assertTrue(p.count(TransferInfoPayload.class) == 1 && p.count(ChipStatePayload.class) == 1,
                        "同会话等待后仍不应重复回包");
                ShopManager.close(p);
                var next = open(h, p);
                h.assertFalse(next.sessionId().equals(first.sessionId()), "重进应更换会话");
                h.assertTrue(next.coins() == 100 + 2 * bonus, "重进应再次获得奖励");
                query(h, p, true);
            } finally {
                ShopManager.close(p);
            }
            h.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void shopTransferOnce(GameTestHelper h) {
        var server = h.getLevel().getServer();
        var profile = new GameProfile(UUID.randomUUID(), "ShopRecipient");
        var cookie = CommonListenerCookie.createInitial(profile, false);
        var recipient = new ServerPlayer(server, h.getLevel(), profile, cookie.clientInformation());
        var p = role(h, "MerchantSender", ShopManager.MERCHANT_ROLE_INDEX);
        String name = profile.getName();
        // 原版模拟玩家未注册模组频道，需在登录触发筹码同步之前初始化。
        var connection = new Connection(PacketFlow.SERVERBOUND);
        var channel = new EmbeddedChannel(connection);
        try {
            NetworkRegistry.configureMockConnection(connection);
            server.getPlayerList().placeNewPlayer(connection, recipient, cookie);
            Coins.set(recipient, 25, false);
            int start = open(h, p).coins();
            query(h, p, true);
            h.assertTrue(p.last(TransferInfoPayload.class).lines().contains(name + ":25"), "商人查到的初始余额不符");
            p.spectator(true);
            ShopManager.transfer(p, name, 5);
            h.assertTrue(Coins.get(p) == start && Coins.get(recipient) == 25, "旁观状态转账不应成交");
            p.spectator(false);
            ShopManager.transfer(p, name, 5);
            ShopManager.transfer(p, name, 5);
            h.assertTrue(Coins.get(p) == start - 5 && Coins.get(recipient) == 30, "一次进店只能转账一次");
            h.assertTrue(p.last(ChipStatePayload.class).coins() == start - 5, "付款端未收到转账后余额");
            ShopManager.close(p);
            open(h, p);
            query(h, p, true);
            h.assertTrue(p.last(TransferInfoPayload.class).lines().contains(name + ":30"), "重进后收款人余额不符");
        } finally {
            ShopManager.close(p);
            if (server.getPlayerList().getPlayer(profile.getId()) == recipient) server.getPlayerList().remove(recipient);
            channel.finishAndReleaseAll();
        }
        h.succeed();
    }
}
