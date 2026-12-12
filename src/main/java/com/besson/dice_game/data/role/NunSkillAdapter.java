package com.besson.dice_game.data.role;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.combat.ArenaStats;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.RoleState;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.entity.ai.goal.target.TargetGoal;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;

/**
 * role_02 修女：三层技能全实装（2026-11-17）。
 *
 * <h2>文案</h2>
 *
 * <p>{@code 用户素材文件\星光竞技场材质记录\角色卡\角色升级文案.txt:197-200}：</p>
 *
 * <pre>
 * 修女：
 * 主动：获得隐身，持续90s。
 * 被动：生命为满时，攻击力+4。
 * 潜能突破：主动技能额外获得抗性提升5。
 * </pre>
 *
 * <h2>主动：隐身 90 秒</h2>
 *
 * <p>直接挂 {@link MobEffects#INVISIBILITY}，{@code amplifier = 0}（原版隐身只有一个等级，
 * 等级数字无意义）。时长 {@code 90 * 20 = 1800} tick。</p>
 *
 * <h2>潜能：额外「抗性提升 5」= amplifier 4 = 100% 减伤</h2>
 *
 * <p><b>⚠ 这里是全项目最容易改错的一处，务必看完再动。</b></p>
 *
 * <p>原版 {@code LivingEntity#actuallyHurt} 里抗性提升的算法（字节码实证）：</p>
 *
 * <pre>
 *   i = (getAmplifier() + 1) * 5;     // 每级 5 点
 *   j = 25 - i;                       // 25 点封顶
 *   amount = amount * j / 25.0F;
 * </pre>
 *
 * <table border="1">
 *   <caption>amplifier → 减伤比例</caption>
 *   <tr><th>amplifier</th><th>显示等级</th><th>(amp+1)×5</th><th>25−i</th><th>剩余伤害</th><th>减伤</th></tr>
 *   <tr><td>0</td><td>抗性提升 I</td><td>5</td><td>20</td><td>80%</td><td>20%</td></tr>
 *   <tr><td>1</td><td>II</td><td>10</td><td>15</td><td>60%</td><td>40%</td></tr>
 *   <tr><td>2</td><td>III</td><td>15</td><td>10</td><td>40%</td><td>60%</td></tr>
 *   <tr><td>3</td><td>IV</td><td>20</td><td>5</td><td>20%</td><td>80%</td></tr>
 *   <tr><td><b>4</b></td><td><b>V</b></td><td><b>25</b></td><td><b>0</b></td><td><b>0%</b></td><td><b>100%</b></td></tr>
 *   <tr><td>≥5</td><td>VI+</td><td>≥30</td><td><b>负数</b></td><td>负数</td><td><b>溢出，危险</b></td></tr>
 * </table>
 *
 * <p>所以文案的「抗性提升 5」对应 <b>amplifier = 4</b>（等级 V），正好 100% 免疫 ——
 * 这正是用户要的「100% 的效果」。</p>
 *
 * <p><b>⚠ 绝对不要写成 amplifier 5</b>：{@code (5+1)*5 = 30}，{@code 25-30 = -5}，
 * 伤害被乘成负数，行为未定义（可能变成治疗）。文案的「5」是<b>等级</b>不是 amplifier。</p>
 *
 * <p><b>持续时间</b>：文案没写，用户 2026-11-17 确认「与主动一致」= 90 秒。</p>
 *
 * <h2>被动：生命为满时攻击力 +4（属性修饰符，2026-11-17 改版）</h2>
 *
 * <p><b>旧实现</b>：把 +4 接在 {@code ArenaBattle#applyChipBuffs} 的 {@code st.atkAtk} 上。
 * 那只影响星斗场结算与面板下发，<b>原版左键近战完全拿不到</b>。</p>
 *
 * <p><b>用户要求</b>（2026-11-17）：「修女被动要原版近战也加的。」所以改成
 * {@link net.minecraft.world.entity.ai.attributes.Attributes#ATTACK_DAMAGE} 上的
 * 属性修饰符，实现见 {@link NunPassiveAttribute}，事件接线见 {@link NunPassiveEvents}。</p>
 *
 * <p>属性一改，三处同时生效：原版近战、星斗场面板（{@code BattleRules.readStats} 读实体属性）、
 * {@code ArenaStats.capture} 的进场快照。原先 {@code ArenaBattle} 的
 * {@code st.atkAtk += rolePassiveAttack(...)} 已随之删除 —— 否则会叠加成 +8。</p>
 *
 * <p>本类保留的是<b>判定逻辑</b>（{@link #isNun}、{@link #isFullHp}）与数值常量
 * {@link #FULL_HP_ATTACK_BONUS}；「什么时候挂/摘」由 {@link NunPassiveEvents} 决定。
 * 旧的 {@code attackBonus(ServerPlayer)} 已删除：接线点去掉后全仓零调用，
 * 留着会成为第二个加法来源。</p>
 *
 * <p><b>「生命为满」的判定</b>：决斗中优先读 {@link ArenaStats} 的虚拟快照
 * （{@code hp >= maxHp}），没快照才读实体血量并留 1e-3 浮点容差 ——
 * 与筹码里「生命 &lt; 50%」那套（{@code ChipAbilities.belowHalfHp}）完全同构，
 * 避免「进场满血但实体血量已被写实」导致判定漂移。</p>
 */
