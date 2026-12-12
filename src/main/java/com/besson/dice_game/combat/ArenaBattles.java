package com.besson.dice_game.combat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.data.role.NetHackerSkillAdapter;
import com.besson.dice_game.net.*;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 星斗场会话登记处。
 *
 * <p>一个玩家同时只能有一场；一个生物同时只能被一个玩家拉入。</p>
 *
 * <p><b>全部由事件驱动，不做每 tick 轮询</b>：死亡 / 实体离开世界 / 下线 / 换维度 /
 * 服务器关闭各挂一个事件，另加一次性定时器兜底（反击轮开始时顺延，不重排成周期任务）。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class ArenaBattles {

    /**
     * 每 tick 一次，但空场立即返回（空闲零开销）。
     *
     * <p><b>为什么不用 MinecraftServer.tell(TickTask) 做超时</b>：
     * TickTask 的倒计时是「每次被 pollTask 拉取就减 1」，而
     * {@code waitUntilNextTick() → runAllTasks()} 会在一轮里反复 poll 直到队列为空。
     * 一旦回调在「还没到期」时又排一个新 TickTask，队列就永远不空 →
     * runAllTasks() 不返回 → 主循环卡在等待阶段，TPS 掉到 1~2。
     * （2026-10-27 spark 采样：scheduleTimeout 占服务端线程 54%）</p>
     */
    /** 仇恨清扫节流计数 */
    private static int aggroTicks;

    /** 空闲自停：没有决斗时连 tick 回调都直接 return */
    private static final com.besson.dice_game.util.TickGate GATE =
            new com.besson.dice_game.util.TickGate("arena-battles");

    /**
     * 反击触发距离（米）：<b>伤害来源实体距离自身 ≤ 2.0 米</b>即判定触发反击
     * （免疫此次伤害 + 消耗 1 层反击 + 拉入星斗场，玩家作为守方）。
     *
     * <p>旧口径要求「直接近战」，现在改为按来源实体距离判定。</p>
     */
    public static final double COUNTER_TRIGGER_RANGE = 2.0D;

    /** 伤害来源实体是否在反击触发距离内（跨维度一律 false）。 */
    public static boolean withinCounterRange(LivingEntity source, LivingEntity victim) {
        if (source == null || victim == null || source == victim) {
            return false;
        }
        if (source.level() != victim.level()) {
            return false;
        }
        return source.distanceTo(victim) <= COUNTER_TRIGGER_RANGE;
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (GATE.asleep()) {
            return;
        }
        if (BY_PLAYER.isEmpty()) {
            GATE.finish(false);
            return;
        }
        int aggroSlot = ++aggroTicks % 20;
        for (ArenaBattle battle : new ArrayList<>(BY_PLAYER.values())) {
            try {
                if (battle.hardExpired()) {
                    battle.cancelPursuitForExit();
                    battle.settleExceptionalExit();
                    end(battle, ArenaBattle.End.TIMEOUT, true, true);
                    continue;
                }
                if (battle.remainingTicks() <= 0L) {
                    DiceGameMod.LOGGER.warn("[星斗场] 会话超时（第 {} 轮，已用 {}ms），强制结束",
                            battle.rounds(), battle.elapsedTicks());
                    end(battle, ArenaBattle.End.TIMEOUT, true);
                    if (battle.ended()) {
                        continue;
                    }
                }
                // 守方迟迟不抉择 → 服务端按防御兜底（客户端不再自己伪造判定）
                if (battle.choiceOverdue()) {
                    battle.forceDefense();
                }
                // 攻方开着设置菜单 / 客户端卡住 → 服务端代掷，别让对面无限等
                if (battle.confirmOverdue()) {
                    battle.autoConfirm();
                }
                battle.tickPresentation(com.besson.dice_game.util.GameClock.now());
                if (battle.ended()) {
                    continue;
                }
                // 已锁定的老目标不会自己消失，定期清一次
                // P2 修复：按会话 sid 错峰清扫仇恨，避免同一 tick 所有对局集中扫生物
                if (Math.floorMod(battle.sid(), 20) == aggroSlot) {
                    battle.refreshAggro();
                }
            } catch (RuntimeException ex) {
                DiceGameMod.LOGGER.error("[星斗场] 会话 tick 异常（sid={}），强制清理并隔离异常场次",
                        battle.sid(), ex);
                forceCleanupBrokenBattle(battle);
            }
        }
        GATE.finish(!BY_PLAYER.isEmpty());
    }

    /** H9：单场 tick 抛异常时的兜底安全清理，确保不拖垮全服其他决斗，也不泄漏冻结与标签。 */
    private static void forceCleanupBrokenBattle(ArenaBattle battle) {
        if (battle == null) {
            return;
        }
        boolean endedCleanly = false;
        try {
            end(battle, ArenaBattle.End.TIMEOUT, true, true, false);
            endedCleanly = true;
        } catch (RuntimeException cleanupEx) {
            DiceGameMod.LOGGER.error("[星斗场] 异常会话 end() 收尾失败（sid={}），执行底层兜底释放",
                    battle.sid(), cleanupEx);
        } finally {
            ServerPlayer p = battle.player();
            LivingEntity t = battle.target();
            ServerPlayer d = battle.defenderPlayer();
            if (p != null) {
                BY_PLAYER.remove(p.getUUID(), battle);
            }
            if (t != null) {
                BY_TARGET.remove(t.getUUID(), battle);
            }
            java.util.List<UUID> ids = new ArrayList<>(3);
            if (p != null) {
                ids.add(p.getUUID());
            }
            if (t != null) {
                ids.add(t.getUUID());
            }
            if (d != null && d != t && d != p) {
                ids.add(d.getUUID());
            }
            net.minecraft.server.level.ServerLevel fallbackLevel = p != null ? p.serverLevel()
                    : (t != null && t.level() instanceof net.minecraft.server.level.ServerLevel sl ? sl : null);
            try {
                ArenaFreeze.thawAll(fallbackLevel, ids, ArenaFreeze.EXIT_IMMUNITY_TICKS);
            } catch (RuntimeException ignored) {
                for (UUID id : ids) {
                    ArenaFreeze.clearProtection(id);
                }
            }
            try {
                if (p != null) {
                    ArenaStats.release(p);
                    com.besson.dice_game.combat.duel.DuelTag.unmark(p);
                }
                if (t != null) {
                    ArenaStats.release(t);
                    com.besson.dice_game.combat.duel.DuelTag.unmark(t);
                }
                if (d != null && d != t) {
                    com.besson.dice_game.combat.duel.DuelTag.unmark(d);
                }
            } catch (RuntimeException ignored) {
            }
            if (!endedCleanly) {
                sendCloseIfOnline(p, battle.sid(), ArenaBattle.End.TIMEOUT.label);
                sendCloseIfOnline(d, battle.sid(), ArenaBattle.End.TIMEOUT.label);
            }
        }
    }

    private static final Map<UUID, ArenaBattle> BY_PLAYER = new HashMap<>();
    private static final Map<UUID, ArenaBattle> BY_TARGET = new HashMap<>();

    /** #1：星斗场退出后 3 秒（60 tick）重入禁令（玩家 UUID → 到期 gameTime）。 */
    public static final long REENTRY_COOLDOWN_TICKS = 60L;
    /** 独立存储（不挂 SessionSweeper），确保断线重登不提前清除，仅死亡重生/停服/自然到期清除。 */
    private static final Map<UUID, Long> REENTRY_UNTIL = new java.util.concurrent.ConcurrentHashMap<>();
    private static final int REENTRY_PURGE_THRESHOLD = 256;

    /** 玩家是否处于星斗场退出后的 3 秒重入禁令期内。 */
    public static boolean isInReentryCooldown(UUID playerId) {
        return reentryCooldownRemainingTicks(playerId) > 0;
    }

    /** 玩家距离解除星斗场重入禁令的剩余 tick（0 = 已解除）。 */
    public static int reentryCooldownRemainingTicks(UUID playerId) {
        if (playerId == null) {
            return 0;
        }
        Long until = REENTRY_UNTIL.get(playerId);
        if (until == null) {
            return 0;
        }
        long left = until - com.besson.dice_game.util.GameClock.now();
        if (left <= 0L) {
            REENTRY_UNTIL.remove(playerId, until);
            return 0;
        }
        return (int) Math.min(Integer.MAX_VALUE, left);
    }

    private static void grantReentryCooldown(ServerPlayer player) {
        if (player == null || player.isDeadOrDying() || !player.isAlive()) {
            return;
        }
        long now = com.besson.dice_game.util.GameClock.now();
        if (REENTRY_UNTIL.size() >= REENTRY_PURGE_THRESHOLD) {
            REENTRY_UNTIL.entrySet().removeIf(e -> e.getValue() <= now);
        }
        REENTRY_UNTIL.put(player.getUUID(), now + REENTRY_COOLDOWN_TICKS);
    }

    public static void clearReentryCooldown(UUID playerId) {
        if (playerId != null) {
            REENTRY_UNTIL.remove(playerId);
        }
    }

    /**
     * 「守方下线」口径标记（2026-11-17 史莱姆边界规则用）。
     *
     * <p>用户裁定：「战斗中作为守方下线时默认触发被动，不触发潜能」。
     * 守方下线 → {@link #onLogout} → {@link #end} 的 {@code settle()} 会对守方补一刀结算伤害
     * （{@code ArenaDamage.apply → hurt → LivingDamageEvent.Post}），这一刀会被史莱姆被动
     * {@code SlimePassiveEvents.onDamaged} 当成「守方受到伤害」处理：若守方已突破潜能，
     * 会走潜能分支（{@code healNearbyPlanar}，给周围其他玩家 +1 疗愈）。这违背用户口径。</p>
     *
     * <p>故在下线结算这一刀期间，把 battle 暂存到此静态字段，让 {@link SlimePassiveEvents#onDamaged}
     * 通过 {@link #isDefenderLogoutSettle} 识别「这一刀是守方下线结算」，改为按<b>普通被动</b>
     * （自身 +1 待补发疗愈）结算、<b>跳过潜能</b>。仅在服务端主线程、仅在 {@code onLogout} 内短暂设置，
     * {@code settle()} 是同步的，收尾 {@code finally} 清空，不会跨会话泄漏。</p>
     */
    private static ArenaBattle DEFENDER_LOGOUT_SETTLE;

    /** 当前是否正处于「守方下线」的结算伤害窗口，且受害者就是那名下线的守方。 */
    public static boolean isDefenderLogoutSettle(ServerPlayer victim) {
        return DEFENDER_LOGOUT_SETTLE != null
                && victim != null
                && victim == DEFENDER_LOGOUT_SETTLE.defenderPlayer();
    }

    private ArenaBattles() {
    }

    /** 查会话：发起方在 BY_PLAYER，PvP 守方在 BY_TARGET */
    public static ArenaBattle get(ServerPlayer player) {
        return find(player);
    }

    /** 这个实体（玩家或生物）是否已在某场星斗场中（生物目标走这里，它们没有 ServerPlayer 会话）。 */
    public static boolean isInBattle(java.util.UUID entityUuid) {
        return entityUuid != null && BY_TARGET.containsKey(entityUuid);
    }

    /**
     * ★ 2026-11-23：客户端请求「开始攻击动画」（ATTACK +0.5s）。
     *
     * <p>服务端只按玩家自己的会话转发一次；具体校验（是否攻方、是否已结算）在
     * {@link ArenaBattle#startAttackAnim} 内部。</p>
     */
    public static void requestAttackAnim(ServerPlayer player,ArenaAnimStartPayload payload) {
        ArenaBattle battle=find(player);
        if(battle!=null) battle.acceptAnimation(player,payload);
    }

    /** 客户端上报锦鲤「爆回准备 / 取消 / 金色强化 / 衔接 CA」按钮意图。 */
    public static void koiAction(ServerPlayer player, int sid, int action) {
        ArenaBattle battle = get(player, sid);
        if (battle == null) {
            return;
        }
        switch (action) {
            case com.besson.dice_game.net.ArenaKoiActionPayload.CANCEL ->
                    battle.setKoiBakkaiMode(player, 0);
            case com.besson.dice_game.net.ArenaKoiActionPayload.ARM ->
                    battle.setKoiBakkaiMode(player, 1);
            case com.besson.dice_game.net.ArenaKoiActionPayload.GOLD ->
                    battle.setKoiBakkaiMode(player, 2);
            case com.besson.dice_game.net.ArenaKoiActionPayload.CA ->
                    battle.requestKoiCa(player);
            case com.besson.dice_game.net.ArenaKoiActionPayload.CA_AHEAD ->
                    battle.armKoiCaAhead(player);
            default -> {
            }
        }
    }

    /** 按会话号取会话：sid 不匹配一律当没有（防旧包/伪造包串场） */
    private static ArenaBattle get(ServerPlayer player, int sid) {
        ArenaBattle battle = find(player);
        if (battle == null || battle.sid() != sid) {
            if (battle != null) {
                // 旧包/伪造包每包都会打一条：降为 debug，避免刷屏（排查时开 debug 日志即可）
                DiceGameMod.LOGGER.debug("[星斗场] {} 的包会话号不匹配（包 {} / 当前 {}），丢弃",
                        player.getName().getString(), sid, battle.sid());
            }
            return null;
        }
        return battle;
    }

    private static ArenaBattle find(ServerPlayer player) {
        ArenaBattle battle = BY_PLAYER.get(player.getUUID());
        return battle != null ? battle : BY_TARGET.get(player.getUUID());
    }

    /** 按实体查会话（玩家 / 被打的生物都能查） */
    public static ArenaBattle of(net.minecraft.world.entity.Entity entity) {
        if (entity == null) {
            return null;
        }
        UUID id = entity.getUUID();
        ArenaBattle battle = BY_PLAYER.get(id);
        return battle != null ? battle : BY_TARGET.get(id);
    }

    /**
     * 这次星斗伤害该不该放行。
     *
     * <p>用户裁定：战斗期间只放行「来自本场双方的星斗伤害」。
     * 于是要判断两件事——</p>
     * <ol>
     *   <li>受害者在这场战斗里吗？不在就照常结算（战斗外被效果牌打到是正常玩法）；</li>
     *   <li>打人的人是不是同一场的另一方？不是就拦掉（防场外抢人头、防第三方补刀）。</li>
     * </ol>
     */
    public static boolean arenaDamageAllowed(LivingEntity victim,
                                             net.minecraft.world.damagesource.DamageSource source) {
        ArenaBattle battle = of(victim);
        if (battle == null) {
            return true;
        }
        return battle.involves(source.getEntity()) || battle.permitsPursuit(victim,source);
    }

    /** 建立会话；玩家或目标已被占用、目标已失效时返回 null。 */
    public static ArenaBattle start(ServerPlayer player, LivingEntity target) {
        // M1：入口统一兜底基础有效性、旁观以及 PvP 开关/队友/创造校验
        if (player == null || target == null || player == target
                || player.isRemoved() || !player.isAlive() || player.isDeadOrDying()
                || target.isRemoved() || !target.isAlive() || target.isDeadOrDying()
                || player.isSpectator() || target.isSpectator()) {
            return null;
        }
        if (target instanceof ServerPlayer targetSp) {
            if (player.isCreative() || targetSp.isCreative()) {
                DiceGameMod.LOGGER.info("[星斗场] 创造模式玩家不可参与 PvP 决斗：{} → {}",
                        player.getName().getString(), targetSp.getName().getString());
                return null;
            }
            var server = player.getServer();
            if ((server != null && !server.isPvpAllowed()) || !player.canHarmPlayer(targetSp)) {
                DiceGameMod.LOGGER.info("[星斗场] PvP 未允许或队友保护，拒绝发起决斗：{} → {}",
                        player.getName().getString(), targetSp.getName().getString());
                return null;
            }
        }
        // #1：星斗场退出后 3 秒重入禁令（双向阻断：发起方或 PvP 目标方处于禁令期均拒绝入场）
        if (isInReentryCooldown(player.getUUID())) {
            DiceGameMod.LOGGER.info("[星斗场] {} 处于退出后 3 秒重入禁令期（剩 {} tick），拒绝发起决斗",
                    player.getName().getString(), reentryCooldownRemainingTicks(player.getUUID()));
            return null;
        }
        if (target instanceof ServerPlayer targetSp && isInReentryCooldown(targetSp.getUUID())) {
            DiceGameMod.LOGGER.info("[星斗场] {} 处于退出后 3 秒重入禁令期（剩 {} tick），拒绝被拉入决斗",
                    targetSp.getName().getString(), reentryCooldownRemainingTicks(targetSp.getUUID()));
            return null;
        }
        // ★ 2026-11-18 role_17 摩托「技能持续期间无法进入决斗、也无法被拉入决斗」：
        //   攻方或守方任一正骑着 YouthMountEntity（坐骑存续 = 技能持续期间）→ 拒绝。
        //   放在最前面一处拦截，覆盖所有进决斗入口（普通决斗 CombatServerHandler.handle /
        //   效果牌 / 骇客延迟开战 NetHackerDuelDelay#fire）。这让「骑摩托 = 全伤害减伤 50%」
        //   不会污染决斗平衡（骑摩托的人根本进不了决斗）。
        //   ★ 2026-11-18：按「骑手是不是青春少女」拦，不看 isLite——青春少女骑 full 或 lite 都禁决斗，
        //     非青春少女骑 lite 不拦（可进决斗）。
        if (target instanceof com.besson.dice_game.entity.YouthMountEntity) {
            DiceGameMod.LOGGER.info("[星斗场] 目标为摩托坐骑实体，拒绝进入决斗");
            return null;
        }
        if (player.getVehicle() instanceof com.besson.dice_game.entity.YouthMountEntity m && m.isYouthRider()) {
            DiceGameMod.LOGGER.info("[星斗场] {} 正骑着摩托坐骑（技能持续期间），无法发起决斗",
                    player.getName().getString());
            return null;
        }
        if (target instanceof ServerPlayer targetSp
                && targetSp.getVehicle() instanceof com.besson.dice_game.entity.YouthMountEntity tm
                && tm.isYouthRider()) {
            DiceGameMod.LOGGER.info("[星斗场] {} 正骑着摩托坐骑（技能持续期间），无法被拉入决斗",
                    targetSp.getName().getString());
            return null;
        }
        // role_18 网络骇客：目标正被别的骇客的「延迟决斗」锁定 → 拒绝。最不侵入的一处拦截，
        // 覆盖所有进决斗入口（客户端 handle / 效果牌 / 骇客自己的延迟开战）。
        // ⚠ 骇客延迟开战在调用 start 之前会先摘掉自己的锁（见 NetHackerDuelDelay#fire），
        //   所以这里只会拦到「别的路径想抢已被锁定的目标」，不会误伤骇客自己。
        if (NetHackerDuelDelay.isLocked(target.getUUID())) {
            DiceGameMod.LOGGER.warn("[星斗场] {} 正被网络骇客的延迟决斗锁定，拒绝开新场",
                    target.getName().getString());
            return null;
        }
        // 攻方或守方身份都算「已在战斗中」：否则 PvP 守方可以再拉一场，
        // find() 会优先返回新会话，旧会话的守方永远等不到抉择（直到超时）。
        if (find(player) != null) {
            DiceGameMod.LOGGER.warn("[星斗场] {} 已在战斗中，拒绝开新场",
                    player.getName().getString());
            return null;
        }
        if (of(player) != null || of(target) != null
                || com.besson.dice_game.combat.duel.DuelTag.isDueling(player)
                || com.besson.dice_game.combat.duel.DuelTag.isDueling(target)) {
            return null;
        }
        com.besson.dice_game.combat.duel.ArenaEngageEvent engage =
                new com.besson.dice_game.combat.duel.ArenaEngageEvent(player, target);
        if (net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(engage).isCanceled()) {
            DiceGameMod.LOGGER.info("[决斗] 发起被监听者取消：{} → {}",
                    player.getName().getString(), target.getName().getString());
            return null;
        }
        // M5：任意实体（含非青春少女骑 lite 摩托、或坐在摩托后座的乘客）在确认可进入决斗前先下马并妥善处理载具，
        // 避免决斗开场后载具卡在冻结态或进入下马 5s 滑行保留期继续移动撞人。
        if (player.isRemoved() || target.isRemoved() || !target.isAlive() || target.isDeadOrDying()) {
            return null;
        }
        dismountYouthMountForDuel(player);
        dismountYouthMountForDuel(target);
        ArenaBattle battle = new ArenaBattle(player, target);
        // ★ A5：先登记再 start。ArenaBattle.start() 内部会做 ArenaFreeze.start / ArenaStats.capture /
        //   ArenaEffects.snapshot 等非幂等副作用；若这些中途抛异常，old 实现因「登记在 start 之后」
        //   会让 BY_PLAYER/BY_TARGET 里没有这条会话 —— 已冻结的怪物无人解冻 → 永久 noAi。
        //   这里把登记提前，并在 start() 失败/抛异常时统一走 end() 回滚（end 幂等，会解冻/释放/恢复）。
        BY_PLAYER.put(player.getUUID(), battle);
        BY_TARGET.put(target.getUUID(), battle);
        synchronized (PENDING_COUNTER) {
            PENDING_COUNTER.remove(player.getUUID());
            PENDING_COUNTER.remove(target.getUUID());
        }
        boolean started;
        try {
            started = battle.start();
        } catch (RuntimeException ex) {
            started = false;
            DiceGameMod.LOGGER.error("[星斗场] 会启动异常，回滚冻结/快照：{} → {}",
                    player.getName().getString(), target.getName().getString(), ex);
        }
        if (!started) {
            // 回滚：摘表 + 解冻 + 释放虚拟数值 + 恢复药水快照（end 幂等，未 settle 无伤害，且不写重入禁令）
            end(battle, ArenaBattle.End.CANCELLED, false, true, false);
            return null;
        }
        GATE.arm();
        return battle;
    }

    /**
     * M5：进入星斗场决斗前强制解除 {@code YouthMountEntity} 骑乘状态。
     * 若该实体为坐骑车主或主驾（或坐骑已无主驾），直接 {@code dismiss()} 销毁载具，
     * 防止下马后滑行撞人或卡在冻结态；若仅是后座乘客，仅让其下座以免误删他人坐骑。
     */
    private static void dismountYouthMountForDuel(LivingEntity entity) {
        if (entity == null) {
            return;
        }
        if (!(entity.getVehicle() instanceof com.besson.dice_game.entity.YouthMountEntity mount)) {
            return;
        }
        boolean isOwner = mount.getOwnerUuid()
                .map(u -> u.equals(entity.getUUID()))
                .orElse(false);
        boolean isDriver = mount.getControllingPassenger() == entity;
        if (isOwner || isDriver || mount.getControllingPassenger() == null) {
            mount.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            mount.dismiss();
        } else {
            entity.stopRiding();
        }
        entity.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
    }

    /** 客户端请求出牌：服务端校验类型/点数并在背包扣除。 */
    public static void playCard(ServerPlayer player, int sid, String cardId) {
        ArenaBattle battle = get(player, sid);
        if (battle != null) {
            battle.playCard(player, cardId);
        }
    }

    /** 客户端确认出牌：请服务端掷攻方骰（只掷一次）。 */
    public static void confirm(ServerPlayer player, int sid) {
        ArenaBattle battle = get(player, sid);
        if (battle != null) {
            battle.confirmAndRoll(player);
        }
    }

    /** 客户端上报守方抉择：防御 / 闪避 / 锦鲤进攻（服务端据此才掷守方骰）。 */
    public static void choose(ServerPlayer player, int sid, boolean defense) {
        choose(player, sid, defense, 0);
    }

    public static void choose(ServerPlayer player, int sid, boolean defense, int koiMode) {
        ArenaBattle battle = get(player, sid);
        if (battle != null) {
            battle.choose(player, defense, koiMode);
        }
    }

    /** 客户端上报攻方准备阶段长按切换投掷状态（0=普通，1=投掷 115%，2=蓄力投掷 130%）。 */
    public static void setThrowState(ServerPlayer player,ArenaThrowStatePayload payload) {
        ArenaBattle battle=find(player);
        if(battle!=null) battle.setThrowState(player,payload);
    }

    /**
     * ★ 2026-12：把「反击开战」推迟到本 tick 结束后再复核一次。
     *
     * <p>苦力怕自爆这类来源会在**同一个 tick 内**先造成伤害、再把自己移除：旧实现当场建会话，
     * 结果是「会话刚开就以目标消失结束（0 tick）」，客户端却已经收到开战包并起了 BGM，
     * 玩家既没有免疫、也没有真正的星斗场，BGM 还可能泄漏到死亡重生之后。</p>
     *
     * <p>现在：伤害照旧拦截（事件已 cancel），开战推迟到本 tick 收尾时复核——
     * 来源已死 / 被移除 / 正在死亡 / 跨维度 / 双方已在战斗中，一律<b>不开战、不扣反击层、不发任何包</b>。</p>
     */
    public static void scheduleCounterDuel(ServerPlayer defender, LivingEntity attacker) {
        if (defender == null || attacker == null) {
            return;
        }
        net.minecraft.server.MinecraftServer server =
                defender.serverLevel() == null ? null : defender.serverLevel().getServer();
        if (server == null) {
            return;
        }
        synchronized (PENDING_COUNTER) {
            if (PENDING_COUNTER.containsKey(defender.getUUID())) {
                return;   // 同一 tick 多次命中只排一次
            }
            PENDING_COUNTER.put(defender.getUUID(), attacker);
        }
        server.execute(() -> {
            LivingEntity src;
            synchronized (PENDING_COUNTER) {
                src = PENDING_COUNTER.remove(defender.getUUID());
            }
            fireCounterDuel(defender, src);
        });
    }

    /** 本 tick 收尾时真正执行反击开战（含来源是否还能参战的复核）。 */
    private static void fireCounterDuel(ServerPlayer defender, LivingEntity attacker) {
        if (defender == null || defender.isRemoved() || !defender.isAlive()) {
            return;
        }
        if (attacker == null || attacker.isRemoved() || !attacker.isAlive() || attacker.isDeadOrDying()) {
            DiceGameMod.LOGGER.info(
                    "[反击] {} 的伤害来源已死亡 / 不可参战（如自爆苦力怕），只拦截伤害，不触发反击开战",
                    defender.getName().getString());
            return;
        }
        if (attacker.level() != defender.level() || attacker == defender) {
            return;
        }
        if (of(defender) != null || of(attacker) != null
                || com.besson.dice_game.combat.duel.DuelTag.isDueling(defender)
                || com.besson.dice_game.combat.duel.DuelTag.isDueling(attacker)) {
            return;
        }
        // #1：3 秒重入禁令期内禁止触发反击强制开战（且不消耗反击层数）
        if (isInReentryCooldown(defender.getUUID())
                || (attacker instanceof ServerPlayer atkSp && isInReentryCooldown(atkSp.getUUID()))) {
            return;
        }
        // M5：青春少女骑摩托期间禁止进入决斗，且不白扣反击层数；摩托实体本身也不可作为决斗对手
        if (attacker instanceof com.besson.dice_game.entity.YouthMountEntity
                || (defender.getVehicle() instanceof com.besson.dice_game.entity.YouthMountEntity dm && dm.isYouthRider())
                || (attacker instanceof ServerPlayer atkSp
                        && atkSp.getVehicle() instanceof com.besson.dice_game.entity.YouthMountEntity am
                        && am.isYouthRider())) {
            return;
        }
        // 反击资源只有「真正开战」才消耗（★ 2026-12：统一走 Counters，不再读旧版 KEY_COUNTER 印记）
        // M1：先开战确认成功（started != null）后再消耗 1 层反击，防止开战失败白扣层数。
        if (!com.besson.dice_game.data.Counters.has(defender)) {
            return;
        }
        ArenaBattle started = startCounterDuel(defender, attacker);
        if (started != null) {
            com.besson.dice_game.data.Counters.take(defender);
            // 旧档残留的锦鲤「反击」印记在这里一并清掉，避免留下「隐形反击」。
            if (com.besson.dice_game.data.RoleSeals.clearLegacyKoiCounter(defender)) {
                DiceGameMod.LOGGER.info("[反击] {} 技能卡上旧版锦鲤「反击」印记残留已清除",
                        defender.getName().getString());
            }
        }
        DiceGameMod.LOGGER.info(
                "[反击] {} 拦截来自 {} 的伤害（距离 {}m ≤ {}m）并强制进入星斗场（作为守方，成功={}）",
                defender.getName().getString(), attacker.getName().getString(),
                String.format(java.util.Locale.ROOT, "%.2f", attacker.distanceTo(defender)),
                COUNTER_TRIGGER_RANGE, started != null);
    }

    /** 已排队但还没执行的反击开战（防守方 UUID → 伤害来源）。 */
    private static final Map<UUID, LivingEntity> PENDING_COUNTER = new HashMap<>();

    /** 反击机制：受到近战伤害时，强制双方进入星斗场，且被攻击者作为守方（玩家在守方位）。 */
    public static ArenaBattle startCounterDuel(ServerPlayer defender, LivingEntity attacker) {
        if (defender == null || attacker == null || !attacker.isAlive()
                || attacker.isRemoved() || attacker.isDeadOrDying() || defender == attacker) {
            return null;
        }
        if (defender.isRemoved() || !defender.isAlive() || defender.isDeadOrDying()
                || defender.isCreative() || defender.isSpectator() || attacker.isSpectator()) {
            return null;
        }
        if (isInReentryCooldown(defender.getUUID())
                || (attacker instanceof ServerPlayer atkSp && isInReentryCooldown(atkSp.getUUID()))) {
            return null;
        }
        if (attacker instanceof com.besson.dice_game.entity.YouthMountEntity) {
            return null;
        }
        if (defender.getVehicle() instanceof com.besson.dice_game.entity.YouthMountEntity m && m.isYouthRider()) {
            DiceGameMod.LOGGER.info("[星斗场] {} 正骑着摩托坐骑（技能持续期间），拒绝反击进入决斗",
                    defender.getName().getString());
            return null;
        }
        if (attacker.getVehicle() instanceof com.besson.dice_game.entity.YouthMountEntity am && am.isYouthRider()) {
            DiceGameMod.LOGGER.info("[星斗场] {} 正骑着摩托坐骑（技能持续期间），拒绝反击进入决斗",
                    attacker.getName().getString());
            return null;
        }
        if (attacker instanceof ServerPlayer atkPlayer) {
            // M1：PvP 分支补齐 PvP 开关、canHarmPlayer 与创造/旁观校验
            if (atkPlayer.isCreative() || atkPlayer.isSpectator()) {
                return null;
            }
            var server = defender.getServer();
            if ((server != null && !server.isPvpAllowed()) || !atkPlayer.canHarmPlayer(defender)) {
                DiceGameMod.LOGGER.info("[星斗场] PvP 未允许或队友保护，拒绝反击进入决斗：{} ← {}",
                        defender.getName().getString(), atkPlayer.getName().getString());
                return null;
            }
            return start(atkPlayer, defender);
        }
        // M1：PvE 分支补齐延迟决斗锁、目标合法性、正常交战屏蔽与 ArenaEngageEvent 校验
        if (NetHackerDuelDelay.isLocked(attacker.getUUID()) || NetHackerDuelDelay.isLocked(defender.getUUID())) {
            DiceGameMod.LOGGER.warn("[星斗场] {} 正被网络骇客的延迟决斗锁定，拒绝反击开新场",
                    attacker.getName().getString());
            return null;
        }
        if (!ArenaTargets.isValidTarget(attacker) || ArenaTargets.isEngageBlocked(attacker)) {
            DiceGameMod.LOGGER.info("[星斗场] 反击来源 {} 不可作为星斗场对手，拒绝反击开战",
                    attacker.getName().getString());
            return null;
        }
        if (of(defender) != null || of(attacker) != null
                || com.besson.dice_game.combat.duel.DuelTag.isDueling(defender)
                || com.besson.dice_game.combat.duel.DuelTag.isDueling(attacker)) {
            return null;
        }
        com.besson.dice_game.combat.duel.ArenaEngageEvent engage =
                new com.besson.dice_game.combat.duel.ArenaEngageEvent(defender, attacker);
        if (net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(engage).isCanceled()) {
            DiceGameMod.LOGGER.info("[决斗] 反击开战被监听者取消：{} ← {}",
                    defender.getName().getString(), attacker.getName().getString());
            return null;
        }
        // M5：PvE 反击入场前同样强制下马并妥善处理载具
        dismountYouthMountForDuel(defender);
        dismountYouthMountForDuel(attacker);
        ArenaBattle battle = new ArenaBattle(defender, attacker, true);
        BY_PLAYER.put(defender.getUUID(), battle);
        BY_TARGET.put(attacker.getUUID(), battle);
        boolean started;
        try {
            started = battle.start();
        } catch (RuntimeException ex) {
            started = false;
            DiceGameMod.LOGGER.error("[星斗场] 反击强制开战异常：{} ← {}",
                    defender.getName().getString(), attacker.getName().getString(), ex);
        }
        if (!started) {
            end(battle, ArenaBattle.End.CANCELLED, false, true, false);
            return null;
        }
        GATE.arm();
        return battle;
    }

    /** 客户端上报「攻方攻击动画播完」：本轮伤害立即落地（服务端校验 sid，幂等）。 */
    public static void onHit(ServerPlayer player,ArenaHitPayload payload) {
        ArenaBattle battle=find(player);
        if(battle!=null) battle.acceptHit(player,payload);
    }

    /** 客户端上报「本场结束 / 玩家退出」。 */
    public static void cancel(ServerPlayer player,ArenaCancelPayload payload) {
        ArenaBattle battle=find(player);
        if(battle!=null && battle.matches(payload.sid(),payload.round(),payload.actionId())) battle.requestCancel(player,payload.finished());
    }

    /** 客户端上报「反击轮开始」：为新一轮重新计时，不提前结束。 */
    public static void startRound(ServerPlayer player,ArenaRoundPayload payload) {
        ArenaBattle battle=find(player);
        if(battle!=null && battle.matches(payload.sid(),payload.round(),payload.actionId())) battle.requestRound(player);
    }

    /** 统一出口：摘表 → 解除冻结 → 需要时通知客户端关界面。 */
    private static void end(ArenaBattle battle, ArenaBattle.End reason, boolean notifyClient) {
        end(battle, reason, notifyClient, false);
    }

    /**
     * 统一出口重载（★ 2026-11-18 守方掉线挂起）：{@code skipSettle = true} 时跳过 {@code settle()}，
     * 其余收尾（摘表 / battle.end / 解冻 / 清标签 / 发 ArenaEndEvent）照常执行。
     *
     * <p>用于骇客决斗守方下线：伤害已 {@code preparePendingWithoutSettle()} 算好并挂起，
     * 绝不能在这里落地。会话本身必须正常收尾（否则玩家永远「在战斗中」/ 卡冻结）。</p>
     */
    private static void end(ArenaBattle battle, ArenaBattle.End reason, boolean notifyClient,
                            boolean skipSettle) {
        end(battle, reason, notifyClient, skipSettle, true);
    }

    private static void end(ArenaBattle battle, ArenaBattle.End reason, boolean notifyClient,
                            boolean skipSettle, boolean recordReentryCooldown) {
        if (battle.ended()) {
            return;   // 幂等：任何路径最多执行一次
        }
        if(!skipSettle && battle.deferEnd(reason)) return;
        battle.cancelPursuitForExit();
        // 除「玩家已死」与「开发期放弃」外，任何结束都要结算本轮伤害：
        // 否则下线 / 换维度 / ESC 都会变成免费逃生（裁定 §五、§七.4）。
        // ★ skipSettle：守方掉线挂起路径，伤害已算好留待上线，这里不落地。
        if (!skipSettle && reason != ArenaBattle.End.PLAYER_DEAD) {
            // 还没抉择就走人的，先按「防御」补一次判定，保证 pendingDamage 有值
            battle.settleExceptionalExit();
        }
        battle.end(reason);
        BY_PLAYER.remove(battle.player().getUUID(), battle);
        BY_TARGET.remove(battle.target().getUUID(), battle);
        // #1：仅对真正启动并结束的会话写入玩家 3 秒重入禁令（排除启动失败回滚与停服）
        if (recordReentryCooldown && reason != ArenaBattle.End.SERVER_STOP) {
            grantReentryCooldown(battle.player());
            if (battle.defenderPlayer() != null && battle.defenderPlayer() != battle.player()) {
                grantReentryCooldown(battle.defenderPlayer());
            }
            ArenaStateSync.sendBoth(battle.player(), battle.target());
        }
        // ★ 阶段五：跨维度开战「根本没法生效」→ 返还全部技能冷却（用户裁定）。
        //   只认「目标离开世界（区块卸载 / 跨维度消失）」这一条路径：onEntityLeaveLevel 会先
        //   markTargetUnloaded()。死亡（onLivingDeath 也走 TARGET_LOST）、玩家下线（PLAYER_LEFT）、
        //   超时（TIMEOUT）、换维度（LEVEL_CHANGED）全都不返还。
        maybeRefundCrossDimensionSkill(battle, reason);
        // v37：星斗伤害致死时，end() 是从 hurt() 内部同步回调进来的 ——
        // 那一刻客户端刚拿到（或马上拿到）ArenaVitalsPayload，正要播击飞动画。
        // 这时发关闭包会把整段演出掐掉（用户报过的「打死了没看到击飞」）。
        // 客户端在 DEATH → FADE 演完后会自己 setScreen(null)，不需要服务端催。
        if (notifyClient && !battle.endDeferredForAnimation()) {
            sendCloseIfOnline(battle.player(), battle.sid(), reason.label);
            sendCloseIfOnline(battle.defenderPlayer(), battle.sid(), reason.label);
        }
    }

    static void finishExceptional(ArenaBattle battle,ArenaBattle.End reason) {
        end(battle,reason,true,false);
    }

    static void finishPresentation(ArenaBattle battle,ArenaBattle.End reason) {
        end(battle,reason,true,true);
    }

    /** /kill 或虚空致死强制立即退出通道：跳过伤害补结算、强制发关闭包、不写重入冷却。 */
    static void finishBypassDeath(ArenaBattle battle, ArenaBattle.End reason) {
        end(battle, reason, true, true, false);
    }

    private static void sendCloseIfOnline(ServerPlayer sp, int sid, String reasonLabel) {
        if (sp == null || sp.hasDisconnected() || sp.connection == null) {
            return;
        }
        PacketDistributor.sendToPlayer(sp, new ArenaClosePayload(sid, reasonLabel));
    }

    /** 包内桥接：守方掉线挂起路径用，收尾会话但<b>不</b> settle（伤害留给上线补）。
     *  ★ 2026-11-18：仅骇客决斗守方下线调用。
     *  P1 修复：开启 notifyClient，sendCloseIfOnline 会跳过已断线的守方、只通知仍在线的攻方。 */
    static void endWithoutSettle(ArenaBattle battle, ArenaBattle.End reason) {
        end(battle, reason, true, true);
    }

    /**
     * ★ 阶段五（用户裁定）：跨维度开战中实体突然卸载等「无法生效」的情况，返还全部技能冷却。
     *
     * <p>判定条件（四个都必须成立，缺一不返还）：</p>
     * <ol>
     *   <li>{@code reason == TARGET_LOST}；</li>
     *   <li>{@code battle.isCrossDimension()} —— 同维度目标离开世界不返还；</li>
     *   <li>{@code battle.skillCasterRole() > 0} —— 只有角色技能主动发起的场次才谈得上返还；</li>
     *   <li>{@code battle.targetUnloaded()} —— <b>只有 onEntityLeaveLevel 会置这个标记</b>，
     *       死亡（{@code onLivingDeath} 也走 {@code TARGET_LOST}）永远不置，所以死亡绝不返还。</li>
     * </ol>
     *
     * <p>返还动作：清攻方主动技能冷却（{@link RoleSkills#clearCooldown}）+ 清掉骇客延迟队列里
     * 该发起者的 {@code PENDING} 与 {@code LOCKED_TARGETS}（{@link NetHackerDuelDelay#clearForCaster}）。</p>
     */
    private static void maybeRefundCrossDimensionSkill(ArenaBattle battle, ArenaBattle.End reason) {
        if (battle == null || reason != ArenaBattle.End.TARGET_LOST) {
            return;
        }
        if (!battle.isCrossDimension() || battle.skillCasterRole() <= 0 || !battle.targetUnloaded()) {
            return;
        }
        // 双保险：目标确实不是「死了」（死亡绝不能返还）
        LivingEntity target = battle.target();
        if (target != null && target.isDeadOrDying()) {
            return;
        }
        ServerPlayer caster = battle.player();
        if (caster == null || caster.isRemoved()) {
            return;
        }
        RoleSkills.clearCooldown(caster);
        NetHackerDuelDelay.clearForCaster(caster.getUUID());
        DiceGameMod.LOGGER.info(
                "[星斗场] 跨维度目标 {} 离开世界（sid={}，发起技能 role_{}）→ 返还 {} 的全部主动技能冷却",
                target == null ? "?" : target.getName().getString(), battle.sid(),
                battle.skillCasterRole(), caster.getName().getString());
    }

    /** 玩家死亡 / 目标死亡 */
    @SubscribeEvent
    public static void onLivingDeath(LivingDeathEvent event) {
        // tickPresentation observes actual death after hurt() returns. Never tear down inside die().
        LivingEntity entity = event.getEntity();
        if (entity instanceof ServerPlayer sp) {
            clearReentryCooldown(sp.getUUID());
        }
        if (entity.level().isClientSide()) {
            return;
        }
        DamageSource src = event.getSource();
        if (src != null && (src.is(DamageTypeTags.BYPASSES_INVULNERABILITY)
                || src.is(DamageTypes.GENERIC_KILL)
                || src.is(DamageTypes.FELL_OUT_OF_WORLD))) {
            ArenaBattle battle = BY_PLAYER.get(entity.getUUID());
            if (battle == null) {
                battle = BY_TARGET.get(entity.getUUID());
            }
            if (battle != null && !battle.ended()) {
                ArenaBattle.End reason = (entity instanceof ServerPlayer)
                        ? ArenaBattle.End.PLAYER_DEAD
                        : ArenaBattle.End.TARGET_LOST;
                battle.markBypassDeathExit(reason);
                GATE.arm();
            }
        }
    }

    /** 玩家重生时清除 3 秒重入禁令。 */
    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            clearReentryCooldown(sp.getUUID());
        }
    }

    /** 目标被移除 / 离开世界 */
    @SubscribeEvent
    public static void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
        // 只处理服务端：单人游戏的客户端线程也会收到本事件，误触发会让
        // 客户端本地结算 TARGET_LOST 并返还冷却（服务端会话仍然活着）。
        if (event.getLevel() == null || event.getLevel().isClientSide()) {
            return;
        }
        ArenaBattle battle = BY_TARGET.get(event.getEntity().getUUID());
        if (battle != null) {
            if (battle.hasBypassDeathExit()) {
                end(battle, ArenaBattle.End.TARGET_LOST, true, true, false);
                return;
            }
            // ★ 2026-12（本次）：CA 击杀后的延后结束窗口内不因「目标离开世界」提前收尾。
            if (!battle.ended() && !battle.target().isAlive()) {
                return;
            }
            // ★ 阶段五：先打「目标离开世界」标记，再 end()。这样 end() 才能区分
            //   「跨维度目标区块卸载 / 消失 → 返还技能冷却」和「目标死亡 → TARGET_LOST 但不返还」
            //   （死亡走 onLivingDeath，不会经过这里，所以标记永远是 false）。
            battle.markTargetUnloaded();
            end(battle, ArenaBattle.End.TARGET_LOST, true);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer sp)) {
            return;
        }
        ArenaBattle battle = find(sp);
        if (battle != null) {
            boolean defenderLeaving = battle.defenderPlayer() == sp;
            // ★ 2026-11-18 骇客决斗守方下线：只算 pendingDamage（预测值）不落地，挂起到守方上线补结算。
            //   必须在此刻（end 之前）判断是不是骇客决斗：end() 会发 ArenaEndEvent →
            //   NetHackerSkillAdapter.onArenaEnd → HACKER_DUELS.remove(sid)，之后再问就恒 false。
            if (defenderLeaving && NetHackerSkillAdapter.isHackerDuel(battle.sid())) {
                DefenderLogoutPending.armAndEndWithoutSettle(battle, sp);
                com.besson.dice_game.combat.duel.DuelTag.unmark(sp);
                return;
            }
            // 守方下线：标记「这一场是守方下线结算」，让史莱姆被动在结算这一刀上
            // 按普通被动结算、跳过潜能（用户裁定）。只在下线的确实是守方时设置。
            if (defenderLeaving) {
                DEFENDER_LOGOUT_SETTLE = battle;
            }
            try {
                end(battle, ArenaBattle.End.PLAYER_LEFT, true);
            } finally {
                if (defenderLeaving) {
                    DEFENDER_LOGOUT_SETTLE = null;
                }
            }
        }
        // 无论有没有会话，退出时都确保标签不跟着玩家进存档
        com.besson.dice_game.combat.duel.DuelTag.unmark(sp);
    }

    /**
     * 登录兜底：崩溃/强退会留下「有标签、没会话」的脏状态，
     * 那种状态会让玩家永远被闸门当成「决斗中」（不能回血、伤害被拦）。
     */
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp
                && find(sp) == null
                && com.besson.dice_game.combat.duel.DuelTag.isDueling(sp)) {
            com.besson.dice_game.combat.duel.DuelTag.unmark(sp);
            DiceGameMod.LOGGER.warn("[决斗] 登录时清理残留决斗标签：{}",
                    sp.getName().getString());
        }
    }

    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer sp)) {
            return;
        }
        ArenaBattle battle = find(sp);
        if (battle != null) {
            end(battle, ArenaBattle.End.LEVEL_CHANGED, true);
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        if (!BY_PLAYER.isEmpty()) {
            for (ArenaBattle battle : new ArrayList<>(BY_PLAYER.values())) {
                end(battle, ArenaBattle.End.SERVER_STOP, false);
            }
        }
        REENTRY_UNTIL.clear();
        // 兜底：结束后仍可能因异常路径留下脏标签，停机时统一清一遍
        int cleaned = com.besson.dice_game.combat.duel.DuelTag.clearAll(event.getServer());
        if (cleaned > 0) {
            DiceGameMod.LOGGER.warn("[决斗] 停机清扫残留决斗标签 {} 个", cleaned);
        }
    }
}
