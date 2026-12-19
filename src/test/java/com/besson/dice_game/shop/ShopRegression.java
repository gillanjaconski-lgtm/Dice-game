package com.besson.dice_game.shop;

import java.util.List;

public final class ShopRegression {
    private ShopRegression() {}

    public static void run() {
        // 四个状态位依次表示已移除、存活、旁观、决斗。只有单独的存活位可交易。
        for (int flags = 0; flags < 16; flags++) {
            boolean allowed = TradeAccess.allowed((flags & 1) != 0, (flags & 2) != 0,
                    (flags & 4) != 0, (flags & 8) != 0);
            if (allowed != (flags == 2)) throw new AssertionError("交易状态组合 " + flags);
        }
        if (!ChipShopManager.matchesShelf(5, false, 5, false)
                || !ChipShopManager.matchesShelf(6, true, 6, true)
                || ChipShopManager.matchesShelf(6, true, 5, true)
                || ChipShopManager.matchesShelf(6, true, 6, false)
                || ChipShopManager.matchesShelf(6, false, 6, true)) {
            throw new AssertionError("货架版本与付款阶段必须同时相符");
        }
        List<String> offers = List.of("apple", "carrot");
        if (!ChipShopManager.matchesOffer(offers, 1, "carrot")
                || ChipShopManager.matchesOffer(offers, 1, "apple")
                || ChipShopManager.matchesOffer(offers, -1, "apple")
                || ChipShopManager.matchesOffer(offers, 2, "carrot")
                || ChipShopManager.matchesOffer(List.of(), 0, "apple")) {
            throw new AssertionError("领取时应同时匹配商品和槽位");
        }
    }
}