public final class NunSkillAdapter implements RoleSkill {

    /** 修女在 {@code RoleCards.NAMES} 里的编号（1 起算），与 {@code Skills} 的配置键同源 */
    public static final int ROLE_NUN = 2;

    /** 主动 / 潜能效果的持续时间（秒）：60s（1200 tick）。 */
    public static final int DURATION_SECONDS = 60;

    /** 玩家 NBT：修女主动「不被敌对生物锁定」到期 gameTime（long）。 */
    public static final String KEY_UNTARGET_UNTIL = "dice_game_nun_untarget_until";

    /** 开启主动瞬间主动清除周围仇恨的扫描半径（格）。 */
    private static final double AGGRO_CLEAR_RADIUS = 64.0D;

    /**
     * 服务端当前处于修女 60s 隐匿态的玩家 UUID 集合（仅用于 {@code EntityTickEvent.Pre} 空闲零开销短路；
     * 事实真源仍是玩家 NBT {@link #KEY_UNTARGET_UNTIL}）。
     */
    private static final Set<UUID> ACTIVE_UNTARGET = ConcurrentHashMap.newKeySet();

    /**
     * 潜能「抗性提升 5」的 amplifier —— <b>4 = 等级 V = (4+1)×5 = 25 点 = 100% 减伤</b>。
     *
     * <p>⚠ 改成 5 会溢出成负数伤害，见类注释的公式表。</p>
     */
    public static final int RESISTANCE_AMPLIFIER = 4;

    /** 被动：生命为满时的攻击力加成 */
    public static final int FULL_HP_ATTACK_BONUS = 4;

    @Override
    public boolean onActive(ServerPlayer player) {
        int ticks = DURATION_SECONDS * 20;
        long now = player.level().getGameTime();

        // 主动：60s 敌对生物（含被激怒中立生物）不再锁定修女，完全移除旧版隐身效果。
        player.getPersistentData().putLong(KEY_UNTARGET_UNTIL, now + ticks);
        ACTIVE_UNTARGET.add(player.getUUID());
        clearAggroAround(player, AGGRO_CLEAR_RADIUS);

        // 潜能突破：开启技能时额外获得 60s 抗性提升 V（= amplifier 4 = 100% 减伤）
        boolean potential = RoleState.potential(player);
        if (potential) {
            player.addEffect(new MobEffectInstance(
                    MobEffects.DAMAGE_RESISTANCE, ticks, RESISTANCE_AMPLIFIER, false, true, true));
        }

        // 筹码「特斯拉线圈」「技术涌流」等按「真的放出技能」触发（S2_SKILL_CAST）。
        // 修女没有目标，target 传 null，与 FoxSkillAdapter / LandladySkillAdapter 一致。
        ChipEngine.dispatchSkillCast(player, null);

        // 效果已经落地 → 写冷却（§162：确认生效才扣冷却；内部自动 push 同步快捷栏右侧黄圆倒计时）
        int cd = Math.max(1, Skills.cooldownOf(ROLE_NUN));
        RoleSkills.startCooldown(player, cd * 20, cd * 20);

        DiceGameMod.LOGGER.info("[技能] 修女 {} 主动：不被敌对生物锁定 {}s{}（冷却 {}s）",
                player.getName().getString(), DURATION_SECONDS,
                potential ? " + 抗性提升 V（amplifier 4，100% 减伤）" : "（未突破，无抗性）", cd);
        return true;
    }

    // ------------------------------------------------------------------
    // 主动：60s 不被敌对生物锁定（状态查询 / HUD 倒计时 / 清理 / 清仇恨）
    // ------------------------------------------------------------------

