package com.besson.dice_game;

import java.util.List;

import com.besson.dice_game.affix.AffixComponent;
import com.besson.dice_game.affix.AffixEntry;
import com.besson.dice_game.affix.AffixTier;
import com.besson.dice_game.card.EffectCards;
import com.besson.dice_game.chip.ChipTransfer;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.lottery.PacksRegression;

/** Gradle diceRegression 入口。失败时直接抛出 AssertionError，无需测试框架。 */
public final class DiceRegressionMain {
    private DiceRegressionMain() {}

    public static void main(String[] args) {
        payments();
        transfers();
        PacksRegression.run();
        copiedCardAffixes();
        System.out.println("支付、转账、抽奖保底与卡牌复制词条回归通过");
        TradeRegression.run();
    }

    private static void payments() {
        payment(-1, 0, false, true, true);
        payment(-100, -1, true, true, true);
        payment(-1, 1, false, false, false);
        payment(0, 1, false, false, false);
        payment(5, 5, false, true, true);
        payment(1, 2, false, true, false);
        payment(0, 100, true, true, true);
        payment(0, 101, true, false, false);
        payment(-99, 1, true, true, true);
        payment(-99, 2, true, false, false);
        payment(-100, 1, true, false, false);
        // 正余额允许一次超额支付，女王超出高亮范围时同样适用。
        payment(1, 102, true, true, false);
        payment(-99, Integer.MAX_VALUE, true, false, false);
    }

    private static void payment(int coins, int cost, boolean queen, boolean canPay, boolean buttonLit) {
        String input = "余额=" + coins + " 费用=" + cost + " 女王=" + queen;
        expect("可支付 " + input, canPay, Coins.canPay(coins, cost, queen));
        expect("按钮高亮 " + input, buttonLit, Coins.isButtonLit(coins, cost, queen));
    }

    private static void transfers() {
        for (boolean bank : new boolean[] {false, true}) {
            expect("负债额度", 0, ChipTransfer.transferLimit(-1, bank));
            expect("不足五币额度", 0, ChipTransfer.transferLimit(4, bank));
            expect("五币起转", 5, ChipTransfer.transferLimit(5, bank));
            transfer(-1, bank, 5, false);
            transfer(4, bank, 5, false);
            transfer(5, bank, 5, true);
            transfer(100, bank, -5, false);
            transfer(100, bank, 0, false);
            transfer(100, bank, 4, false);
            transfer(100, bank, 6, false);
        }
        expect("无银行卡默认额度", 5, ChipTransfer.transferLimit(50));
        expect("跨过五币档向上取整", 10, ChipTransfer.transferLimit(51));
        expect("默认转账不能超过额度", false, ChipTransfer.isValidTransferAmount(50, 10));
        transfer(51, false, 10, true);
        transfer(51, false, 15, false);
        expect("有银行卡额度夹到余额", 9, ChipTransfer.transferLimit(9, true));
        transfer(9, true, 5, true);
        transfer(9, true, 9, false);
        transfer(9, true, 10, false);
        expect("银行卡额度为六成", 60, ChipTransfer.transferLimit(100, true));
        transfer(100, true, 60, true);
        transfer(100, true, 65, false);
        transfer(101, true, 65, true);
        expect("最大余额的银行卡额度", 1_288_490_190, ChipTransfer.transferLimit(Integer.MAX_VALUE, true));
    }

    private static void transfer(int coins, boolean bank, int amount, boolean valid) {
        expect("转账 余额=" + coins + " 银行卡=" + bank + " 金额=" + amount,
                valid, ChipTransfer.isValidTransferAmount(coins, bank, amount));
    }

    private static void copiedCardAffixes() {
        var free = new AffixEntry("card_next_no_consume", AffixTier.GOLD, 1.0F, true);
        var unlimited = new AffixEntry("card_infinite_use", AffixTier.GOLD, 0.0F, false);
        var range = new AffixEntry("card_infinite_range", AffixTier.GOLD, 0.75F, false);
        var cooldown = new AffixEntry("card_cd_pct", AffixTier.PURPLE, 0.375F, true);
        var heal = new AffixEntry("card_heal_flat", AffixTier.BLUE, 0.125F, false);
        var entries = List.of(free, range, cooldown, unlimited, heal);
        var original = new AffixComponent(5, entries);
        var copy = EffectCards.sanitizeCopiedCardAffix(original);
        expect("去掉免耗与无限使用，保留顺序、档位、roll 和锁定状态", List.of(range, cooldown, heal), copy.entries());
        expect("保留扩展槽", 5, copy.maxSlots());
        expect("原牌词条不变", entries, original.entries());
        expect("再次复制不改变词条", copy, EffectCards.sanitizeCopiedCardAffix(copy));
        expect("未设置词条", AffixComponent.EMPTY, EffectCards.sanitizeCopiedCardAffix(null));
        expect("默认槽清空", AffixComponent.EMPTY,
                EffectCards.sanitizeCopiedCardAffix(new AffixComponent(3, List.of(unlimited, free))));
        var expanded = new AffixComponent(4, List.of());
        expect("全部剥离仍保留已解锁槽", expanded,
                EffectCards.sanitizeCopiedCardAffix(new AffixComponent(4, List.of(free, unlimited))));
        expect("空扩展槽可再次复制", expanded, EffectCards.sanitizeCopiedCardAffix(expanded));
    }

    private static void expect(String label, Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError(label + " 期望=" + expected + " 实际=" + actual);
        }
    }
}
