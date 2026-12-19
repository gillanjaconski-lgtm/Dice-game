package com.besson.dice_game.gametest;

import java.util.UUID;
import java.util.function.BiConsumer;
import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.CardCraftService;
import com.besson.dice_game.card.CardCraftSessions;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.net.CardCraftActionPayload;
import com.besson.dice_game.net.CardCraftOpenPayload;
import com.besson.dice_game.net.CardCraftResultPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(DiceGameMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CraftTests {
    private static final BlockPos HOUSE = new BlockPos(2, 1, 1);
    private static final String CARD = "dice_game:burger";
    private static final int BALANCE = 5;
    private enum Outcome { STORED, DROPPED, MISSING, EXPIRED }

    @GameTest(template = "empty")
    public static void craftSuccess(GameTestHelper h) {
        craftCase(h, "CraftSuccess", (p, id) -> request(h, p, id, 1, Outcome.STORED));
    }

    @GameTest(template = "empty")
    public static void craftMissingCore(GameTestHelper h) {
        craftCase(h, "CraftMissing", (p, id) -> {
            p.getInventory().setItem(2, ItemStack.EMPTY);
            request(h, p, id, 1, Outcome.MISSING);
            p.getInventory().setItem(2, new ItemStack(Items.BREAD));
            request(h, p, id, 2, Outcome.STORED);
        });
    }

    @GameTest(template = "empty")
    public static void craftTooFar(GameTestHelper h) {
        craftCase(h, "CraftFar", (p, id) -> {
            var start = p.position();
            p.setPos(start.x, start.y + 9, start.z);
            request(h, p, id, 1, Outcome.EXPIRED);
            p.setPos(start.x, start.y, start.z);
            request(h, p, id, 1, Outcome.EXPIRED);
        });
    }

    @GameTest(template = "empty")
    public static void craftReplacedHouse(GameTestHelper h) {
        craftCase(h, "CraftReplace", (p, id) -> {
            h.destroyBlock(HOUSE);
            h.assertTrue(h.getBlockState(HOUSE).isAir(), "合成屋未拆除");
            h.setBlock(HOUSE, DiceGameMod.SYNTHESIS_HOUSE.get());
            request(h, p, id, 1, Outcome.EXPIRED);
            UUID fresh = open(h, p);
            h.assertFalse(fresh.equals(id), "重新打开合成屋应分配新会话");
            request(h, p, fresh, 1, Outcome.STORED);
        });
    }

    @GameTest(template = "empty")
    public static void craftFullInventory(GameTestHelper h) {
        craftCase(h, "CraftFull", (p, id) -> {
            fill(p);
            request(h, p, id, 1, Outcome.DROPPED);
            h.assertTrue(p.getInventory().getFreeSlot() < 0, "各材料剩一件时背包应仍满格");
        });
    }

    @GameTest(template = "empty")
    public static void craftFreedSlot(GameTestHelper h) {
        craftCase(h, "CraftSlot", (p, id) -> {
            p.getInventory().setItem(2, new ItemStack(Items.BREAD));
            fill(p);
            request(h, p, id, 1, Outcome.STORED);
            h.assertTrue(p.getInventory().getFreeSlot() < 0, "成品应填入面包腾出的空格");
        });
    }

    private static void craftCase(GameTestHelper h, String name, BiConsumer<TestPlayer, UUID> test) {
        var p = new TestPlayer(h, name);
        h.setBlock(HOUSE, DiceGameMod.SYNTHESIS_HOUSE.get());
        Coins.set(p, BALANCE, false);
        var inv = p.getInventory();
        inv.setItem(0, new ItemStack(DiceGameMod.BLANK_CARD.get(), 2));
        inv.setItem(1, new ItemStack(Items.LIME_DYE, 2));
        inv.setItem(2, new ItemStack(Items.BREAD, 2));
        try {
            test.accept(p, open(h, p));
        } finally {
            CardCraftSessions.clear(p);
        }
        h.succeed();
    }

    private static UUID open(GameTestHelper h, TestPlayer p) {
        p.clearPackets();
        CardCraftSessions.open(p, h.absolutePos(HOUSE));
        var open = p.last(CardCraftOpenPayload.class);
        h.assertTrue(open.coins() == BALANCE, "打开合成屋时余额不符");
        return open.sessionId();
    }

    private static void fill(TestPlayer p) {
        var inv = p.getInventory();
        for (int i = 3; i < inv.items.size(); i++) inv.setItem(i, new ItemStack(Items.STONE, 64));
    }

    private static void request(GameTestHelper h, TestPlayer p, UUID id, int seq, Outcome expected) {
        var inv = p.getInventory();
        int bread = inv.countItem(Items.BREAD);
        p.clearPackets();
        CardCraftService.handle(p, new CardCraftActionPayload(id, seq, false, CARD));
        h.assertTrue(p.count(CardCraftResultPayload.class) == 1, "每次制作应仅返回一条结果");
        var result = p.last(CardCraftResultPayload.class);
        boolean ok = expected == Outcome.STORED || expected == Outcome.DROPPED;
        h.assertTrue(result.sessionId().equals(id) && result.requestId() == seq, "结果会话或序号不符");
        h.assertTrue(result.ok() == ok && result.sessionValid() == (expected != Outcome.EXPIRED),
                "预期 " + expected + "，实际 " + result);
        int cost = ok ? 1 : 0;
        h.assertTrue(Coins.get(p) == BALANCE - cost, "合成扣费不符");
        if (result.sessionValid()) h.assertTrue(result.newCoins() == Coins.get(p), "制作结果余额不符");
        h.assertTrue(inv.countItem(DiceGameMod.BLANK_CARD.get()) == 2 - cost, "白卡消耗不符");
        h.assertTrue(inv.countItem(Items.LIME_DYE) == 2 - cost, "滤镜消耗不符");
        h.assertTrue(inv.countItem(Items.BREAD) == bread - cost, "核心材料消耗不符");
        var card = DiceGameMod.cardItem(CARD).get();
        h.assertTrue(inv.countItem(card) == (expected == Outcome.STORED ? 1 : 0), "背包成品数量不符");
        var drops = h.getLevel().getEntitiesOfClass(ItemEntity.class,
                p.getBoundingBox().inflate(0.5), e -> e.isAlive() && e.getItem().is(card));
        h.assertTrue(drops.size() == (expected == Outcome.DROPPED ? 1 : 0), "成品掉落实体数量不符");
        if (!drops.isEmpty()) {
            var drop = drops.getFirst();
            h.assertTrue(drop.getItem().getCount() == 1 && !drop.hasPickUpDelay(), "应仅掉落一张可立即拾取的卡");
            drop.discard();
        }
    }
}
