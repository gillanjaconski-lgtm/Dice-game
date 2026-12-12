package com.besson.dice_game.combat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.data.role.VampireSkillAdapter;

/**
 * 「生命 &lt; 50%」类攻击力加成的<b>统一属性修饰符管理</b>。
 *
 * <h2>用户裁定（2026-11-17）</h2>
 *
 * <blockquote>
 * 所有的攻击力增加类说明，只要没有明确表示「星斗场内/决斗时」，均为直接加到原版上。
 * </blockquote>
 *
 * <p>所以护齿（+4）、肾上腺素（+8）、吸血鬼被动（+30%）全部挂到
 * {@link Attributes#ATTACK_DAMAGE} 上，<b>原版近战同样生效</b>。</p>
 *
 * <h2>本类收编的三条效果</h2>
 *
 * <table border="1">
 *   <caption>文案 → 修饰符</caption>
 *   <tr><th>来源</th><th>文案</th><th>id</th><th>amount</th><th>Operation</th></tr>
 *   <tr><td>护齿 {@code gen_mouthguard}</td><td>生命值低于50%时，攻击力+4</td>
 *       <td>{@code half_hp_mouthguard_attack}</td><td>+4.0</td>
 *       <td>{@link AttributeModifier.Operation#ADD_VALUE}</td></tr>
 *   <tr><td>肾上腺素 {@code gen_adrenaline}</td><td>生命值低于50%时，攻击力+8</td>
 *       <td>{@code half_hp_adrenaline_attack}</td><td>+8.0</td>
 *       <td>{@link AttributeModifier.Operation#ADD_VALUE}</td></tr>
 *   <tr><td>吸血鬼被动（role_04）</td><td>自身血量低于50%时，攻击力+30%</td>
 *       <td>{@code half_hp_vampire_attack}</td><td>+0.30</td>
 *       <td>{@link AttributeModifier.Operation#ADD_MULTIPLIED_TOTAL}</td></tr>
 * </table>
 *
 * <p><b>⚠ 护齿的「受到伤害 -1」不在这里</b>：那是<b>防御</b>效果（{@code S4C_DEFEND} 的
 * {@code ctx.addFlat(-1)}），与攻击力无关，仍在 {@code ChipAbilities} 原样保留。</p>
 *
 * <h2>{@code Operation} 怎么选（1.21.1 只有三个值）</h2>
 *
 * <p>已按 {@code neoforge-21.1.262-sources.jar} 的
 * {@code net/minecraft/world/entity/ai/attributes/AttributeModifier.java} 核实，
 * 1.21.1 <b>没有</b>旧版的 {@code MULTIPLY_TOTAL}，枚举只有三个：</p>
 *
 * <table border="1">
 *   <caption>Operation 与 {@code AttributeInstance#calculateValue} 的算式</caption>
 *   <tr><th>枚举</th><th>序数</th><th>算式（源码逐字）</th><th>本类用途</th></tr>
 *   <tr><td>{@code ADD_VALUE}</td><td>0</td><td>{@code d0 += amount}</td>
 *       <td><b>+4 / +8</b>：固定值加法</td></tr>
 *   <tr><td>{@code ADD_MULTIPLIED_BASE}</td><td>1</td><td>{@code d1 += d0 * amount}</td>
 *       <td>不用</td></tr>
 *   <tr><td>{@code ADD_MULTIPLIED_TOTAL}</td><td>2</td><td>{@code d1 *= 1.0 + amount}</td>
 *       <td><b>吸血鬼 +30%</b></td></tr>
 * </table>
 *
 * <p>所以「攻击力 +30%」= 在<b>总值</b>上加 30%，就是 {@code ADD_MULTIPLIED_TOTAL} 传
 * {@code 0.30}（不是 1.30 —— 那是 {@code *=} 的乘数写法）。</p>
 *
 * <p><b>⚠ 与旧实现的数值差异（务必知情）</b>：旧实现走 {@code BattleState#damagePercent}，
 * 那个 Σ百分比只乘「面板攻击 A」；{@code ADD_MULTIPLIED_TOTAL} 乘的是
 * <b>属性总值</b>（基础值 + 全部 {@code ADD_VALUE}：技能卡等级加成、指虎、随身小刀、
 * 力量药水、护齿/肾上腺素自己…）。用户 2026-11-17 裁定「攻击力+30%」直接加到原版，
 * 语义就是「攻击力这一项的总和 ×1.3」，故此处采用总值乘算。举例：面板 10 时
 * 旧实现 +3.0、新实现 +3.0；面板 10 但其中 3 点来自指虎时旧实现仍是 +3.0，
 * 新实现 +3.9。</p>
 *
 * <h2>为什么是事件驱动（照抄 {@code NunPassiveAttribute} 的做法）</h2>
 *
 * <p>用户给的方案：「监测到受伤后血量低于 50% 则触发，监听到生命恢复后血量 ≥ 50% 则取消加成」。
 * 血量跨越半血线只发生在「受伤」与「回血」两类事件里，所以不需要每 tick 检查。
 * 唯一的例外是「视为半血」覆盖会<b>静默到期</b>（没有事件），那一项用
 * {@link #tickForcedExpiry} 的到期表兜住，空闲时零开销。</p>
 *
 * <h2>边界：严格小于</h2>
 *
 * <p>判定复用 {@link CombatConditions#belowHalfHpOrForced}（<b>唯一口径</b>，不复制第二份）：</p>
 *
 * <ul>
 *   <li>触发：{@code hp * 2 < maxHp} —— 10/20（正好 50%）<b>不触发</b>（用户已确认）；</li>
 *   <li>取消：{@code hp * 2 >= maxHp} —— 回血到 10/20 立刻取消；</li>
 *   <li>含「视为半血」覆盖：吸血鬼潜能开启期间，真实满血也算半血
 *       （用户 2026-11-17 裁定「视为半血」全局生效，所以护齿/肾上腺素一起生效）。</li>
 * </ul>
 *
 * <h2>为什么用 {@code addPermanentModifier}</h2>
 *
 * <p>与 {@code ChipPassives} / {@code RoleBonuses} / {@code NunPassiveAttribute} 一致：
 * 写进 NBT，掉线重进不会丢。代价是「存档时半血、读档时满血」会残留，
 * 由登录钩子（{@code HalfHpEvents#onLogin}）立刻纠正 —— 与修女同一套失效模式与同一套兜底。</p>
 *
 * <p><b>⚠ 不能重复 add 同一个 id</b>：{@code AttributeInstance#addModifier} 在 id 已存在时
 * 直接抛 {@code IllegalArgumentException}，所以本类每一步都是「先按固定 id 摘，再按需挂」。
 * 这也是 {@link #refresh} 幂等的全部秘密。</p>
 *
 * <h2>调用点（谁负责「算一次」）</h2>
 *
 * <table border="1">
 *   <caption>刷新时机</caption>
 *   <tr><th>时机</th><th>调用方</th></tr>
 *   <tr><td>受伤 / 回血</td><td>{@code HalfHpEvents#onDamaged} / {@code #onHealed}</td></tr>
 *   <tr><td>登录 / 重生 / 换维度</td><td>{@code HalfHpEvents}</td></tr>
 *   <tr><td>「视为半血」到期</td><td>{@link #tickForcedExpiry}（{@code HalfHpEvents#onServerTick}）</td></tr>
 *   <tr><td>筹码装备变化</td><td>{@code ChipEngine#onLoadoutChanged}</td></tr>
 *   <tr><td>技能卡装备 / 升级 / 突破</td><td>{@code RoleBonuses#refresh}</td></tr>
 *   <tr><td>吸血鬼开技能（打开「视为半血」）</td><td>{@code VampireSkillAdapter#onActive}</td></tr>
 *   <tr><td>吸血鬼吸血（{@code setHealth}，绕过 heal 事件）</td><td>{@code VampireSkillAdapter#onStarlightDamage}</td></tr>
 *   <tr><td>不死图腾回满（{@code setHealth} 兜底路径）</td><td>{@code ChipLethalGuard#afterTotemUse}</td></tr>
 *   <tr><td>决斗进场（<b>必须在 {@code ArenaStats.capture} 之前</b>）</td><td>{@code ArenaBattle#start}</td></tr>
 * </table>
 *
 * <h2>⚠ 与「决斗虚拟值」的已知交互（非本类能解决，留给后续裁定）</h2>
 *
 * <p>决斗结算读的是 {@code ArenaStats.Vitals.atk} —— 进场那一瞬的属性快照，
 * 整场固定（用户裁定「虚拟值只取自实际数值的快照」）。所以半血加成改成属性之后：</p>
 *
 * <ul>
 *   <li>进场时已低于 50% → 快照含 +4/+8/×1.3，<b>整场生效</b>（哪怕中途回满）；</li>
 *   <li>进场时 ≥ 50%、中途才跌破 → 属性<b>当场</b>就变了（原版近战立刻吃到），
 *       但决斗面板读的是旧快照，<b>本场面板不加</b>。</li>
 * </ul>
 *
 * <p>这与修女「满血 +4」的既有行为同源（那次也是进场快照），不是本次改动引入的新机制。
 * 若要让决斗面板也逐轮跟随半血，需要在 {@code ArenaStats} 开一个「只同步半血增量」的通道
 * —— 那会改动「进场定死」这条用户裁定，故本次不动，只在开发日志里记录。</p>
 */
