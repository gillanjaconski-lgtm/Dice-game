package com.besson.dice_game.gametest;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.duel.DuelTag;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.lottery.Lottery;
import com.besson.dice_game.lottery.Packs;
import com.besson.dice_game.net.LotteryOpenPayload;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(DiceGameMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class LotteryTests {
    @GameTest(template = "empty")
    public static void lotteryFirstTenAndReload(GameTestHelper h) {
        var player = new TestPlayer(h, "FirstTen");
        Coins.set(player, 500, false);
        Lottery.open(player);
        var offer = player.last(LotteryOpenPayload.class);
        h.assertTrue(Lottery.buy(player, 10), "十连未成交");
        int balance = 500 - offer.priceTen();
        h.assertTrue(Coins.get(player) == balance && player.last(LotteryOpenPayload.class).coins() == balance,
                "十连实际扣款或同步余额错误");
        h.assertTrue(player.getInventory().items.stream().mapToInt(ItemStack::getCount).sum() == 10,
                "十连应只交付十张卡（不再额外送阴影之核）");
        h.assertTrue(player.getInventory().countItem(DiceGameMod.ROLE_SELECT_CARD.get()) == 1,
                "首十抽应恰好有一张自选卡");
        Lottery.close(player);
        int pity = Packs.pity(player);
        CompoundTag saved = player.saveWithoutId(new CompoundTag());
        var restored = new TestPlayer(h, "FirstTen");
        restored.load(saved);
        h.assertTrue(Packs.draws(restored) == 10 && Packs.pity(restored) == pity
                && Packs.firstPityDone(restored) && Packs.selectCardDone(restored), "读取存档后保底记录不符");
        h.assertTrue(Coins.get(restored) == balance && restored.getInventory().countItem(DiceGameMod.ROLE_SELECT_CARD.get()) == 1,
                "读取存档后余额或自选卡不符");
        Packs.setPity(restored, 39);
        Lottery.open(restored);
        h.assertTrue(Lottery.buy(restored, 1) && Packs.pity(restored) == 0 && Packs.draws(restored) == 11,
                "连续 39 抽后未触发保底");
        h.assertTrue(restored.getInventory().countItem(DiceGameMod.ROLE_SELECT_CARD.get()) == 1
                && restored.getInventory().items.stream().mapToInt(ItemStack::getCount).sum() == 11,
                "保底应新增一张技能卡，不能再次获得自选卡");
        Lottery.close(restored);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void lotteryUnavailable(GameTestHelper h) {
        var player = new TestPlayer(h, "Unavailable");
        Coins.set(player, 500, false);
        Lottery.open(player);
        player.spectator(true);
        h.assertFalse(Lottery.buy(player, 10), "旁观状态仍购买成功");
        player.spectator(false);
        DuelTag.mark(player);
        h.assertFalse(Lottery.buy(player, 1), "入斗后仍购买成功");
        DuelTag.unmark(player);
        player.setHealth(0);
        h.assertFalse(Lottery.buy(player, 1), "死亡后仍购买成功");
        h.assertTrue(Packs.draws(player) == 0 && Coins.get(player) == 500 && player.getInventory().isEmpty(),
                "未成交时改变了抽数、余额或背包");
        Lottery.close(player);
        h.succeed();
    }
}
