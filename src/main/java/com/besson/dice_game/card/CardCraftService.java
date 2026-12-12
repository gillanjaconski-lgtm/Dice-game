package com.besson.dice_game.card;

import java.util.function.Predicate;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.duel.DuelTag;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.net.CardCraftResultPayload;
import com.besson.dice_game.net.ModPayloads;
import com.besson.dice_game.tile.TileEffects;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.registries.DeferredItem;

/**
 * 合成屋服务端制作逻辑：校验金币与材料 → 扣减 1 金币 + 1 白卡 + 1 滤镜 + 1 核心原版物品 → 发放目标卡牌。
 *
 * <p>消耗范围与 {@link CardCraftRecipes#countMatching} 完全同源（仅主背包 36 格 + 副手，
 * 不动穿戴中的盔甲槽）。成品发放走 {@link TileEffects#give}，背包满时无延迟掉在脚下，绝不吞卡。</p>
 */
public final class CardCraftService {

    /** 合成屋单次制作卡牌消耗的金币数 */
    public static final int CRAFT_COIN_COST = 1;

    private CardCraftService() {
    }

    /** 执行一次卡牌制作，返回可直接回传给客户端的结果包。 */
    public static CardCraftResultPayload craft(ServerPlayer sp, String rawCardId) {
        String safeId = rawCardId == null ? "" : rawCardId;
        if (sp == null) {
            return new CardCraftResultPayload(false, "当前状态无法制作卡牌", safeId, 0);
        }
        int coins = Coins.get(sp);
        if (sp.isRemoved() || !sp.isAlive() || sp.isSpectator()) {
            return new CardCraftResultPayload(false, "当前状态无法制作卡牌", safeId, coins);
        }
        if (DuelTag.isDueling(sp)) {
            return new CardCraftResultPayload(false, "决斗期间无法制作卡牌", safeId, coins);
        }
        if (safeId.isEmpty() || safeId.length() > ModPayloads.MAX_CARD_ID_LEN) {
            return new CardCraftResultPayload(false, "无效的卡牌配方", "", coins);
        }

        CardCraftRecipes.Recipe recipe = CardCraftRecipes.byCardId(safeId);
        if (recipe == null) {
            return new CardCraftResultPayload(false, "该卡牌不可在合成屋制作", safeId, coins);
        }
        DeferredItem<Item> cardHandle = DiceGameMod.cardItem(recipe.cardId());
        if (cardHandle == null) {
            return new CardCraftResultPayload(false, "未找到目标卡牌物品", recipe.cardId(), coins);
        }

        if (!Coins.canPay(sp, CRAFT_COIN_COST)) {
            String msg = Coins.isQueen(sp)
                    ? "已达负债上限，无法制作"
                    : "金币不足（需要 " + CRAFT_COIN_COST + " 金币）";
            return new CardCraftResultPayload(false, msg, recipe.cardId(), coins);
        }

        Inventory inv = sp.getInventory();
        Item blankCard = DiceGameMod.BLANK_CARD.get();
        Predicate<ItemStack> blankPred = st -> st.is(blankCard);
        Predicate<ItemStack> filterPred = st -> st.is(recipe.filterItem());
        Predicate<ItemStack> corePred = st -> CardCraftRecipes.matchesCore(st, recipe);

        if (CardCraftRecipes.countMatching(inv, blankPred) < 1) {
            return new CardCraftResultPayload(false, "缺少材料：白卡", recipe.cardId(), coins);
        }
        if (CardCraftRecipes.countMatching(inv, filterPred) < 1) {
            return new CardCraftResultPayload(false,
                    "缺少滤镜材料：" + recipe.filterItem().getDescription().getString(), recipe.cardId(), coins);
        }
        if (CardCraftRecipes.countMatching(inv, corePred) < 1) {
            ItemStack corePreview = CardCraftRecipes.displayCoreStack(recipe);
            return new CardCraftResultPayload(false,
                    "缺少核心物品：" + corePreview.getHoverName().getString(), recipe.cardId(), coins);
        }

        // 先扣金币再扣材料（支持 coins > 0 超额支付与女王 -100 下限）；极端异常扣料失败时完整退还金币与已扣材料
        if (!Coins.pay(sp, CRAFT_COIN_COST)) {
            String msg = Coins.isQueen(sp)
                    ? "已达负债上限，无法制作"
                    : "金币不足（需要 " + CRAFT_COIN_COST + " 金币）";
            return new CardCraftResultPayload(false, msg, recipe.cardId(), Coins.get(sp));
        }

        // 21 张定稿配方中白卡、滤镜与核心原版物品两两互斥，前置检查通过后按序扣减各 1 个
        ItemStack takenBlank = consumeOne(inv, blankPred);
        ItemStack takenFilter = takenBlank.isEmpty() ? ItemStack.EMPTY : consumeOne(inv, filterPred);
        ItemStack takenCore = takenFilter.isEmpty() ? ItemStack.EMPTY : consumeOne(inv, corePred);
        if (takenBlank.isEmpty() || takenFilter.isEmpty() || takenCore.isEmpty()) {
            if (!takenBlank.isEmpty()) {
                TileEffects.give(sp, takenBlank);
            }
            if (!takenFilter.isEmpty()) {
                TileEffects.give(sp, takenFilter);
            }
            if (!takenCore.isEmpty()) {
                TileEffects.give(sp, takenCore);
            }
            Coins.add(sp, CRAFT_COIN_COST);
            inv.setChanged();
            sp.containerMenu.broadcastChanges();
            return new CardCraftResultPayload(false, "材料不足，制作失败", recipe.cardId(), Coins.get(sp));
        }

        ItemStack crafted = new ItemStack(cardHandle.get(), 1);
        TileEffects.give(sp, crafted);
        inv.setChanged();
        sp.containerMenu.broadcastChanges();

        CardDef def = CardDefs.byId(recipe.cardId());
        String cardName = def != null ? def.cn() : crafted.getHoverName().getString();
        return new CardCraftResultPayload(true, "成功制作：" + cardName, recipe.cardId(), Coins.get(sp));
    }

    /** 按与 {@link CardCraftRecipes#countMatching} 同源的顺序（主背包 → 副手）消耗 1 个匹配物品并返回该副本，失败返回空栈。 */
    private static ItemStack consumeOne(Inventory inv, Predicate<ItemStack> pred) {
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack st = inv.items.get(i);
            if (!st.isEmpty() && pred.test(st)) {
                ItemStack taken = st.copyWithCount(1);
                st.shrink(1);
                if (st.isEmpty()) {
                    inv.items.set(i, ItemStack.EMPTY);
                }
                return taken;
            }
        }
        for (int i = 0; i < inv.offhand.size(); i++) {
            ItemStack st = inv.offhand.get(i);
            if (!st.isEmpty() && pred.test(st)) {
                ItemStack taken = st.copyWithCount(1);
                st.shrink(1);
                if (st.isEmpty()) {
                    inv.offhand.set(i, ItemStack.EMPTY);
                }
                return taken;
            }
        }
        return ItemStack.EMPTY;
    }
}