public final class HalfHpAttribute {

    /** 护齿的筹码 id（与 {@code ChipDefs} 同源） */
    public static final String CHIP_MOUTHGUARD = "gen_mouthguard";

    /** 肾上腺素的筹码 id */
    public static final String CHIP_ADRENALINE = "gen_adrenaline";

    /** 护齿：生命 &lt; 50% 时攻击力 +4（固定值） */
    public static final ResourceLocation ID_MOUTHGUARD = id("half_hp_mouthguard_attack");
    public static final double MOUTHGUARD_BONUS = 4.0D;

    /** 肾上腺素：生命 &lt; 50% 时攻击力 +8（固定值） */
    public static final ResourceLocation ID_ADRENALINE = id("half_hp_adrenaline_attack");
    public static final double ADRENALINE_BONUS = 8.0D;

    /**
     * 吸血鬼被动：生命 &lt; 50% 时攻击力 +15%（{@code ADD_MULTIPLIED_TOTAL}，传 0.15）。
     *
     * <p>数值从 {@code VampireSkillAdapter} 搬来（那里已删掉同义常量），只留一处真源。
     * 用户裁定：吸血鬼被动 30% → 15%。</p>
     */
    public static final ResourceLocation ID_VAMPIRE = id("half_hp_vampire_attack");
    public static final double VAMPIRE_MULTIPLIER = 0.15D;

