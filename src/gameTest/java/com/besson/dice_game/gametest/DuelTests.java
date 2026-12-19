package com.besson.dice_game.gametest;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.ArenaBattle;
import com.besson.dice_game.combat.ArenaBattles;
import com.besson.dice_game.combat.ArenaDamage;
import com.besson.dice_game.combat.ArenaStats;
import com.besson.dice_game.combat.duel.ArenaAttackerRollEvent;
import com.besson.dice_game.combat.duel.ArenaDefenderRollEvent;
import com.besson.dice_game.data.Counters;
import com.besson.dice_game.net.ArenaAnimStartPayload;
import com.besson.dice_game.net.ArenaCancelPayload;
import com.besson.dice_game.net.ArenaHitPayload;
import com.besson.dice_game.net.ArenaJudgePayload;
import com.besson.dice_game.net.ArenaOpenPayload;
import com.besson.dice_game.net.ArenaRoundFlowPayload;
import com.besson.dice_game.net.ArenaRoundPayload;
import com.besson.dice_game.net.ArenaVitalsPayload;
import com.besson.dice_game.util.GameClock;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(DiceGameMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DuelTests {
    private static final String AMBUSH = "dice_game:shadow_kill";

    private static TestPlayer fighter(GameTestHelper h) {
        TestPlayer p = new TestPlayer(h, "DuelPlayer");
        // 未加入玩家列表，手动走完原版 60 tick 出生保护，不修改伤害类型或免伤规则。
        for (int i = 0; i < 60; i++) p.tick();
        return p;
    }

    private static void equip(TestPlayer p, ItemStack item) {
        p.setItemSlot(EquipmentSlot.MAINHAND, item);
        // 模拟 LivingEntity.collectEquipmentChanges 挂载实际属性，测试玩家不由世界自动 tick。
        item.forEachModifier(EquipmentSlot.MAINHAND, (attr, mod) -> {
            if (attr.equals(Attributes.ATTACK_DAMAGE)) p.getAttribute(attr).addTransientModifier(mod);
        });
    }

    private static void closeBattle(TestPlayer p) {
        if (ArenaBattles.get(p) != null) ArenaBattles.onLogout(new PlayerEvent.PlayerLoggedOutEvent(p));
        ArenaBattles.clearReentryCooldown(p.getUUID());
    }

    /** 固定双方骰点为 5。只覆盖当前场，且只在同步掷骰期间订阅。 */
    public static final class Rolls {
        private final int sid;
        Rolls(int sid) { this.sid = sid; }
        @SubscribeEvent public void attack(ArenaAttackerRollEvent e) { if (sid == e.sessionId()) e.setDice(5); }
        @SubscribeEvent public void defend(ArenaDefenderRollEvent e) { if (sid == e.sessionId()) e.setDice(5); }
    }

    private static ArenaRoundFlowPayload play(GameTestHelper h, TestPlayer p, ArenaBattle battle) {
        h.assertTrue(battle != null, "决斗未能开场");
        var rolls = new Rolls(battle.sid());
        NeoForge.EVENT_BUS.register(rolls);
        try {
            ArenaBattles.confirm(p, battle.sid());
            h.assertTrue(battle.pendingDamage() < 0 && battle.choiceDeadlineTick() > GameClock.now(), "守方选择被跳过");
            ArenaBattles.choose(p, battle.sid(), true);
        } finally {
            NeoForge.EVENT_BUS.unregister(rolls);
        }
        ArenaBattles.requestAttackAnim(p, new ArenaAnimStartPayload(battle.sid(), battle.rounds(),
                battle.actionId(), ArenaAnimStartPayload.MAIN));
        return p.last(ArenaRoundFlowPayload.class);
    }

    private static void after(GameTestHelper h, TestPlayer p, long tick, Runnable check) {
        h.runAfterDelay(Math.max(1L, tick - GameClock.now() + 2L), () -> {
            try {
                check.run();
            } catch (RuntimeException | Error failure) {
                closeBattle(p);
                throw failure;
            }
        });
    }

    private static Zombie zombie(GameTestHelper h) {
        Zombie z = h.spawn(EntityType.ZOMBIE, 1, 1, 1);
        z.setBaby(false);
        z.getAttribute(Attributes.ARMOR).setBaseValue(2);
        return z;
    }

    private static Zombie recentlyHurt(GameTestHelper h) {
        Zombie z = zombie(h);
        z.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(17);
        z.setAbsorptionAmount(17);
        ArenaDamage.apply(z, null, 17);
        h.assertTrue(z.getHealth() == 20 && z.getAbsorptionAmount() == 0 && z.invulnerableTime > 10,
                "前一击应耗尽黄心并留下原版受击冷却");
        return z;
    }

    @GameTest(template = "empty")
    public static void duelCooldownControl(GameTestHelper h) {
        // 对照组，同 tick 再打 20，原版的 20 - lastHurt(17) 必须仍然只扣 3。
        Zombie z = recentlyHurt(h);
        h.assertTrue(ArenaDamage.apply(z, null, 20) == 3 && z.getHealth() == 17, "原版无敌帧被绕过");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 150)
    public static void duelTwentySevenVsTwentySeven(GameTestHelper h) {
        TestPlayer p = fighter(h);
        p.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(22);
        Zombie z = recentlyHurt(h);
        ArenaBattle b = ArenaBattles.start(p, z);
        var flow = play(h, p, b);
        var judge = p.last(ArenaJudgePayload.class);
        h.assertTrue(judge.formula().attackTotal() == 27 && judge.formula().effectiveDefense() == 7
                && p.last(ArenaOpenPayload.class).defHp() == 20 && judge.damage() == 20, "27 对 20+7 的公式不符");
        after(h, p, flow.hitTick(), () -> {
            var vitals = p.last(ArenaVitalsPayload.class);
            h.assertTrue(z.getHealth() == 0 && ArenaStats.get(z).hp == 0 && vitals.defHp() == 0
                    && vitals.appliedDamage() == 20, "冷却应已到期，实体生命=" + z.getHealth() + " 判定=" + judge.formula() + " 下发=" + vitals);
            closeBattle(p);
            h.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void duelKeepsResistanceAndAbsorption(GameTestHelper h) {
        Zombie z = zombie(h);
        z.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 200, 0));
        z.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(4);
        z.setAbsorptionAmount(4);
        var v = ArenaStats.capture(z);
        try {
            int actual = ArenaDamage.apply(z, null, 10);
            h.assertTrue(actual == 4 && z.getHealth() == 16 && z.getAbsorptionAmount() == 0 && v.hp == 16,
                    "抗性 I 减 2，黄心吸收 4，真实扣血应为 4");
            z.setHealth(15.25F);
            z.setAbsorptionAmount(0.25F);
            v = ArenaStats.capture(z);
            h.assertTrue(v.hp == 16, "合并小数生命和黄心后才能向上取整");
            ArenaStats.refreshHp(z);
            h.assertTrue(v.hp == 16, "未受伤时虚拟生命不应跳变");
        } finally {
            ArenaStats.release(z);
        }
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void duelBothDirectionsAndFinishedAck(GameTestHelper h) {
        TestPlayer p = fighter(h);
        p.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(13);
        p.getAttribute(Attributes.ARMOR).setBaseValue(2);
        Zombie z = zombie(h);
        z.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(9);
        ArenaBattle b = ArenaBattles.start(p, z);
        ArenaBattles.playCard(p, b.sid(), AMBUSH); // 背包没有牌，服务端拒绝，不能禁止反击。
        var first = play(h, p, b);
        after(h, p, first.segmentEndTick(), () -> {
            var hit = p.last(ArenaVitalsPayload.class);
            h.assertTrue(b.canStartCounter() && z.getHealth() == 9 && hit.appliedDamage() == 11 && hit.defHp() == 9,
                    "第一轮应扣 11，实际=" + hit);
            var finished = new ArenaCancelPayload(b.sid(), 1, b.actionId(), true);
            ArenaBattles.cancel(p, finished);
            after(h, p, GameClock.now(), () -> {
                ArenaBattles.cancel(p, finished); // 迟到的第一轮回执
                h.assertTrue(b.rounds() == 2 && b.pendingDamage() < 0 && b.confirmDeadlineTick() > GameClock.now(),
                        "正常结束回执被当成认输，跳过反击轮准备");
                var second = play(h, p, b);
                after(h, p, second.hitTick(), () -> {
                    var counter = p.last(ArenaVitalsPayload.class);
                    h.assertTrue(counter.round() == 2 && counter.targetId().equals(p.getUUID()) && p.getHealth() == 13
                            && ArenaStats.get(p).hp == 13 && counter.defHp() == 13 && counter.appliedDamage() == 7,
                            "反击应扣 7，实体生命=" + p.getHealth() + " 下发=" + counter);
                    closeBattle(p);
                    h.succeed();
                });
            });
        });
    }

    @GameTest(template = "empty", timeoutTicks = 160)
    public static void duelAmbushAndSwappedItem(GameTestHelper h) {
        TestPlayer p = fighter(h);
        ItemStack first = new ItemStack(Items.IRON_SWORD);
        ItemStack replacement = first.copy();
        equip(p, first);
        p.getInventory().setItem(2, new ItemStack(DiceGameMod.cardItem(AMBUSH).get()));
        ArenaBattle b = ArenaBattles.start(p, zombie(h));
        p.getInventory().setItem(1, replacement);
        p.getInventory().selected = 1;
        ArenaBattles.playCard(p, b.sid(), AMBUSH);
        var flow = play(h, p, b);
        var judge = p.last(ArenaJudgePayload.class);
        h.assertTrue(judge.formula().attackTotal() == judge.formula().baseAttack() + 5 + 3
                && !judge.counterAvailable() && !b.canStartCounter(), "突袭必须加 3 并禁止敌对生物反击");
        h.assertTrue(first.getDamageValue() == 0, "判定阶段过早扣耐久");
        after(h, p, flow.segmentEndTick(), () -> {
            ArenaBattles.onHit(p, new ArenaHitPayload(b.sid(), 1, b.actionId(), ArenaAnimStartPayload.MAIN));
            h.assertTrue(first.getDamageValue() == 1 && replacement.getDamageValue() == 0, "同款替换品误扣或重复扣费");
            ArenaBattles.startRound(p, new ArenaRoundPayload(b.sid(), 1, b.actionId()));
            ArenaBattles.cancel(p, new ArenaCancelPayload(b.sid(), 1, b.actionId(), true));
            after(h, p, GameClock.now() + 10, () -> {
                h.assertTrue(b.ended() && b.rounds() == 1 && p.getHealth() == 20, "突袭被强制换边反击");
                closeBattle(p);
                h.succeed();
            });
        });
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void duelCounterPickaxe(GameTestHelper h) {
        counterWear(h, new ItemStack(Items.IRON_PICKAXE), 2);
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void duelCounterBow(GameTestHelper h) {
        counterWear(h, new ItemStack(Items.BOW), 0);
    }

    private static void counterWear(GameTestHelper h, ItemStack held, int expected) {
        TestPlayer p = fighter(h);
        p.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(6); // 玩家本身有加成，弓仍然不能被扣。
        equip(p, held);
        Counters.add(p, 1);
        ArenaBattle b = ArenaBattles.startCounterDuel(p, zombie(h));
        var first = play(h, p, b);
        after(h, p, first.segmentEndTick(), () -> {
            h.assertTrue(held.getDamageValue() == 0 && b.canStartCounter(), "只防御不扣耐久");
            ArenaBattles.startRound(p, new ArenaRoundPayload(b.sid(), 1, b.actionId()));
            after(h, p, GameClock.now(), () -> {
                h.assertTrue(b.rounds() == 2 && Counters.get(p) == 0, "未正常换边或扣层");
                var second = play(h, p, b);
                after(h, p, second.hitTick(), () -> {
                    h.assertTrue(b.pendingApplied() && b.pendingSource() == p && held.getDamageValue() == expected,
                            "反击耐久应扣 " + expected + "，实际=" + held.getDamageValue());
                    closeBattle(p);
                    h.succeed();
                });
            });
        });
    }
}
