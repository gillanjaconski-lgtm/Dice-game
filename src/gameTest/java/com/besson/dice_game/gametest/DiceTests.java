package com.besson.dice_game.gametest;

import com.besson.dice_game.Config;
import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.affix.AffixComponent;
import com.besson.dice_game.affix.AffixEntry;
import com.besson.dice_game.affix.AffixTier;
import com.besson.dice_game.card.EffectCards;
import com.besson.dice_game.data.PlayerDataKeep;
import com.besson.dice_game.data.RoleCardData;
import com.besson.dice_game.data.RoleState;
import com.besson.dice_game.dice.DiceData;
import com.besson.dice_game.dice.DiceItem;
import com.besson.dice_game.dice.DiceRollPayload;
import com.besson.dice_game.dice.SharedItemCooldowns;
import com.besson.dice_game.event.EventStatus;
import com.besson.dice_game.tile.CrossroadSession;
import com.besson.dice_game.tile.DiceMods;
import com.besson.dice_game.tile.TileApplyQueue;
import com.besson.dice_game.tile.TileEffect;
import com.besson.dice_game.tile.TileProgress;
import com.besson.dice_game.util.GameClock;
import io.netty.buffer.Unpooled;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundCooldownPacket;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

@GameTestHolder(DiceGameMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DiceTests {
    @GameTest(template = "empty")
    public static void relogRestoresRemainingItemCooldowns(GameTestHelper h) {
        var p = new TestPlayer(h, "DiceSave");
        long start = GameClock.now();
        int base = EffectCards.sharedCooldownTicks(p);
        int cards = Math.max(Math.min(base, 20), (int) Math.round(base * 0.4D));
        int dice = Config.i(Config.DICE_COOLDOWN_TICKS, DiceItem.COOLDOWN_TICKS);
        var card = affixedCard("card_cd_pct"); // 金色最高档 -60%
        p.setItemInHand(InteractionHand.MAIN_HAND, card);
        h.assertTrue(EffectCards.use(p, card) && card.isEmpty(), "正常效果牌使用失败");
        p.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(DiceGameMod.HEAD_DICE.get()));
        roll(p, InteractionHand.OFF_HAND, true);
        var saved = p.saveWithoutId(new CompoundTag());
        h.runAfterDelay(4L, () -> {
            var back = new TestPlayer(h, "DiceSave");
            back.load(saved);
            var sync = watchCooldowns(back);
            SharedItemCooldowns.onLogin(new PlayerEvent.PlayerLoggedInEvent(back));
            int elapsed = (int) (GameClock.now() - start);
            h.assertTrue(elapsed > 0, "未模拟离线时间");
            var other = DiceGameMod.cardItem("free_choice").get();
            assertCooldown(h, back, sync, other, cards - elapsed);
            assertCooldown(h, back, sync, DiceGameMod.DICE.get(), dice - elapsed);
            assertCooldown(h, back, sync, DiceGameMod.HEAD_DICE.get(), dice - elapsed);
            if (cards > elapsed) {
                var fresh = new ItemStack(other);
                h.assertFalse(EffectCards.use(back, fresh) || fresh.isEmpty(), "换牌绕过重登冷却");
            }
            if (dice > elapsed) {
                back.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(DiceGameMod.DICE.get()));
                back.clearPackets();
                DiceItem.performRoll(back, true, 0);
                h.assertTrue(back.count(DiceRollPayload.class) == 0, "头骰换普通骰绕过重登冷却");
                roll(back, InteractionHand.MAIN_HAND, false);
                h.assertTrue(back.count(DiceRollPayload.class) == 1, "疾行重掷被冷却挡住");
            }
            sync.clear();
            SharedItemCooldowns.onChangedDimension(new PlayerEvent.PlayerChangedDimensionEvent(
                    back, Level.OVERWORLD, Level.NETHER));
            assertCooldown(h, back, sync, other, cards - elapsed);
            assertCooldown(h, back, sync, DiceGameMod.DICE.get(), dice - elapsed);
            h.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void resetKeepsIndependentCooldownAcrossRespawns(GameTestHelper h) {
        var p = new TestPlayer(h, "CardClone");
        var card = affixedCard("card_infinite_use");
        var other = DiceGameMod.cardItem("free_choice").get();
        p.setItemInHand(InteractionHand.MAIN_HAND, card);
        h.assertTrue(EffectCards.use(p, card) && card.getCount() == 1, "无限使用牌被消耗");
        h.assertTrue(p.getCooldowns().isOnCooldown(other), "未挂共享牌冷却");
        p.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(DiceGameMod.DICE.get()));
        roll(p, InteractionHand.OFF_HAND, true);
        int dice = Config.i(Config.DICE_COOLDOWN_TICKS, DiceItem.COOLDOWN_TICKS);
        EffectCards.clearCooldown(p);
        h.assertFalse(p.getCooldowns().isOnCooldown(other), "共享冷却未清除");
        for (boolean death : new boolean[]{true, false}) {
            var clone = new TestPlayer(h, death ? "CardDeath" : "CardEnd");
            var event = new PlayerEvent.Clone(clone, p, death);
            PlayerDataKeep.onClone(event);
            SharedItemCooldowns.onClone(event);
            var sync = watchCooldowns(clone);
            SharedItemCooldowns.onRespawn(new PlayerEvent.PlayerRespawnEvent(clone, !death));
            assertCooldown(h, clone, sync, card.getItem(), EffectCards.INFINITE_USE_COOLDOWN_TICKS);
            assertCooldown(h, clone, sync, other, 0);
            assertCooldown(h, clone, sync, DiceGameMod.HEAD_DICE.get(), dice);
            clone.getCooldowns().removeCooldown(card.getItem());
            h.assertFalse(EffectCards.use(clone, card.copy()), "原版记录丢失时绕过独立冷却");
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void selfResetDoesNotRestoreSharedCooldown(GameTestHelper h) {
        var p = new TestPlayer(h, "CardReset");
        var card = affixedCard("card_clear_effect_cd");
        h.assertTrue(EffectCards.use(p, card), "带立刻清除冷却词条的牌使用失败");
        var back = new TestPlayer(h, "CardReset");
        back.getPersistentData().merge(p.getPersistentData());
        var sync = watchCooldowns(back);
        SharedItemCooldowns.onLogin(new PlayerEvent.PlayerLoggedInEvent(back));
        h.assertTrue(sync.isEmpty(), "用牌后自重置的冷却在重登时复活");
        h.assertTrue(EffectCards.use(back, affixedCard("card_infinite_use")), "重登后仍有共享冷却");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void expiredCooldownsLeaveVanillaAndOtherPlayersAlone(GameTestHelper h) {
        var p = new TestPlayer(h, "DiceExpiry");
        var other = new TestPlayer(h, "DiceOther");
        var card = DiceGameMod.cardItem("immovable").get();
        var dice = DiceGameMod.DICE.get();
        long until = GameClock.now() + 2;
        p.getPersistentData().putLong("dice_game_effect_cards_cd_until", until);
        p.getPersistentData().putLong("dice_game_dice_cd_until", until);
        var saved = p.getPersistentData().copy();
        p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(dice));
        DiceItem.performRoll(p, true, 0);
        h.assertTrue(p.count(DiceRollPayload.class) == 0 && p.getCooldowns().isOnCooldown(dice), "原版表缺失时仍可掷骰");
        h.assertFalse(EffectCards.use(p, new ItemStack(card)), "原版表缺失时仍可用牌");
        SharedItemCooldowns.onLogin(new PlayerEvent.PlayerLoggedInEvent(other));
        h.assertFalse(other.getCooldowns().isOnCooldown(card) || other.getCooldowns().isOnCooldown(dice), "跨玩家串冷却");
        h.runAfterDelay(4L, () -> {
            var back = new TestPlayer(h, "DiceExpired");
            back.getPersistentData().merge(saved);
            back.getCooldowns().addCooldown(Items.ENDER_PEARL, 30);
            var sync = watchCooldowns(back);
            SharedItemCooldowns.onLogin(new PlayerEvent.PlayerLoggedInEvent(back));
            h.assertTrue(sync.isEmpty() && back.getCooldowns().isOnCooldown(Items.ENDER_PEARL), "过期项被重挂或干扰原版冷却");
            h.assertTrue(EffectCards.use(back, new ItemStack(card)), "过期后仍无法使用效果牌");
            back.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(dice));
            roll(back, InteractionHand.MAIN_HAND, true);
            h.assertTrue(back.count(DiceRollPayload.class) == 1, "过期后仍无法掷骰");
            h.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void upgradeBonusIsIndependentOfOtherRollModifiers(GameTestHelper h) {
        var p = new TestPlayer(h, "DiceUpgrade");
        p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(DiceGameMod.DICE.get()));
        equip(p, "role_03", 2);
        DiceMods.addRollBonus(p, DiceMods.BOOST_BONUS);
        var before = roll(p, InteractionHand.MAIN_HAND, false);
        h.assertTrue(before.skillBonus() == 0 && before.total() == Math.min(10, before.value() + 2), "强化拒止被当成升级加成");
        equip(p, "role_03", 3);
        var after = roll(p, InteractionHand.MAIN_HAND, false);
        h.assertTrue(after.second() == 0 && after.skillBonus() == 1 && after.total() == Math.min(10, after.value() + 1),
                "副输出三级的单骰升级加成错误");
        equip(p, "role_15", 3);
        p.getPersistentData().putLong("dice_game_sweeper_active_until", GameClock.now() + 100);
        DiceMods.addRollBonus(p, DiceMods.BOOST_BONUS);
        var combined = roll(p, InteractionHand.MAIN_HAND, false);
        h.assertTrue(combined.skillBonus() == 2 && combined.total() == Math.min(10, combined.value() + 2 + 3 + 2),
                "升级加成混入清扫机器人主动或强化拒止");
        h.assertTrue(combined.total() == DiceData.getValue(p.getMainHandItem()), "单骰总数与骰子物品不一致");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void remoteDefersDoubleAndBonusRoundTrips(GameTestHelper h) {
        var p = new TestPlayer(h, "DiceDouble");
        p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(DiceGameMod.HEAD_DICE.get()));
        equip(p, "role_02", 3);
        EventStatus.setDoubleDice(p, true);
        DiceMods.addRollBonus(p, DiceMods.BOOST_BONUS);
        DiceMods.setRemote(p, 5, TileEffect.COIN);
        var fixed = roll(p, InteractionHand.MAIN_HAND, false);
        h.assertTrue(fixed.value() == 5 && fixed.total() == 5 && fixed.second() == 0 && fixed.skillBonus() == 0,
                "定骰显示了升级加成或双骰");
        h.assertTrue(EventStatus.hasDoubleDice(p) && p.getPersistentData().getInt("dice_game_roll_bonus") == 2,
                "定骰消费了顺延的加成");
        var twin = roll(p, InteractionHand.MAIN_HAND, false);
        h.assertTrue(twin.second() > 0 && twin.value() + twin.second() + 4 > DiceItem.MAX_VALUE
                        && twin.skillBonus() == 2 && twin.total() == DiceItem.MAX_VALUE,
                "双骰未正确区分升级加成和最终点数");
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.NEOFORGE);
        try {
            DiceRollPayload.STREAM_CODEC.encode(buf, twin);
            var decoded = DiceRollPayload.STREAM_CODEC.decode(buf);
            h.assertTrue(!buf.isReadable() && decoded.value() == twin.value() && decoded.second() == twin.second()
                    && decoded.skillBonus() == 2 && decoded.total() == twin.total()
                    && ItemStack.isSameItemSameComponents(decoded.diceStack(), p.getMainHandItem()), "骰点包往返丢失加成或头骰");
        } finally {
            buf.release();
        }
        h.succeed();
    }

    private static void equip(TestPlayer p, String id, int level) {
        var stack = new ItemStack(DiceGameMod.ROLE_CARDS.get(id).get());
        RoleState.setData(stack, new RoleCardData(level, false));
        p.setData(DiceGameMod.ROLE_CARD.get(), stack);
    }

    private static ItemStack affixedCard(String id) {
        var card = new ItemStack(DiceGameMod.cardItem("immovable").get());
        AffixComponent.set(card, new AffixComponent(3, List.of(new AffixEntry(id, AffixTier.GOLD, 1f, false))));
        return card;
    }

    private static DiceRollPayload roll(TestPlayer p, InteractionHand hand, boolean cooldown) {
        // 第一格固定截断，避免随机商店、疾行等回调影响其他用例。
        DiceMods.setBarrier(p, TileEffect.COIN, 1, false);
        p.clearPackets();
        // 本版本玩家随机源固定种子后依次为 1、9，单骰可核对各项增量，双骰必定触发封顶。
        p.getRandom().setSeed(0L);
        try {
            DiceItem.performRoll(p, hand, cooldown, 0);
            return p.last(DiceRollPayload.class);
        } finally {
            TileApplyQueue.clear(p.getUUID());
            CrossroadSession.clear(p.getUUID());
            TileProgress.forgetHasteChain(p.getUUID());
        }
    }

    /** TestPlayer 默认只记模组包，在本用例中同时观察原版发往该玩家的物品冷却包。 */
    private static Map<Item, Integer> watchCooldowns(TestPlayer p) {
        Map<Item, Integer> sent = new HashMap<>();
        var original = p.connection;
        p.connection = new ServerGamePacketListenerImpl(p.server, new Connection(PacketFlow.SERVERBOUND), p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundCooldownPacket cd) sent.put(cd.item(), cd.duration());
                original.send(packet);
            }
            @Override public void send(Packet<?> packet, PacketSendListener listener) { send(packet); }
        };
        return sent;
    }

    private static void assertCooldown(GameTestHelper h, TestPlayer p, Map<Item, Integer> sent, Item item, int ticks) {
        h.assertTrue(p.getCooldowns().isOnCooldown(item) == (ticks > 0), "服务端冷却不符 " + item);
        h.assertTrue(sent.getOrDefault(item, 0) == Math.max(0, ticks), "客户端冷却时长不符 " + item + " " + ticks);
    }
}
