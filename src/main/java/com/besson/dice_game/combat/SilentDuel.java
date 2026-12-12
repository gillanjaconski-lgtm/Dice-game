package com.besson.dice_game.combat;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.battle.BattleRules;
import com.besson.dice_game.battle.BattleState;
import com.besson.dice_game.combat.duel.ArenaAttackerRollEvent;
import com.besson.dice_game.combat.duel.ArenaDefenderRollEvent;
import com.besson.dice_game.chip.ability.ChipFormulaValues;
import com.besson.dice_game.chip.ability.ChipPhase;
import com.besson.dice_game.data.role.ContainmentSkillAdapter;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * 静默决斗：**只跑伤害公式 + 落地**，不开界面、不占回合、不冻结、不算胜负。
 *
 * <p>给「枪匠子弹」这类「按决斗公式结算但玩家没有回合界面」的效果用。
 * 因为伤害走 {@link ArenaDamage}（`dice_game:arena` 伤害类型），
 * 击杀奖励分成、悬赏加币这些既有链路会自动生效（用户 Q17 的口径）。</p>
 *
 * <p>只跑公式的部分直接复用 {@link BattleRules}，避免出现第二套算法漂移。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class SilentDuel {

    /** 一颗子弹的默认百分比加成（0 = 纯公式） */
    public static final double DEFAULT_PERCENT = 0.0D;

    /** 待发车的子弹 */
    private static final List<Shot> SHOTS = new ArrayList<>();

    /** 下一次需要处理的 gameTime（门闩，零子弹时每 tick 只比一次 long） */
    private static long nextDue = Long.MAX_VALUE;

    /**
     * 空闲自停闸门（2026-11-17 优化）。
     *
     * <p>原来的门闩已经能把空表挡在 {@code now < nextDue} 这一行，但每 tick 仍要
     * 先做一次 {@code event.getServer()}、一次 {@code server.overworld()} 查找
     * 和一次 {@code getGameTime()} 字段读取。闸门睡过去后这三样全省掉。</p>
     *
     * <p>叫醒点：{@link #burst}（唯一入队口）。{@link #clearAll} 不清闸门，
     * 交给连续 3 轮空转自然入睡。</p>
     */
    private static final com.besson.dice_game.util.TickGate GATE =
            new com.besson.dice_game.util.TickGate("silent-duel");

    private SilentDuel() {
    }

    /** 一颗待落地的子弹 */
    private record Shot(long due, ServerPlayer attacker, LivingEntity target, double percent) {
    }

    // ------------------------------------------------------------------
    // 对外 API
    // ------------------------------------------------------------------

    /**
     * 立刻按决斗公式打一发（**模拟一次决斗**：攻方掷 6 点骰、守方也掷，走 E4/E5 让筹码与被动改骰）。
     *
     * <p>为什么每发都要掷骰：枪匠 5 连打 = 5 次「迷你决斗」，每次都有自己的骰点。
     * 因为原版无敌帧只结算增量（`amount <= lastHurt` 直接丢弃），最终生效的自然是
     * **5 次里最高的那一发**——这正是设计想要的「取最高」，不用另外写比大小。</p>
     *
     * @param attacker 攻方（必须是玩家，才能吃到属性/筹码加成）
     * @param target   目标
     * @param percent  额外百分比加成（0.5 = +50%）
     * @return 本次「实际扣掉的血」（被无敌帧挡住时是 0）
     */
    public static int strike(ServerPlayer attacker, LivingEntity target, double percent) {
        return strike(attacker, target, percent, -1, -1);
    }

    /**
     * 指定骰点的版本（测试 / 需要复现时用）。
     *
     * @param atkDice 攻方骰点，{@code <0} 表示现场掷 1..6
     * @param defDice 守方骰点，{@code <0} 表示现场掷 1..6
     */
    public static int strike(ServerPlayer attacker, LivingEntity target, double percent,
            int atkDice, int defDice) {
        if (attacker == null || target == null || !target.isAlive() || target == attacker) {
            return 0;
        }
        if (target.level() != attacker.level()) {
            return 0;
        }
        BattleState st = new BattleState();
        st.atkEntity = attacker;
        st.defEntity = target;
        st.mobEntity = target instanceof ServerPlayer ? null : target;
        st.playerIsAttacker = true;
        st.choiceDefense = true;
        st.dodged = false;
        st.dodgeFailed = false;
        if (!Double.isFinite(percent)) throw new IllegalArgumentException("percent must be finite");
        st.attackTotalPercent = percent;

        // 骰点：模拟一次真决斗，先掷再让 E4/E5 有机会改（枪匠被动就在这里生效）
        int a = atkDice >= 0 ? atkDice : attacker.getRandom().nextInt(6) + 1;
        ArenaAttackerRollEvent rollA = new ArenaAttackerRollEvent(0, attacker, target, a);
        NeoForge.EVENT_BUS.post(rollA);
        st.atkDice = Math.max(0, rollA.dice());

        int d = defDice >= 0 ? defDice : target.getRandom().nextInt(6) + 1;
        ArenaDefenderRollEvent rollD = new ArenaDefenderRollEvent(0, attacker, target, true,
                st.atkDice, d);
        NeoForge.EVENT_BUS.post(rollD);
        st.defDice = Math.max(0, rollD.dice());

        // 虚拟数值：静默伤害也认进场时那份（没进场就现读实体属性）
        ArenaStats.Vitals atkV = ArenaStats.get(attacker);
        if (atkV != null) {
            st.atkAtkOverride = atkV.atk;
            st.atkDefOverride = atkV.def;
            st.atkHpOverride = atkV.hp;
            st.atkMaxOverride = atkV.maxHp;
        }
        ArenaStats.Vitals defV = ArenaStats.get(target);
        if (defV != null) {
            st.defAtkOverride = defV.atk;
            st.defDefOverride = defV.def;
            st.defHpOverride = defV.hp;
            st.defMaxOverride = defV.maxHp;
        }
        BattleRules rules = new BattleRules(st);
        rules.readStats();
        // 静默只保留原E4/E5各一次；S4使用纯采集，不额外启动场/命中/追击事件。
        var attackValues = ChipFormulaValues.preview(ChipPhase.S4B_ATTACK, attacker, target);
        var defenseValues = ChipFormulaValues.preview(ChipPhase.S4C_DEFEND,
                target instanceof ServerPlayer player ? player : null, attacker);
        var attackExtra = BattleFormulaInputs.roleExtras(attacker);
        var defenseExtra = BattleFormulaInputs.roleExtras(target);
        int raw = (int) Math.max(0L, Math.min(Integer.MAX_VALUE,
                (long) st.atkAtk + attackValues.attack() + attackExtra.attack()));
        var defense = new BattleRules.DefenseBreakdown(st.defDef, defenseExtra.armor(), 0,
                st.defDice, BattleRules.DefenseOutcome.DEFEND,
                ContainmentSkillAdapter.isDefenseBroken(attacker, st.atkDice));
        var normal = BattleFormulaInputs.normalModifiers(target,
                -(attackValues.flat() + defenseValues.flat()),
                attackValues.multiplier() * defenseValues.multiplier(), 0.0D);
        var resolved = BattleRules.calculate(new BattleRules.DamageInput(raw, 0, st.atkDice,
                defense, 0.0D, percent + attackValues.percent() + defenseValues.percent(),
                false, normal, false));
        int dmg = resolved.formulaDamage();
        if (dmg <= 0) return 0;
        float before = target.getHealth();
        int actual = ArenaDamage.applyResolved(target, attacker, resolved);
        float after = target.getHealth();
        attacker.level().playSound(null, target.blockPosition(), SoundEvents.PLAYER_ATTACK_CRIT,
                SoundSource.PLAYERS, 0.8F, 1.15F);
        DiceGameMod.LOGGER.info(
                "[静默决斗] {} → {} 骰点 A={} B={} Σp={} 公式伤害={} 实扣={}",
                attacker.getName().getString(), target.getName().getString(),
                st.atkDice, st.defDice, percent, dmg, Math.max(0F, before - after));
        return actual;
    }

    /**
     * 按间隔打若干发（枪匠：5 颗子弹、每 2 tick 一颗）。
     *
     * @param count         发数
     * @param intervalTicks 间隔 tick
     */
    public static void burst(ServerPlayer attacker, LivingEntity target, int count, int intervalTicks,
            double percent) {
        if (attacker == null || target == null || count <= 0) {
            return;
        }
        long now = attacker.level().getGameTime();
        int step = Math.max(1, intervalTicks);
        for (int i = 0; i < count; i++) {
            SHOTS.add(new Shot(now + (long) i * step, attacker, target, percent));
        }
        nextDue = Math.min(nextDue, now);
        // 唯一入队口：有子弹在飞了，叫醒 tick
        GATE.arm();
    }

    /** 清空（关服 / 换存档） */
    public static void clearAll() {
        SHOTS.clear();
        nextDue = Long.MAX_VALUE;
    }

    // ------------------------------------------------------------------
    // 调度
    // ------------------------------------------------------------------

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        // 睡着时只剩这一次 boolean 判断：连 getServer() / overworld() / getGameTime() 都不做
        if (GATE.asleep()) {
            return;
        }
        MinecraftServer server = event.getServer();
        if (server == null) {
            GATE.finish(false);
            return;
        }
        long now = server.overworld().getGameTime();
        // 门闩：没有到点的子弹时每 tick 只做一次 long 比较
        if (now < nextDue) {
            // 子弹还在飞，只是没到点 → 仍然算有活，别让闸门睡过去
            GATE.finish(!SHOTS.isEmpty());
            return;
        }
        long next = Long.MAX_VALUE;
        Iterator<Shot> it = SHOTS.iterator();
        while (it.hasNext()) {
            Shot shot = it.next();
            if (shot.due() > now) {
                next = Math.min(next, shot.due());
                continue;
            }
            it.remove();
            if (shot.attacker().isRemoved() || shot.target().isRemoved()
                    || !shot.target().isAlive()
                    || shot.attacker().level() != shot.target().level()) {
                continue;
            }
            strike(shot.attacker(), shot.target(), shot.percent());
        }
        nextDue = next;
        GATE.finish(!SHOTS.isEmpty());
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        clearAll();
    }
}