    /** 是否存在任意处于修女 60s 隐匿态的玩家（供 EntityTickEvent 空闲零开销短路）。 */
    public static boolean hasAnyActiveUntarget() {
        return !ACTIVE_UNTARGET.isEmpty();
    }

    /** 玩家是否处于修女主动「不被敌对生物锁定」持续期间（到期惰性自清）。 */
    public static boolean isUntargetable(LivingEntity entity) {
        if (!(entity instanceof ServerPlayer player) || !player.isAlive()) {
            return false;
        }
        if (!isNun(player)) {
            if (player.getPersistentData().contains(KEY_UNTARGET_UNTIL)) {
                player.getPersistentData().remove(KEY_UNTARGET_UNTIL);
            }
            ACTIVE_UNTARGET.remove(player.getUUID());
            return false;
        }
        long until = player.getPersistentData().getLong(KEY_UNTARGET_UNTIL);
        if (until <= 0L) {
            ACTIVE_UNTARGET.remove(player.getUUID());
            return false;
        }
        long now = player.level().getGameTime();
        if (until <= now) {
            player.getPersistentData().remove(KEY_UNTARGET_UNTIL);
            ACTIVE_UNTARGET.remove(player.getUUID());
            return false;
        }
        ACTIVE_UNTARGET.add(player.getUUID());
        return true;
    }

    /** 返回修女主动剩余 tick（未开启 / 已过期 / 未装备修女返回 0）。 */
    public static int activeRemainingTicks(ServerPlayer player) {
        if (player == null || !isNun(player)) {
            return 0;
        }
        long until = player.getPersistentData().getLong(KEY_UNTARGET_UNTIL);
        if (until <= 0L) {
            return 0;
        }
        long now = player.level().getGameTime();
        if (until <= now) {
            player.getPersistentData().remove(KEY_UNTARGET_UNTIL);
            ACTIVE_UNTARGET.remove(player.getUUID());
            return 0;
        }
        return (int) Math.min(Integer.MAX_VALUE, until - now);
    }

    /**
     * 供 {@code RoleSkills#computeDur}（case 2）读取快捷栏右侧黄色圆环倒计时：
     * 返回 {@code {剩余 tick, 总时长 tick}}；未激活时返回 {@code {0, 0}}。
     */
    public static int[] activeDurationForHud(ServerPlayer player) {
        int remain = activeRemainingTicks(player);
        if (remain <= 0) {
            return new int[]{0, 0};
        }
        return new int[]{remain, DURATION_SECONDS * 20};
    }

    /**
     * 立即清理修女主动隐匿状态并同步客户端黄圆（死亡 / 卸卡 / 换卡调用）。
     *
     * <p>幂等：原本未处于激活态时只做轻清理，不额外推包。</p>
     */
    public static void clearActiveState(ServerPlayer player) {
        if (player == null) {
            return;
        }
        boolean had = player.getPersistentData().contains(KEY_UNTARGET_UNTIL);
        player.getPersistentData().remove(KEY_UNTARGET_UNTIL);
        ACTIVE_UNTARGET.remove(player.getUUID());
        if (had) {
            RoleSkills.push(player);
        }
    }

    /** 登录时根据 NBT 恢复内存活跃标记（已过期则清 NBT）。 */
    public static void syncActiveFlagOnLogin(ServerPlayer player) {
        if (player == null) {
            return;
        }
        if (activeRemainingTicks(player) > 0) {
            ACTIVE_UNTARGET.add(player.getUUID());
        } else {
            ACTIVE_UNTARGET.remove(player.getUUID());
        }
    }

    /** 玩家登出时移出内存活跃集（不删 NBT，以便重登继续剩余时间）。 */
    public static void onPlayerLogout(UUID uuid) {
        if (uuid != null) {
            ACTIVE_UNTARGET.remove(uuid);
        }
    }

    /** 停服清理内存活跃集。 */
    public static void clearAllActiveMemory() {
        ACTIVE_UNTARGET.clear();
    }

