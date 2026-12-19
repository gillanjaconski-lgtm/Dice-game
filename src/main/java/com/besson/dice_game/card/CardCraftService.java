package com.besson.dice_game.card;

import java.util.function.Predicate;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.duel.DuelTag;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.net.CardCraftActionPayload;
import com.besson.dice_game.net.CardCraftResultPayload;
import com.besson.dice_game.net.ModPayloads;
import com.besson.dice_game.shop.TradeAccess;
import com.besson.dice_game.tile.TileEffects;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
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

    /** 唯一请求入口。关闭无需交易资格，制作必须先验证当前会话，再接触金币、背包。 */
    public static void handle(ServerPlayer sp, CardCraftActionPayload action) {
        if (sp == null || action == null) {
            return;
        }
        if (action.close()) {
            CardCraftSessions.close(sp, action.sessionId());
            return;
        }
        if (!TradeAccess.allowed(sp)) {
            CardCraftSessions.clear(sp);
            if (!sp.isRemoved()) {
                reject(sp, action, DuelTag.isDueling(sp)
                        ? "notice.dice_game.station_blocked_duel" : "gui.dice_game.card_craft.unavailable");
            }
            return;
        }
        if (!CardCraftSessions.accept(sp, action.sessionId(), action.requestId())) {
            reject(sp, action, "gui.dice_game.card_craft.expired");
            return;
        }
        PacketDistributor.sendToPlayer(sp, craft(sp, action));
    }

    private static void reject(ServerPlayer sp, CardCraftActionPayload action, String key) {
        PacketDistributor.sendToPlayer(sp, new CardCraftResultPayload(action.sessionId(), action.requestId(),
                false, false, Component.translatable(key), 0));
    }

    private static CardCraftResultPayload result(ServerPlayer sp, CardCraftActionPayload action,
                                                  boolean ok, String key, Object... args) {
        return new CardCraftResultPayload(action.sessionId(), action.requestId(), ok, true,
                Component.translatable(key, args), Coins.get(sp));
    }

    private static CardCraftResultPayload cannotPay(ServerPlayer sp, CardCraftActionPayload action) {
        return Coins.isQueen(sp)
                ? result(sp, action, false, "gui.dice_game.card_craft.debt_limit")
                : result(sp, action, false, "gui.dice_game.card_craft.need_coins", CRAFT_COIN_COST);
    }

    private static CardCraftResultPayload craft(ServerPlayer sp, CardCraftActionPayload action) {
        String cardId = action.cardId();
        if (cardId.isBlank() || cardId.length() > ModPayloads.MAX_CARD_ID_LEN) {
            return result(sp, action, false, "gui.dice_game.card_craft.invalid_recipe");
        }
        CardCraftRecipes.Recipe recipe = CardCraftRecipes.byCardId(cardId);
        if (recipe == null) {
            return result(sp, action, false, "gui.dice_game.card_craft.not_craftable");
        }
        DeferredItem<Item> cardHandle = DiceGameMod.cardItem(recipe.cardId());
        if (cardHandle == null) {
            return result(sp, action, false, "gui.dice_game.card_craft.no_item");
        }

        if (!Coins.canPay(sp, CRAFT_COIN_COST)) {
            return cannotPay(sp, action);
        }

        Inventory inv = sp.getInventory();
        Item blankCard = DiceGameMod.BLANK_CARD.get();
        Predicate<ItemStack> blankPred = st -> st.is(blankCard);
        Predicate<ItemStack> filterPred = st -> st.is(recipe.filterItem());
        Predicate<ItemStack> corePred = st -> CardCraftRecipes.matchesCore(st, recipe);

        if (CardCraftRecipes.countMatching(inv, blankPred) < 1) {
            return result(sp, action, false, "gui.dice_game.card_craft.missing", blankCard.getDescription());
        }
        if (CardCraftRecipes.countMatching(inv, filterPred) < 1) {
            return result(sp, action, false, "gui.dice_game.card_craft.missing_filter",
                    recipe.filterItem().getDescription());
        }
        if (CardCraftRecipes.countMatching(inv, corePred) < 1) {
            ItemStack corePreview = CardCraftRecipes.displayCoreStack(recipe);
            return result(sp, action, false, "gui.dice_game.card_craft.missing_core", corePreview.getHoverName());
        }

        // 先扣金币再扣材料（支持 coins > 0 超额支付与女王 -100 下限）；极端异常扣料失败时完整退还金币与已扣材料
        if (!Coins.pay(sp, CRAFT_COIN_COST)) {
            return cannotPay(sp, action);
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
            return result(sp, action, false, "gui.dice_game.card_craft.refunded");
        }

        ItemStack crafted = new ItemStack(cardHandle.get(), 1);
        Component cardName = crafted.getHoverName();
        TileEffects.give(sp, crafted);
        inv.setChanged();
        sp.containerMenu.broadcastChanges();

        return result(sp, action, true, "gui.dice_game.card_craft.success", cardName);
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
