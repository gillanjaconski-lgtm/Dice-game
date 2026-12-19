package com.besson.dice_game.gametest;

import java.util.List;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.affix.AffixComponent;
import com.besson.dice_game.affix.AffixEntry;
import com.besson.dice_game.affix.AffixRegistry;
import com.besson.dice_game.affix.AffixSnapshot;
import com.besson.dice_game.affix.AffixTier;
import com.besson.dice_game.chip.ChipDefs;
import com.besson.dice_game.chip.ChipItem;
import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.chip.ability.ChipPassives;
import com.besson.dice_game.chip.layer.BountySessionStore;
import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;
import com.besson.dice_game.data.BountyFormula;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.net.ChipLayerPayload;

import io.netty.buffer.Unpooled;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

@GameTestHolder(DiceGameMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PlateTests {
    private static final String PLATE = "bounty_treadmill";

    @GameTest(template = "empty")
    public static void plateRollAndReequip(GameTestHelper h) {
        var p = new TestPlayer(h, "PlateRoll");
        try {
            int coins = Coins.get(p);
            ChipLoadout.setEquippedIds(p, List.of(PLATE));
            snapshot(h, p, 0, 0);
            roll(h, p, 7, 0, 7);
            roll(h, p, 11, 2, 2);
            h.assertTrue(Coins.get(p) == coins, "跨过 8 点不应触发恰好掷出 8 的金币奖励");
            roll(h, p, 8, 3, 2);
            int paid = coins + BountyFormula.apply(p, 8);
            h.assertTrue(Coins.get(p) == paid, "掷出 8 应按刚增加的赏金结算一次金币");

            for (int i = 0; i < 2; i++) {
                h.assertTrue(ChipLoadout.unequip(p, PLATE), "未能卸下压力板");
                snapshot(h, p, 3, -1);
                ChipEngine.dispatchDice(p, null, 8);
                h.assertTrue(ChipLoadout.equipFromInventory(p, PLATE), "未能重装压力板");
                snapshot(h, p, 3, 2);
            }
            h.assertTrue(Coins.get(p) == paid, "未装期间掷骰或重装重复发放金币");
            roll(h, p, 6, 4, 0);
        } finally {
            clear(p);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void plateReloadKeepsOnlyEarnedBounty(GameTestHelper h) {
        var p = new TestPlayer(h, "PlateOld");
        var loaded = new TestPlayer(h, "PlateNew");
        try {
            p.getPersistentData().putInt("dice_game_chip_count_dice_bounty", 5);
            ChipLoadout.setEquippedIds(p, List.of("bounty_small", PLATE));
            snapshot(h, p, 4, 5);
            LayerStore.add(p, LayerKind.BOUNTY, 3);
            roll(h, p, 9, 8, 6);
            h.assertTrue(BountySessionStore.volatileLayers(p) == 3, "普通会话赏金与压力板赏金混存");
            BountySessionStore.onLogout(new PlayerEvent.PlayerLoggedOutEvent(p));
            loaded.getPersistentData().merge(p.getPersistentData().copy());
            var login = new PlayerEvent.PlayerLoggedInEvent(loaded);
            BountySessionStore.onLogin(login);
            ChipPassives.onLogin(login);
            snapshot(h, loaded, 5, 6);
            ChipPassives.onLogin(login);
            snapshot(h, loaded, 5, 6);
            roll(h, loaded, 2, 6, 0);
            ChipLoadout.setEquippedIds(loaded, List.of());
            snapshot(h, loaded, 2, -1);
        } finally {
            clear(p);
            clear(loaded);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void plateStackAndTheft(GameTestHelper h) {
        var p = new TestPlayer(h, "PlateStack");
        try {
            // 同种正常不能重复装。即便存档列出两次，S1 仍按能力派发一次。
            ChipLoadout.setEquippedIds(p, List.of(PLATE, PLATE, "bounty_small"));
            h.assertFalse(ChipLoadout.canEquip(p, ChipDefs.byId(PLATE)), "同种压力板重复放行");
            roll(h, p, 17, 6, 1);
            LayerStore.add(p, LayerKind.BOUNTY, 2);
            ChipLoadout.setEquippedIds(p, List.of("bounty_small"));
            snapshot(h, p, 8, -1);
            ChipLoadout.setEquippedIds(p, List.of());
            snapshot(h, p, 2, -1);
            h.assertTrue(LayerStore.drain(p, LayerKind.BOUNTY, 1) == 1, "未能扣除已有赏金");
            BountySessionStore.clear(p);
            ChipLoadout.setEquippedIds(p, List.of(PLATE));
            snapshot(h, p, 1, 1);
            roll(h, p, 7, 2, 0);

            ChipLoadout.setEquippedIds(p, List.of(PLATE, "bounty_small"));
            h.assertTrue(LayerStore.drain(p, LayerKind.BOUNTY, 6) == 6, "基础层扣除失败");
            roll(h, p, 16, 2, 0);
            LayerStore.add(p, LayerKind.BOUNTY, 2);
            snapshot(h, p, 4, 0);
            ChipLoadout.setEquippedIds(p, List.of());
            snapshot(h, p, 2, -1);

            ChipLoadout.setEquippedIds(p, List.of(PLATE, "bounty_small"));
            LayerStore.drain(p, LayerKind.BOUNTY, 6);
            ChipLoadout.setEquippedIds(p, List.of(PLATE));
            roll(h, p, 9, 1, 1);
        } finally {
            clear(p);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void plateRespectsBountyLimit(GameTestHelper h) {
        var p = new TestPlayer(h, "PlateCap");
        try {
            equipElement(h, p, PLATE, AffixRegistry.WUXING_EARTH);
            equipElement(h, p, "heal_handshake", AffixRegistry.WUXING_WOOD);
            roll(h, p, 10, 0, 2);
            LayerStore.set(p, LayerKind.HEAL, 1);
            roll(h, p, 15, 1, 1);
            ChipLoadout.setEquippedIds(p, List.of());
            snapshot(h, p, 1, -1);
            ChipLoadout.setEquippedIds(p, List.of(PLATE));
            roll(h, p, 7, 2, 0);
        } finally {
            clear(p);
        }
        h.succeed();
    }

    private static void equipElement(GameTestHelper h, TestPlayer p, String chip, String element) {
        var stack = ChipItem.of(ChipDefs.byId(chip));
        AffixComponent.set(stack, AffixComponent.EMPTY.withEntries(List.of(
                new AffixEntry(element, AffixTier.GOLD, 0.0F, false))));
        p.getInventory().setItem(0, stack);
        h.assertTrue(ChipLoadout.equipFromSlot(p, 0), "未能装配五行筹码 " + chip);
    }

    private static void roll(GameTestHelper h, TestPlayer p, int dice, int bounty, int progress) {
        p.clearPackets();
        ChipEngine.dispatchDice(p, null, dice);
        h.assertTrue(p.count(ChipLayerPayload.class) == 1, "压力板掷骰后层数快照缺失或重复");
        snapshot(h, p, bounty, progress);
    }

    private static void snapshot(GameTestHelper h, TestPlayer p, int bounty, int progress) {
        var packet = p.last(ChipLayerPayload.class);
        h.assertTrue(BountyFormula.layers(p) == bounty && packet.bounty() == bounty
                && packet.plateProgress() == progress, "预期赏金 " + bounty + "，骰点余数 " + progress + "，收到 " + packet);
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.NEOFORGE);
        try {
            ChipLayerPayload.STREAM_CODEC.encode(buf, packet);
            h.assertTrue(packet.equals(ChipLayerPayload.STREAM_CODEC.decode(buf)) && !buf.isReadable(), "层数包往返不一致");
        } finally {
            buf.release();
        }
    }

    private static void clear(TestPlayer p) {
        BountySessionStore.clear(p);
        AffixSnapshot.clearPlayer(p.getUUID());
    }
}