    /** 开启主动瞬间：扫描周围指定半径内所有 Mob，立刻清除以修女为目标的仇恨与攻击记忆。 */
    public static void clearAggroAround(ServerPlayer player, double radius) {
        if (player == null || !(player.level() instanceof ServerLevel level)) {
            return;
        }
        for (Mob mob : level.getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(radius))) {
            clearMobAggroIfTargeting(mob, player);
        }
    }

    /**
     * 若 {@code mob} 当前仇恨 / 激怒目标 / 攻击记忆指向处于隐匿态的玩家（或指定的 {@code specific}），
     * 执行四层清仇恨：清空 target 并停掉运行中的 {@link TargetGoal}、清除 {@link NeutralMob} 怒气、
     * 清除 {@code lastHurtByMob/Player}、清除 {@link Brain} 的 {@code ATTACK_TARGET}/{@code ANGRY_AT} 记忆。
     */
    public static void clearMobAggroIfTargeting(Mob mob, ServerPlayer specific) {
        if (mob == null || !(mob.level() instanceof ServerLevel level)) {
            return;
        }
        LivingEntity curTarget = mob.getTarget();
        if (matchesProtected(curTarget, specific)) {
            mob.setTarget(null);
            stopRunningTargetGoals(mob);
        }
        if (mob instanceof NeutralMob neutral) {
            UUID angerId = neutral.getPersistentAngerTarget();
            if (angerId != null) {
                var angerTarget = level.getEntity(angerId);
                if (matchesProtected(angerTarget, specific)) {
                    neutral.stopBeingAngry();
                }
            }
        }
        LivingEntity lastHurt = mob.getLastHurtByMob();
        if (matchesProtected(lastHurt, specific)) {
            mob.setLastHurtByMob(null);
            mob.setLastHurtByPlayer(null);
        }
        clearBrainAggro(mob, level, specific);
    }

    private static boolean matchesProtected(net.minecraft.world.entity.Entity e, ServerPlayer specific) {
        if (e == null) {
            return false;
        }
        if (specific != null) {
            return e == specific;
        }
        return e instanceof LivingEntity le && isUntargetable(le);
    }

    private static void stopRunningTargetGoals(Mob mob) {
        if (mob.targetSelector == null) {
            return;
        }
        for (WrappedGoal wrapped : mob.targetSelector.getAvailableGoals()) {
            if (wrapped.isRunning() && wrapped.getGoal() instanceof TargetGoal targetGoal) {
                targetGoal.stop();
            }
        }
    }

    private static void clearBrainAggro(Mob mob, ServerLevel level, ServerPlayer specific) {
        Brain<?> brain = mob.getBrain();
        if (brain == null) {
            return;
        }
        if (brain.hasMemoryValue(MemoryModuleType.ATTACK_TARGET)) {
            var opt = brain.getMemory(MemoryModuleType.ATTACK_TARGET);
            if (opt.isPresent() && matchesProtected(opt.get(), specific)) {
                brain.eraseMemory(MemoryModuleType.ATTACK_TARGET);
            }
        }
        if (brain.hasMemoryValue(MemoryModuleType.ANGRY_AT)) {
            var opt = brain.getMemory(MemoryModuleType.ANGRY_AT);
            if (opt.isPresent()) {
                var entity = level.getEntity(opt.get());
                if (matchesProtected(entity, specific)) {
                    brain.eraseMemory(MemoryModuleType.ANGRY_AT);
                }
            }
        }
        if (brain.hasMemoryValue(MemoryModuleType.HURT_BY_ENTITY)) {
            var opt = brain.getMemory(MemoryModuleType.HURT_BY_ENTITY);
            if (opt.isPresent() && matchesProtected(opt.get(), specific)) {
                brain.eraseMemory(MemoryModuleType.HURT_BY_ENTITY);
            }
        }
    }

    // ------------------------------------------------------------------
    // 被动：生命为满时攻击力 +4
    //   挂/摘由 NunPassiveEvents 驱动，属性写入在 NunPassiveAttribute。
    //   本类只保留判定（isNun / isFullHp）与数值常量。
    // ------------------------------------------------------------------

    /** 这个玩家当前装备的是不是修女（role_02）的技能卡。 */
    public static boolean isNun(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_NUN;
    }

    /**
     * 生命是否已满。
     *
     * <p>决斗中优先读 {@link ArenaStats} 的虚拟快照 —— 那才是本场结算真正认的那份；
     * 直接读实体血量会和 {@code BattleRules.readStats()} 的口径漂移
     * （与 {@code ChipAbilities.belowHalfHp} 的处理方式一致）。</p>
     *
     * <p>非决斗状态读实体血量，留 {@code 1.0E-3} 的浮点容差：
     * 血量是 {@code float}，治疗/自然恢复后可能出现 {@code 19.999} 对 {@code 20.0}，
     * 严格 {@code >=} 会偶发判成「不满」。</p>
     */
    public static boolean isFullHp(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        ArenaStats.Vitals vitals = ArenaStats.get(player);
        if (vitals != null && vitals.maxHp > 0) {
            return vitals.hp >= vitals.maxHp;
        }
        return player.getHealth() >= player.getMaxHealth() - 1.0E-3F;
    }
}