    /**
     * 「视为半血」的到期表：玩家 → 到期 gameTime。
     *
     * <p>只登记<b>当前确实处于</b>覆盖窗口内的玩家。由 {@link #refresh} 在每次重算时维护
     * （覆盖还在就登记，不在就删键），所以表里不会有「早已到期但没人清」的僵尸条目。</p>
     */
    private static final Map<UUID, Long> FORCED_EXPIRY = new HashMap<>();

    /** 到期表的最近一次到期时刻；{@code Long.MAX_VALUE} = 表空（空闲路径直接返回）。 */
    private static long nextExpiry = Long.MAX_VALUE;

    private HalfHpAttribute() {
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, path);
    }

    /**
     * 按当前状态重算三条修饰符（幂等）。
     *
     * <p>无条件调用即可：非半血 / 没装对应筹码 / 不是吸血鬼都会走到「只摘不挂」的分支。</p>
     *
     * <p>⚠ 摘除与挂载的顺序不能反 —— {@code addModifier} 遇到同 id 已存在会抛异常。</p>
     */
    public static void refresh(ServerPlayer player) {
        if (player == null || player.isRemoved()) {
            return;
        }
        AttributeInstance inst = player.getAttribute(Attributes.ATTACK_DAMAGE);
        if (inst == null) {
            return;
        }
        inst.removeModifier(ID_MOUTHGUARD);
        inst.removeModifier(ID_ADRENALINE);
        inst.removeModifier(ID_VAMPIRE);

        if (CombatConditions.belowHalfHpOrForced(player)) {
            List<String> equipped = ChipLoadout.equippedIds(player);
            if (equipped.contains(CHIP_MOUTHGUARD)) {
                inst.addPermanentModifier(new AttributeModifier(
                        ID_MOUTHGUARD, MOUTHGUARD_BONUS, AttributeModifier.Operation.ADD_VALUE));
            }
            if (equipped.contains(CHIP_ADRENALINE)) {
                inst.addPermanentModifier(new AttributeModifier(
                        ID_ADRENALINE, ADRENALINE_BONUS, AttributeModifier.Operation.ADD_VALUE));
            }
            if (VampireSkillAdapter.isVampire(player)) {
                inst.addPermanentModifier(new AttributeModifier(
                        ID_VAMPIRE, VAMPIRE_MULTIPLIER,
                        AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            }
        }
        noteForcedExpiry(player);
    }

    /**
     * 摘掉全部三条修饰符（卸下技能卡且不再满足条件时用）。
     *
     * <p>{@code RoleBonuses#clear} 走的是 {@link #refresh} 而不是本方法：卸技能卡时
     * 筹码可能还穿着，护齿/肾上腺素仍应生效。本方法只给「彻底清干净」的场合留口子。</p>
     */
    public static void clear(ServerPlayer player) {
        if (player == null) {
            return;
        }
        AttributeInstance inst = player.getAttribute(Attributes.ATTACK_DAMAGE);
        if (inst != null) {
            inst.removeModifier(ID_MOUTHGUARD);
            inst.removeModifier(ID_ADRENALINE);
            inst.removeModifier(ID_VAMPIRE);
        }
        FORCED_EXPIRY.remove(player.getUUID());
        recomputeNextExpiry();
    }

    /** 玩家下线时清理其「视为半血」内存到期记录（不改动 NBT 与属性）。 */
    public static void removeForcedExpiry(UUID uuid) {
        if (uuid == null) {
            return;
        }
        if (FORCED_EXPIRY.remove(uuid) != null) {
            recomputeNextExpiry();
        }
    }

    /** 停服时清空「视为半血」内存到期表，避免跨存档残留。 */
    public static void clearAllTracking() {
        FORCED_EXPIRY.clear();
        nextExpiry = Long.MAX_VALUE;
    }

    // ------------------------------------------------------------------
    // 「视为半血」静默到期的兜底
    // ------------------------------------------------------------------

    /**
     * 维护到期表：覆盖还在就登记到期时刻，不在就删键。
     *
     * <p>为什么需要：{@link CombatConditions#forceBelowHalf} 只写一个 NBT 到期时刻，
     * <b>到期时没有任何事件</b>。若只靠受伤/回血触发重算，玩家满血挂机时 +4/+8/×1.3
     * 会一直挂到下一次受伤 —— 这是必须堵的漏。</p>
     */
    private static void noteForcedExpiry(ServerPlayer player) {
        UUID uuid = player.getUUID();
        if (CombatConditions.isForcedBelowHalf(player)) {
            long until = player.getPersistentData()
                    .getLong(CombatConditions.KEY_FORCED_BELOW_HALF_UNTIL);
            FORCED_EXPIRY.put(uuid, until);
        } else {
            FORCED_EXPIRY.remove(uuid);
        }
        recomputeNextExpiry();
    }

    private static void recomputeNextExpiry() {
        long next = Long.MAX_VALUE;
        for (long until : FORCED_EXPIRY.values()) {
            next = Math.min(next, until);
        }
        nextExpiry = next;
    }

    /**
     * 「视为半血」到期检查（由 {@code HalfHpEvents#onServerTick} 每 tick 调）。
     *
     * <p>空闲路径只有一次 {@code long} 比较：表空或未到期立即返回，
     * 与 {@code RoleSkills#onServerTick} 的 {@code READY_AT} 同款写法。</p>
     *
     * <p>⚠ 收集到期玩家<b>之后</b>才逐个 {@link #refresh}：{@code refresh} 内部会回写
     * {@link #FORCED_EXPIRY}，边迭代边改会抛 {@code ConcurrentModificationException}。</p>
     */
    public static void tickForcedExpiry(MinecraftServer server, long now) {
        if (server == null || FORCED_EXPIRY.isEmpty() || now < nextExpiry) {
            return;
        }
        List<ServerPlayer> due = new ArrayList<>();
        Iterator<Map.Entry<UUID, Long>> it = FORCED_EXPIRY.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Long> e = it.next();
            if (e.getValue() <= now) {
                it.remove();
                ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
                if (p != null) {
                    due.add(p);
                }
            }
        }
        recomputeNextExpiry();
        for (ServerPlayer p : due) {
            refresh(p);
        }
    }
}
