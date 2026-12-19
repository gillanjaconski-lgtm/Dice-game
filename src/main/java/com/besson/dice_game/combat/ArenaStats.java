package com.besson.dice_game.combat;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;

import com.besson.dice_game.DiceGameMod;

/**
 * 星斗场虚拟数值：<b>取自实际数值的只读快照</b>。
 *
 * <h3>用户原则（2026-11-17 裁定）</h3>
 * <blockquote>
 * 虚拟值：取自实际数值的快照，用于显示和计算伤害。<br>
 * 它不能以任何形式改动实际数值，是只读效果。<br>
 * 任何虚拟数值都以实际数值为准，绝对不能覆写实际数值。
 * </blockquote>
 *
 * <p>因此本类<b>只有读，没有写</b>：不 {@code setHealth}、不 {@code setAbsorptionAmount}、
 * 不挂属性修饰器。伤害由 {@link ArenaDamage#apply} 真实落地，虚拟值只是事后把真实血量
 * 重新读一遍。</p>
 *
 * <h3>什么时候读</h3>
 * <p>不实时读、不每 tick 读 —— 省开销，也避免演出过程中数字抖动。只在两处读：</p>
 * <ol>
 *   <li>进场：{@link #capture}（生命取「生命 + 黄心」的总和）；</li>
 *   <li>每次伤害落地后：{@link #refreshHp}（重新读一次真实血量）。</li>
 * </ol>
 *
 * <h3>生命怎么记</h3>
 * <p>{@code hp} 就是「当前生命 + 黄心」的实时快照，<b>不把黄心折成独立字段</b>：
 * 原版的顺序本来就是「吸收先扛伤害」，直接合成一条血池最直观，也避免
 * 「打上去没掉血」的账目错位。{@code maxHp} 是进场那一刻的总额，整场固定作界面分母；
 * {@link #refreshHp} 会把新读到的值钳到 {@code maxHp}，防止中途黄心变多把血条撑爆。</p>
 *
 * <p>界面血条读的是 {@code BattleState} 的 {@code atkHpOverride} / {@code defHpOverride}
 * （由 {@code ArenaBattle#applyVitals} 从本类写入），<b>不读实体血量</b>；
 * 旧实现里「撑开生命上限 + 写回实体」那条链路（{@code expandMaxHealth} /
 * {@code dropHpBonus} / {@code syncReal}）已全部移除。</p>
 */
public final class ArenaStats {

    /** 一方的虚拟数值（{@code hp} 是快照，其余进场定死） */
    public static final class Vitals {
        /** 进场快照：生命 + 黄心总额（界面分母，整场固定） */
        public final int maxHp;
        /** 进场快照 */
        public final int atk;
        /** 进场快照 */
        public final int def;
        /** 当前血量快照（生命 + 黄心）。只在进场与每次伤害落地后刷新。 */
        public int hp;

        Vitals(int maxHp, int hp, int atk, int def) {
            this.maxHp = maxHp;
            this.hp = hp;
            this.atk = atk;
            this.def = def;
        }
    }

    /** 实体 → 虚拟数值（只在本场战斗期间存在） */
    private static final Map<UUID, Vitals> MAP = new HashMap<>();

    private ArenaStats() {
    }

    /**
     * 进场统计（<b>只读</b>）。
     *
     * <p><b>生命 = 当前生命 + 黄心</b>：{@code hp} 直接记这个总和，
     * 所以满血 + 金苹果进场就是「生命上限 + 黄心」的一条血池，
     * 而 {@code maxHp} 取 {@code max(生命上限, 总额)} —— 后者只会在
     * 黄心让总额超过上限时更大，用作界面分母。</p>
     *
     * <p>⚠ 本方法<b>不碰实体</b>：不调 {@code setHealth}、不清黄心、不撑上限。
     * 快照记完之后实体还是原样，黄心也还在身上（下一次伤害照样按原版顺序先吃黄心）。</p>
     */
    public static Vitals capture(LivingEntity entity) {
        int flatMax = attr(entity, Attributes.MAX_HEALTH, entity.getMaxHealth());
        float absorb = Math.max(0.0F, entity.getAbsorptionAmount());
        // 与 refreshHp 一致，先合并再取整，否则小数生命和小数黄心会虚增 1 点。
        int rawHp = Math.max(1, (int) Math.ceil(entity.getHealth() + absorb));
        int maxHp = Math.max(flatMax, rawHp);
        int hp = Math.min(maxHp, rawHp);
        int atk = attr(entity, Attributes.ATTACK_DAMAGE, 1.0);
        int def = attr(entity, Attributes.ARMOR, 0.0);
        Vitals v = new Vitals(maxHp, hp, atk, def);
        MAP.put(entity.getUUID(), v);
        DiceGameMod.LOGGER.info("[星斗场] {} 虚拟数值 生命={}/{} 攻击={} 防御={}（含黄心 {}）",
                entity.getName().getString(), hp, maxHp, atk, def, Math.max(0, absorb));
        return v;
    }

    /** 取虚拟数值（没统计过返回 null） */
    public static Vitals get(LivingEntity entity) {
        return entity == null ? null : MAP.get(entity.getUUID());
    }

    /**
     * 重新读取实体的真实血量，刷新虚拟快照（<b>只读</b>）。
     *
     * <p>只在两个时机调用：进场（{@link #capture}）与每次伤害落地后。
     * 不实时读、不每 tick 读 —— 节省开销，也避免演出过程中数值抖动。</p>
     *
     * <p><b>绝不写回实体</b>：虚拟值只反映真实值，不改变真实值。</p>
     *
     * <p>读的是「生命 + 黄心」的总和，并钳到 {@link Vitals#maxHp}
     * （进场上限），防止中途黄心变多导致血条超过分母。</p>
     */
    public static void refreshHp(LivingEntity entity) {
        if (entity == null) {
            return;
        }
        Vitals v = get(entity);
        if (v == null) {
            return;
        }
        int now = (int) Math.ceil(entity.getHealth() + Math.max(0, entity.getAbsorptionAmount()));
        v.hp = Math.max(0, Math.min(v.maxHp, now));
    }

    /**
     * 战斗结束：丢掉虚拟数据。
     *
     * <p><b>不写血量、不写黄心、不补修女被动</b> —— 实体身上本来就是真实值
     * （本类从头到尾没写过），离场只需要把快照扔掉。血量该是多少还是多少，
     * 黄心该剩多少还是多少。</p>
     *
     * <p>修女被动（满血时 {@code ATTACK_DAMAGE +4}）也不需要在这里补：
     * 它由 {@code LivingHealEvent} / {@code LivingDamageEvent} 驱动，
     * 而本类不再 {@code setHealth}，绕不过事件。</p>
     */
    public static void release(LivingEntity entity) {
        if (entity == null) {
            return;
        }
        MAP.remove(entity.getUUID());
    }

    private static int attr(LivingEntity entity, net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> a,
                            double fallback) {
        try {
            var inst = entity.getAttribute(a);
            double value = inst == null ? fallback : inst.getValue();
            return Math.max(1, (int) Math.ceil(value));
        } catch (Exception ex) {
            return Math.max(1, (int) Math.ceil(fallback));
        }
    }
}
