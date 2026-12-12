package com.besson.dice_game.data.role;

import com.besson.dice_game.util.Notify;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.chip.layer.ChipLayerSync;
import com.besson.dice_game.combat.ArenaBattle;
import com.besson.dice_game.combat.ArenaBattles;
import com.besson.dice_game.combat.ArenaDamage;
import com.besson.dice_game.combat.ArenaTargets;
import com.besson.dice_game.combat.CombatCooldowns;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.RoleSeals;
import com.besson.dice_game.data.RoleState;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * role_07 垃圾桶：三层技能全实装（2026-11-23 按用户新需求改版）。
 *
 * <h2>新需求（2026-11-23）</h2>
 *
 * <pre>
 * 主动：选择 7 米内所有生物（含玩家），参考原版青蛙 ShootTongue 的拉取速度 / 方式与动画
 *      （音效 SoundEvents.FROG_TONGUE + Pose.USING_TONGUE + 拉取向量），
 *      将目标拉取至自身位置并固定造成 5 星斗伤害（不执行 remove(KILLED) 吞噬）。
 * 被动：使用星斗伤害击杀生物时，使主动技能冷却 -30s。
 * 潜能：每使用主动技能击杀 2 个目标，使自身攻击力永久 +1%；
 *      主动技能未击杀目标时，立刻发起一次不计入冷却的决斗，此次决斗击杀计入主动技能击杀。
 * </pre>
 *
 * <h2>原版青蛙参考（{@code net.minecraft.world.entity.animal.frog.ShootTongue}）</h2>
 *
 * <ul>
 *   <li>拉取向量：{@code target.setDeltaMovement(target.position().vectorTo(frog.position()).normalize().scale(0.75))}
 *       → 本类 {@link #TONGUE_PULL_SPEED} = 0.75（{@code EATING_MOVEMENT_FACTOR}）。</li>
 *   <li>音效：{@code level.playSound(null, caster, FROG_TONGUE, SoundSource.NEUTRAL, 2.0F, 1.0F)}。</li>
 *   <li>姿势：{@code Pose.USING_TONGUE}（青蛙玩家没有原版青蛙模型，故只借姿势 + 粒子线表现伸舌）。</li>
 *   <li><b>不吞噬</b>：原版在 {@code eatEntity} 里 {@code entity.remove(RemovalReason.KILLED)}，
 *       本实装<b>不执行</b>，伤害只走星斗伤害出口 {@link ArenaDamage#apply}。</li>
 * </ul>
 *
 * <h2>击杀归因（由 {@link ArenaDamage#apply} 回调）</h2>
 *
 * <p>主动技能现在一次拉多个目标，所以「主动击杀标记」从单个 UUID 改成<b>UUID 集合</b>
 * （逗号分隔存施法者 persistentData + 到期 gameTime）。命中即从集合里摘掉那一个 UUID，
 * 一次主动对同一目标只认一次击杀。</p>
 *
 * <p>潜能决斗击杀：开决斗时写 {@link #KEY_DUEL_ACTIVE_UNTIL}，之后「决斗中（{@code wasDueling}）
 * 且标记未过期」的星斗击杀一律算主动技能击杀。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class TrashCanSkillAdapter implements RoleSkill {

    /** 垃圾桶在 {@code RoleCards.NAMES} 里的编号（<b>1 起算</b>）。 */
    public static final int ROLE_TRASH_CAN = 7;

    /** 主动半径（米）：用户 2026-11-23「7 米内所有生物（含玩家）」。 */
    public static final double RANGE_METERS = 7.0D;
    private static final double RANGE_SQR = RANGE_METERS * RANGE_METERS;

    /** 主动造成的星斗伤害（文案「固定 5 星斗伤害」）。 */
    public static final int ACTIVE_DAMAGE = 5;

    /** 原版青蛙伸舌的拉取速度（{@code ShootTongue.EATING_MOVEMENT_FACTOR} = 0.75 格/tick）。 */
    public static final double TONGUE_PULL_SPEED = 0.75D;

    /** 拉到身边（水平距离 ≤ 此值）即结算伤害。 */
    public static final double ARRIVE_DISTANCE = 1.0D;

    /** 拉取最长持续时间（tick）：到点无论拉没拉到都结算伤害，结束拉拽。 */
    public static final int PULL_MAX_TICKS = 20;

    /** 伸舌姿势（{@code Pose.USING_TONGUE}）保持时长（tick），参考原版 CATCH(6)+EAT(10) 动画。 */
    public static final int TONGUE_POSE_TICKS = 10;

    /** 被动：星斗伤害击杀时主动技能冷却减少量（用户 2026-11-23：-30s = 600 tick）。 */
    public static final long KILL_COOLDOWN_CUT_TICKS = 30L * 20L;

    /** 潜能：每多少次主动技能击杀发一次「攻击力永久 +1%」（用户 2026-11-23：2 个目标）。 */
    public static final int POTENTIAL_KILLS_PER_STEP = 2;

    /** 潜能：每次发放的攻击力永久加成（1% = 0.01）。 */
    public static final double POTENTIAL_ATTACK_PERCENT_PER_STEP = 0.01D;

    /** 潜能决斗的「击杀算主动击杀」标记有效期（tick，兜底防残留）。 */
    public static final long DUEL_ACTIVE_WINDOW_TICKS = 6000L;

    // 施法者 NBT：主动技能本次命中的目标 UUID 集合（逗号分隔，击杀归因用）
    private static final String KEY_ACTIVE_MARK_UUIDS = "dice_game_trash_active_uuids";
    // 施法者 NBT：上述标记的到期 gameTime（40 tick 冗余防跨 tick 结算）
    private static final String KEY_ACTIVE_MARK_UNTIL = "dice_game_trash_active_until";
    // 施法者 NBT：潜能决斗「击杀算主动击杀」的到期 gameTime
    private static final String KEY_DUEL_ACTIVE_UNTIL = "dice_game_trash_duel_active_until";

    /** 潜能：攻击力永久 +1% 的累计「步数」（存技能卡，跟随卡）。 */
    public static final String KEY_TRASH_ATK_PCT = "trash_atk_pct";

    /** 正在被舌头拉拽的目标：目标 UUID → 拉拽状态。 */
    private static final Map<UUID, TonguePull> PULLS = new ConcurrentHashMap<>();

    /** 正在结算的一次主动（施法者 UUID → 状态）。 */
    private static final Map<UUID, CastState> CASTS = new ConcurrentHashMap<>();

    /** 伸舌姿势到期时刻（施法者 UUID → gameTime）。 */
    private static final Map<UUID, Long> POSE_UNTIL = new ConcurrentHashMap<>();

    /** 一个目标被舌头拉拽的状态（仅存维度 ResourceKey，不强引用 ServerLevel）。 */
    private static final class TonguePull {
        final UUID caster;
        final UUID victim;
        final ResourceKey<Level> dimension;
        final long until;

        TonguePull(UUID caster, UUID victim, ResourceKey<Level> dimension, long until) {
            this.caster = caster;
            this.victim = victim;
            this.dimension = dimension;
            this.until = until;
        }
    }

    /** 一次主动技能的结算状态（本次击杀数 + 是否还有目标没结算）。 */
    private static final class CastState {
        int kills;
        int pending;
        /** 最后一个仍存活的目标（潜能「未击杀 → 立刻决斗」用）。 */
        UUID survivor;

        CastState(int pending) {
            this.pending = pending;
        }
    }

    @Override
    public boolean onActive(ServerPlayer player) {
        if (player == null || !(player.level() instanceof ServerLevel level)) {
            return false;
        }
        long now = level.getGameTime();
        // ① 候选 = 7 米内所有可伤害生物（含玩家），不含自己与保护目标。
        List<LivingEntity> targets = new ArrayList<>(level.getEntitiesOfClass(
                LivingEntity.class, player.getBoundingBox().inflate(RANGE_METERS),
                e -> e != player && ArenaTargets.isHarmableBy(player, e, false)
                        && e.distanceToSqr(player) <= RANGE_SQR));
        if (targets.isEmpty()) {
            Notify.to(player, "notice.dice_game.no_target_nearby", 0xFFFF7A7A);
            return true;   // 已实装但条件不满足：不扣冷却、不弹「尚未实装」
        }

        // ② 原版青蛙伸舌：音效 + Pose.USING_TONGUE。
        level.playSound(null, player, SoundEvents.FROG_TONGUE, SoundSource.NEUTRAL, 2.0F, 1.0F);
        player.setForcedPose(Pose.USING_TONGUE);
        POSE_UNTIL.put(player.getUUID(), now + TONGUE_POSE_TICKS);

        // ③ 逐个目标按原版 ShootTongue 的拉取向量起手，并登记拉拽（每 tick 维持直到拉到身边）。
        // 若施法者已有未结清的旧一次主动，先清理旧条防残留；覆盖他人拉拽时递减旧 CastState.pending 防 CASTS 泄漏。
        UUID casterId = player.getUUID();
        if (CASTS.remove(casterId) != null) {
            PULLS.entrySet().removeIf(entry -> casterId.equals(entry.getValue().caster));
        }
        CastState st = new CastState(targets.size());
        CASTS.put(casterId, st);
        MinecraftServer server = level.getServer();
        for (LivingEntity t : targets) {
            Vec3 toCaster = t.position().vectorTo(player.position());
            if (toCaster.lengthSqr() > 1.0E-6D) {
                t.setDeltaMovement(toCaster.normalize().scale(TONGUE_PULL_SPEED));
            }
            t.hurtMarked = true;
            t.fallDistance = 0.0F;
            TonguePull prevPull = PULLS.put(t.getUUID(), new TonguePull(casterId, t.getUUID(),
                    level.dimension(), now + PULL_MAX_TICKS));
            if (prevPull != null) {
                decrementPending(prevPull.caster, server);
            }
            st.survivor = t.getUUID();
            tongueLine(level, player, t);
        }
        // 新一次主动：清掉上一次的击杀归因残留
        clearActiveMarks(player);

        // ④ 筹码 S2「释放技能」阶段（排 startCooldown 之前）。
        ChipEngine.dispatchSkillCast(player, null);

        // ⑤ 写主动冷却。
        int cd = Math.max(1, Skills.cooldownOf(ROLE_TRASH_CAN));
        RoleSkills.startCooldown(player, cd * 20, cd * 20);

        DiceGameMod.LOGGER.info("[技能] 垃圾桶 {} 主动：伸舌拉取 {} 个目标（7 米内），拉到身边后各造成 {} 星斗伤害（冷却 {}s）",
                player.getName().getString(), targets.size(), ACTIVE_DAMAGE, cd);
        return true;
    }

    // ------------------------------------------------------------------
    // 伸舌拉拽：每 tick 推进（拉取向量照原版 ShootTongue）
    // ------------------------------------------------------------------

    /** 沿「施法者眼睛 → 目标」撒一条原版粒子线，充当舌头视觉（无原版青蛙模型时的替代表现）。 */
    private static void tongueLine(ServerLevel level, ServerPlayer caster, LivingEntity victim) {
        Vec3 from = caster.getEyePosition();
        Vec3 to = victim.position().add(0.0D, victim.getEyeHeight() * 0.5D, 0.0D);
        Vec3 diff = to.subtract(from);
        int steps = Math.max(2, (int) Math.ceil(diff.length() * 2.0D));
        for (int i = 0; i <= steps; i++) {
            Vec3 p = from.add(diff.scale(i / (double) steps));
            level.sendParticles(ParticleTypes.END_ROD, p.x, p.y, p.z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
        }
    }

    /**
     * 每 tick：把还没拉到身边的目标继续往施法者身边拉（向量口径照原版
     * {@code ShootTongue}：目标 → 施法者，归一化 × {@link #TONGUE_PULL_SPEED}），
     * 拉到身边（或超时）时造成固定 {@link #ACTIVE_DAMAGE} 星斗伤害。
     */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (PULLS.isEmpty() && POSE_UNTIL.isEmpty()) {
            return;
        }
        long now = event.getServer().overworld().getGameTime();

        // 伸舌姿势到期 → 复位（原版 stop() 里 setPose(STANDING)）
        var poseIt = POSE_UNTIL.entrySet().iterator();
        while (poseIt.hasNext()) {
            var e = poseIt.next();
            if (now >= e.getValue()) {
                ServerPlayer sp = event.getServer().getPlayerList().getPlayer(e.getKey());
                if (sp != null) {
                    sp.setForcedPose(null);
                }
                poseIt.remove();
            }
        }

        MinecraftServer server = event.getServer();
        var it = PULLS.entrySet().iterator();
        while (it.hasNext()) {
            TonguePull pull = it.next().getValue();
            ServerLevel level = server.getLevel(pull.dimension);
            ServerPlayer caster = server.getPlayerList().getPlayer(pull.caster);
            Entity ve = level == null ? null : level.getEntity(pull.victim);
            boolean invalid = level == null || caster == null || caster.isRemoved() || !caster.isAlive()
                    || !(ve instanceof LivingEntity victim) || victim.level() != level
                    || !ArenaTargets.isHarmableBy(caster, victim, false);
            if (invalid) {
                it.remove();
                settleOne(caster, pull, false, false);
                continue;
            }
            LivingEntity victim = (LivingEntity) ve;
            Vec3 toCaster = victim.position().vectorTo(caster.position());
            boolean arrived = toCaster.horizontalDistance() <= ARRIVE_DISTANCE || now >= pull.until;
            if (!arrived) {
                // 未到身边：每 tick 维持原版拉取速度。
                if (toCaster.lengthSqr() > 1.0E-6D) {
                    victim.setDeltaMovement(toCaster.normalize().scale(TONGUE_PULL_SPEED));
                    victim.hurtMarked = true;
                }
                continue;
            }
            it.remove();
            // ★ 拉到身边：固定 5 星斗伤害（唯一出口 ArenaDamage），不执行原版的 remove(KILLED) 吞噬。
            markActiveTarget(caster, victim);
            ArenaDamage.apply(victim, caster, ACTIVE_DAMAGE);
            settleOne(caster, pull, !victim.isAlive(), true);
        }
    }

    /** 覆盖或目标离线时递减旧 CastState.pending，防止 CASTS 泄漏。 */
    private static void decrementPending(UUID casterId, MinecraftServer server) {
        if (casterId == null) {
            return;
        }
        CastState old = CASTS.get(casterId);
        if (old == null) {
            return;
        }
        old.pending--;
        if (old.pending <= 0) {
            CASTS.remove(casterId);
            if (server != null) {
                ServerPlayer oldCaster = server.getPlayerList().getPlayer(casterId);
                if (oldCaster != null) {
                    clearActiveMarks(oldCaster);
                }
            }
        }
    }

    /** 玩家登出：复位强制伸舌姿势并清理关联拉拽/结算状态。 */
    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        UUID id = player.getUUID();
        if (POSE_UNTIL.remove(id) != null) {
            player.setForcedPose(null);
        }
        CASTS.remove(id);
        PULLS.entrySet().removeIf(entry -> id.equals(entry.getValue().caster));
        TonguePull asVictim = PULLS.remove(id);
        if (asVictim != null) {
            decrementPending(asVictim.caster, player.getServer());
        }
    }

    /** 停服：全量清理内存状态。 */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        PULLS.clear();
        CASTS.clear();
        POSE_UNTIL.clear();
    }

    /** 结算完一个目标：记击杀数，全部结算完时收尾（潜能未击杀 → 立刻决斗）。 */
    private static void settleOne(ServerPlayer caster, TonguePull pull, boolean killed, boolean recordSurvivor) {
        if (caster == null) {
            CASTS.remove(pull.caster);
            return;
        }
        CastState st = CASTS.get(caster.getUUID());
        if (st == null) {
            return;
        }
        st.pending--;
        if (killed) {
            st.kills++;
        } else if (recordSurvivor) {
            st.survivor = pull.victim;
        }
        if (st.pending > 0) {
            return;
        }
        CASTS.remove(caster.getUUID());
        clearActiveMarks(caster);
        DiceGameMod.LOGGER.info("[技能] 垃圾桶 {} 主动结算完成：击杀 {} 个目标", caster.getName().getString(), st.kills);
        // 潜能：主动技能未击杀任何目标 → 立刻发起一次不计入冷却的决斗。
        if (st.kills > 0 || !RoleState.potential(caster) || st.survivor == null) {
            return;
        }
        if (!(caster.level() instanceof ServerLevel level)) {
            return;
        }
        Entity e = level.getEntity(st.survivor);
        if (!(e instanceof LivingEntity target) || target == caster
                || !ArenaTargets.isHarmableBy(caster, target, false)
                || ArenaTargets.isEngageBlocked(target)) {
            return;
        }
        // 「不计入冷却」：清掉与该目标之间已有的决斗冷却，且开战后不写新冷却。
        CombatCooldowns.skip(caster.getUUID(), target.getUUID());
        ArenaBattle battle = ArenaBattles.start(caster, target);
        if (battle == null) {
            DiceGameMod.LOGGER.info("[技能] 垃圾桶 {} 潜能：主动未击杀，尝试对 {} 立刻决斗被拒",
                    caster.getName().getString(), target.getName().getString());
            return;
        }
        battle.markSkillInitiated(ROLE_TRASH_CAN);
        caster.getPersistentData().putLong(KEY_DUEL_ACTIVE_UNTIL,
                level.getGameTime() + DUEL_ACTIVE_WINDOW_TICKS);
        DiceGameMod.LOGGER.info("[技能] 垃圾桶 {} 潜能：主动未击杀 → 对 {} 立刻发起决斗（不计冷却，击杀计入主动击杀）",
                caster.getName().getString(), target.getName().getString());
    }

    // ------------------------------------------------------------------
    // 击杀归因（由 ArenaDamage#apply 回调）
    // ------------------------------------------------------------------

    /** 把目标加进「本次主动命中集合」（UUID 逗号分隔 + 到期 gameTime）。 */
    private static void markActiveTarget(ServerPlayer caster, LivingEntity target) {
        var data = caster.getPersistentData();
        String cur = data.getString(KEY_ACTIVE_MARK_UUIDS);
        String uuid = target.getUUID().toString();
        data.putString(KEY_ACTIVE_MARK_UUIDS, cur.isEmpty() ? uuid : cur + "," + uuid);
        data.putLong(KEY_ACTIVE_MARK_UNTIL, caster.level().getGameTime() + 40L);
    }

    /** 清掉本次主动的命中标记。 */
    private static void clearActiveMarks(ServerPlayer caster) {
        var data = caster.getPersistentData();
        data.remove(KEY_ACTIVE_MARK_UUIDS);
        data.remove(KEY_ACTIVE_MARK_UNTIL);
    }

    /**
     * 这次击杀是不是主动技能造成的：命中集合里有它就摘掉并返回 true（一次主动对同一目标只认一次）。
     */
    private static boolean consumeActiveMark(ServerPlayer killer, LivingEntity dead) {
        var data = killer.getPersistentData();
        String marked = data.getString(KEY_ACTIVE_MARK_UUIDS);
        if (marked.isEmpty()) {
            return false;
        }
        long now = killer.level().getGameTime();
        long until = data.getLong(KEY_ACTIVE_MARK_UNTIL);
        String uuid = dead.getUUID().toString();
        boolean hit = false;
        List<String> keep = new ArrayList<>();
        for (String part : marked.split(",")) {
            String id = part.trim();
            if (id.isEmpty()) {
                continue;
            }
            if (!hit && now <= until && id.equals(uuid)) {
                hit = true;   // 命中即消费（不保留）
            } else {
                keep.add(id);
            }
        }
        if (keep.isEmpty()) {
            data.remove(KEY_ACTIVE_MARK_UUIDS);
            data.remove(KEY_ACTIVE_MARK_UNTIL);
        } else {
            data.putString(KEY_ACTIVE_MARK_UUIDS, String.join(",", keep));
        }
        return hit;
    }

    /** 这个玩家当前装备的是不是垃圾桶（role_07）的技能卡。 */
    public static boolean isTrashCan(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_TRASH_CAN;
    }

    /**
     * 星斗伤害击杀回调 —— <b>由 {@link ArenaDamage#apply} 在 {@code hurt()} 之后调用</b>。
     *
     * <ol>
     *   <li><b>被动</b>：星斗伤害击杀 → 主动技能冷却 -{@value #KILL_COOLDOWN_CUT_TICKS} tick（30s，
     *       剩余不足 30s 则归 0）。</li>
     *   <li><b>潜能</b>：本次是主动技能击杀（含潜能决斗里的击杀）→ 记 1 次；
     *       每满 {@link #POTENTIAL_KILLS_PER_STEP} 次 → 自身攻击力永久 +1%。</li>
     * </ol>
     *
     * @param killer     造成星斗伤害的玩家（非 null）
     * @param dead       被击杀的目标
     * @param wasDueling 击杀发生时（{@code hurt()} 之前）击杀者是否在决斗中
     */
    public static void onStarlightKill(ServerPlayer killer, LivingEntity dead, boolean wasDueling) {
        if (!isTrashCan(killer) || dead == null) {
            return;
        }
        var data = killer.getPersistentData();
        long now = killer.level().getGameTime();

        // 本次击杀是否算「主动技能击杀」：① 主动命中标记；② 潜能决斗（标记未过期）里的击杀。
        boolean activeKill = consumeActiveMark(killer, dead);
        if (!activeKill && wasDueling && RoleState.potential(killer)) {
            long duelUntil = data.getLong(KEY_DUEL_ACTIVE_UNTIL);
            if (duelUntil > now) {
                activeKill = true;
            }
        }

        // 被动：星斗伤害击杀 → 主动技能冷却 -30s（只在真在冷却时减，不早于现在）。
        if (RoleSkills.isCooling(killer)) {
            long due = data.getLong("dice_game_skill_cd");
            long newDue = Math.max(now, due - KILL_COOLDOWN_CUT_TICKS);
            data.putLong("dice_game_skill_cd", newDue);
            RoleSkills.push(killer);
            DiceGameMod.LOGGER.info("[技能] 垃圾桶 {} 被动：星斗击杀 {} → 主动冷却 -{}s（{} → {}）",
                    killer.getName().getString(), dead.getName().getString(),
                    KILL_COOLDOWN_CUT_TICKS / 20, due, newDue);
        }

        // 潜能：每 2 次主动技能击杀 → 攻击力永久 +1%。
        if (activeKill && RoleState.potential(killer)) {
            addActiveKillProgress(killer);
        }
    }

    /**
     * 潜能：主动技能击杀 +1 进度（复用「废品回收」印记当计数器，上限 {@link #POTENTIAL_KILLS_PER_STEP}）；
     * 满额 → 清空进度并使自身攻击力永久 +1%（存技能卡）。
     */
    private static void addActiveKillProgress(ServerPlayer killer) {
        int progress = RoleSeals.add(killer, RoleSeals.KEY_SCRAP, 1, POTENTIAL_KILLS_PER_STEP);
        ChipLayerSync.push(killer);
        if (progress >= POTENTIAL_KILLS_PER_STEP) {
            RoleSeals.clear(killer, RoleSeals.KEY_SCRAP);
            int steps = RoleSeals.add(killer, KEY_TRASH_ATK_PCT, 1, Integer.MAX_VALUE);
            ChipLayerSync.push(killer);
            // 永久 +1% 存技能卡（KEY_TRASH_ATK_PCT），实际生效挂 ATTACK_DAMAGE 的百分比修饰符上
            // （见 data/RoleBonuses 与本类 permanentAttackPercentBonus），卸卡时 RoleBonuses.clear 会摘掉。
            com.besson.dice_game.data.RoleBonuses.refresh(killer);
            DiceGameMod.LOGGER.info("[技能] 垃圾桶 {} 潜能：主动击杀满 {} 次 → 攻击力永久 +1%（累计 {}%）",
                    killer.getName().getString(), POTENTIAL_KILLS_PER_STEP, steps);
        } else {
            DiceGameMod.LOGGER.info("[技能] 垃圾桶 {} 潜能：主动击杀进度 {}/{}",
                    killer.getName().getString(), progress, POTENTIAL_KILLS_PER_STEP);
        }
    }

    // ------------------------------------------------------------------
    // 读取点：自身永久加成（RoleBonuses#refresh 调用）
    // ------------------------------------------------------------------

    /**
     * 当前「自身伤害永久加成」（{@link RoleSeals#KEY_TRASH_DMG}，旧版每满 3 层废品 +1 的遗留数据）。
     *
     * <p>读取点：{@code data/RoleBonuses#refresh}。非垃圾桶一律返回 0。</p>
     */
    public static int permanentDamageBonus(ServerPlayer player) {
        if (!isTrashCan(player)) {
            return 0;
        }
        return RoleSeals.get(player, RoleSeals.KEY_TRASH_DMG);
    }

    /**
     * 潜能「攻击力永久 +1%」的当前加成比例（每步 {@link #POTENTIAL_ATTACK_PERCENT_PER_STEP}）。
     *
     * <p>读取点：{@code data/RoleBonuses#refresh}（挂成 {@code ATTACK_DAMAGE} 的
     * {@code ADD_MULTIPLIED_TOTAL} 百分比修饰符）。非垃圾桶一律返回 0。</p>
     */
    public static double permanentAttackPercentBonus(ServerPlayer player) {
        if (!isTrashCan(player)) {
            return 0.0D;
        }
        return RoleSeals.get(player, KEY_TRASH_ATK_PCT) * POTENTIAL_ATTACK_PERCENT_PER_STEP;
    }
}
