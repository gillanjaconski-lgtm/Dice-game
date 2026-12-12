package com.besson.dice_game.combat;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.data.role.NetHackerSkillAdapter;
import com.besson.dice_game.net.NetHackerFxPayload;
import com.besson.dice_game.net.NoticePayload;
import com.besson.dice_game.util.GameClock;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * role_18 网络骇客主动的「延迟决斗」机制。
 *
 * <h2>职责</h2>
 * <p>主动技能选中目标后不立刻开打，而是先「准备」一段（1~3s，按距离）。到点才真正
 * {@link ArenaBattles#start}。准备期间目标被「锁定」，不能进入新决斗。</p>
 *
 * <h2>★ 三个设计要点</h2>
 * <ol>
 *   <li><b>不走 {@code CombatServerHandler}</b>：那里有 6 格距离检查，且会写决斗冷却。
 *       本机制直接调 {@code ArenaBattles.start}，所以天然「不计决斗冷却」。</li>
 *   <li><b>禁反击 / 潜能距离加伤</b>：{@code ArenaBattles.start} 成功拿到 {@code ArenaBattle}
 *       后，用它的 {@code sid()} 登记到 {@link NetHackerSkillAdapter#markHackerDuel}，
 *       并写 {@code dice_game_nethacker_mult}（攻方 persistentData）供 {@code computeDamage} 读取。</li>
 *   <li><b>锁定拦截</b>：{@link ArenaBattles#start} 本身只查 {@code BY_TARGET}，认识不到
 *       「锁定但还没开打」的目标。故在 {@link ArenaBattles#start} 开头新增
 *       {@link #isLocked(UUID)} 检查（最不侵入的做法：一处拦截覆盖所有决斗入口）。</li>
 * </ol>
 *
 * <h2>边界</h2>
 * <ul>
 *   <li>准备期间发起者 / 目标下线、死亡、移除 → 取消（不扣任何东西，主动冷却已在选完目标时扣）。</li>
 *   <li>锁定被别的路径破坏（{@code LOCKED_TARGETS} 里已不是这次）→ 取消。</li>
 *   <li>到点时重新算距离（用户要求）→ 潜能按当时距离（跨维度取满）。</li>
 * </ul>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class NetHackerDuelDelay {

    /** 攻方 persistentData：本场骇客决斗的潜能距离伤害倍率（{@code computeDamage} 实时读）。 */
    public static final String KEY_MULT = "dice_game_nethacker_mult";

    /** 正在准备中的决斗：发起者 UUID → Pending。 */
    private static final Map<UUID, Pending> PENDING = new HashMap<>();
    /** 被锁定的目标 UUID → 发起者 UUID（延迟期间目标不能进新决斗）。 */
    private static final Map<UUID, UUID> LOCKED_TARGETS = new HashMap<>();

    /**
     * ★ 阶段五补丁：「最近死亡的目标 UUID → 死亡时刻（游戏 tick）」。
     *
     * <p>{@code Pending#crossDimension} 只是<b>排期那一刻</b>的快照：排期时目标在另一维度、
     * 延迟期间目标被传回本维度后死亡并被移除，且 {@code LOCKED_TARGETS} 已被
     * {@link #clearForCaster} 清掉（{@link #onTargetDeath} 因此兜不住）→ 到点
     * {@code target == null} 会被误判成「跨维度卸载」而错误返还冷却。这里把「谁最近死了」
     * 独立记一份，让 {@link #fire} 能把「目标死亡」与「跨维度卸载」区分开。</p>
     *
     * <p>线程：本类全部事件都在服务端主线程触发，仍按 {@code synchronized} 保守处理；
     * 条目带过期时间，读取时顺手清理，不会无限增长。</p>
     */
    private static final Map<UUID, Long> RECENT_DEAD = new HashMap<>();

    /** 「最近死亡」记录的保留时长（tick）：覆盖最长 60 tick 的延迟准备期 + 尸体动画，5 分钟足够宽裕。 */
    private static final long RECENT_DEAD_KEEP_TICKS = 6000L;

    /**
     * 全服维度遍历的最多轮数：{@link #fire} 里目标查不到时再兜底重扫一遍
     * （首轮已经遍历过 {@code server.getAllLevels()}，第二轮用于排除「实体正在换维度」的瞬间）。
     */
    private static final int LOOKUP_PASSES = 2;

    private record Pending(UUID casterUuid, UUID targetUuid, long fireTick, String casterName,
            boolean crossDimension) {
    }

    private NetHackerDuelDelay() {
    }

    /** 这个目标是否正被某个骇客的延迟决斗锁定（{@link ArenaBattles#start} 入口拦截用）。 */
    public static boolean isLocked(UUID targetUuid) {
        return targetUuid != null && LOCKED_TARGETS.containsKey(targetUuid);
    }

    /**
     * 发起一次延迟决斗。
     *
     * @param caster    发起者（网络骇客）
     * @param target    目标
     * @param prepTicks 准备时间（tick）
     */
    public static void schedule(ServerPlayer caster, LivingEntity target, long prepTicks) {
        if (caster == null || target == null) {
            return;
        }
        // 同一个人已有一场待开 → 覆盖旧的（仅摘属于自己的旧锁，避免误摘他人锁）
        Pending old = PENDING.remove(caster.getUUID());
        if (old != null) {
            LOCKED_TARGETS.remove(old.targetUuid(), caster.getUUID());
        }
        long fireTick = GameClock.now() + Math.max(1L, prepTicks);
        String casterName = caster.getName().getString();
        // ★ 阶段五：排期这一刻记下「是否跨维度」。到点时目标可能已经从服务端消失（区块卸载 /
        //   那个维度没人），跨维度 + 目标查不到 = 「无法生效」→ 返还技能冷却；同维度绝不返还。
        boolean crossDimension = caster.level() != target.level();
        PENDING.put(caster.getUUID(), new Pending(caster.getUUID(), target.getUUID(), fireTick,
                casterName, crossDimension));
        LOCKED_TARGETS.put(target.getUUID(), caster.getUUID());

        // 提示：只有玩家目标能收到音效与聊天栏；生物目标没有这些通道，靠屏幕显示即可
        if (target instanceof ServerPlayer tp) {
            tp.playNotifySound(SoundEvents.NOTE_BLOCK_PLING.value(), SoundSource.PLAYERS, 1.0F, 1.0F);
            tp.sendSystemMessage(Component.translatable(
                    "notice.dice_game.challenge_incoming", casterName));
        }

        DiceGameMod.LOGGER.info("[网络骇客] {} 锁定 {}，准备 {} tick（{}s）后开战",
                casterName, target.getName().getString(), prepTicks,
                String.format("%.1f", prepTicks / 20.0D));
    }

    /** 每 tick 检查：到点则真正开战。 */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (PENDING.isEmpty()) {
            return;
        }
        long now = GameClock.now();
        var server = event.getServer();
        // 先收集到点项（避免遍历中修改 map）
        java.util.List<Pending> due = new java.util.ArrayList<>();
        for (Pending p : PENDING.values()) {
            if (now >= p.fireTick()) {
                due.add(p);
            }
        }
        for (Pending p : due) {
            // 只先摘掉 PENDING（区分「到点处理完毕」与「仍在等」）；
            // ⚠ 绝不能在 fire() 之前提前摘 LOCKED_TARGETS：fire() 内部会先校验锁定仍归本次所有，
            //   校验通过后再在 ArenaBattles.start 前摘锁；finally 兜底确保异常路径也不泄漏锁。
            PENDING.remove(p.casterUuid());
            try {
                fire(server, p);
            } finally {
                LOCKED_TARGETS.remove(p.targetUuid(), p.casterUuid());
            }
        }
    }

    /** 到点开战（所有校验都在这里）。 */
    private static void fire(net.minecraft.server.MinecraftServer server, Pending p) {
        ServerPlayer caster = server == null ? null : server.getPlayerList().getPlayer(p.casterUuid());
        // 目标可能是玩家，也可能是生物：按 UUID 跨所有已加载维度查实体（实体 UUID 全局唯一）。
        // ★ 阶段五补丁：目标查不到时再全服重扫一遍（参照 ArenaFreeze#findInAnyLevel 的写法）。
        //   排期时目标在另一维度 → 延迟期间被传回本维度，只扫一轮就判「消失」会把「已传回」误当成
        //   「跨维度卸载」而错返冷却。
        LivingEntity target = null;
        if (server != null) {
            for (int pass = 0; pass < LOOKUP_PASSES && target == null; pass++) {
                for (net.minecraft.server.level.ServerLevel lvl : server.getAllLevels()) {
                    net.minecraft.world.entity.Entity found = lvl.getEntity(p.targetUuid());
                    if (found instanceof LivingEntity le) {
                        target = le;
                        break;
                    }
                }
            }
        }
        // 校验收起者：仍在线、未死亡、未移除
        if (caster == null || !caster.isAlive() || caster.isRemoved()) {
            cancel(server, p, "发起者已离线/失效");
            return;
        }
        // 校验目标：仍在线、未死亡、未移除
        if (target == null || !target.isAlive() || target.isRemoved()) {
            // ★ 阶段五（用户裁定）：跨维度开战时目标因为「区块卸载 / 那个维度没人」而从服务端
            //   整个消失（target == null）→ 这场根本没法生效 → 返还全部技能冷却。
            //   死亡（目标还在、只是 isAlive()==false）与同维度一律不返还（「死亡不返还」）。
            // ★ 阶段五补丁：crossDimension 只是排期快照 —— 排期时目标在另一维度、延迟期间目标被传回
            //   本维度后死亡并被移除（且 LOCKED_TARGETS 已被 clearForCaster 清掉、onTargetDeath 兜不住），
            //   仍会被误判成「跨维度卸载」而错误返还。故：全服维度遍历确实找不到，且该 UUID 未被记录为
            //   「最近死亡」时，才允许返还；否则一律按「目标已死亡」处理，绝不返还冷却。
            boolean dead = target == null && recentlyDead(p.targetUuid());
            if (target == null && p.crossDimension() && !dead) {
                refundCrossDimension(server, p, "跨维度目标已从服务端消失（区块卸载 / 维度无人）");
                return;
            }
            cancel(server, p, dead ? "目标已死亡并被移除（不返还冷却）" : "目标已离线/失效");
            return;
        }
        // 目标仍被本次锁定（LOCKED_TARGETS 里已不是这次 → 被别人抢占/释放）
        if (!p.casterUuid().equals(LOCKED_TARGETS.get(p.targetUuid()))) {
            cancel(server, p, "目标锁定已失效");
            return;
        }
        if (ArenaBattles.get(caster) != null) {
            cancel(server, p, "发起者已进入其他决斗");
            return;
        }
        if (ArenaBattles.isInBattle(target.getUUID())) {
            cancel(server, p, "目标已进入其他决斗");
            return;
        }

        // 到点重算距离 → 潜能倍率（跨维度取满）
        double mult = NetHackerSkillAdapter.potentialMultiplier(caster, target);

        // ⚠ 先摘锁再 start：ArenaBattles.start 内部会查 isLocked(target)，
        //   不先摘掉会被自己拦下（锁定的是本次开战的目标自己）。
        LOCKED_TARGETS.remove(p.targetUuid(), p.casterUuid());

        ArenaBattle battle = ArenaBattles.start(caster, target);
        if (battle == null) {
            cancel(server, p, "开战被拒（目标被占用等）");
            return;
        }
        // 成功：登记「骇客发起」→ 禁反击；标记技能发起者（阶段五：跨维度目标中途消失时返还冷却）；
        // 写潜能距离倍率 → computeDamage 读取。
        NetHackerSkillAdapter.markHackerDuel(battle.sid());
        battle.markSkillInitiated(NetHackerSkillAdapter.ROLE_NET_HACKER);
        if (mult > 1.0D + 1.0E-6D) {
            caster.getPersistentData().putDouble(KEY_MULT, mult);
        } else {
            caster.getPersistentData().remove(KEY_MULT);
        }
        DiceGameMod.LOGGER.info("[网络骇客] {} 对 {} 延迟决斗开战（sid={}，潜能倍率={}）",
                caster.getName().getString(), target.getName().getString(), battle.sid(), mult);
    }

    /**
     * ★ 阶段五：跨维度目标在延迟期「消失」→ 返还全部技能冷却。
     *
     * <p>先按普通取消清理队列与锁定，再清攻方主动冷却（{@link RoleSkills#clearCooldown}）
     * 并通知玩家。只由 {@link #fire} 在「跨维度 + 目标查不到」时调用。</p>
     */
    private static void refundCrossDimension(MinecraftServer server, Pending p, String reason) {
        cancel(server, p, reason + " → 返还技能冷却");
        ServerPlayer caster = server == null ? null : server.getPlayerList().getPlayer(p.casterUuid());
        if (caster == null) {
            return;
        }
        clearForCaster(p.casterUuid());
        RoleSkills.clearCooldown(caster);
        PacketDistributor.sendToPlayer(caster, NoticePayload.literal(
                "网络骇客：跨维度目标已消失，入侵无法生效，技能冷却已返还", 0xFF7FD4FF));
        DiceGameMod.LOGGER.info("[网络骇客] {} 的跨维度目标消失 → 已清空主动技能冷却",
                caster.getName().getString());
    }

    /**
     * 清掉某个发起者的全部待开决斗与目标锁定（返还冷却等路径用；幂等）。
     *
     * <p>{@code ArenaBattles.end} 在跨维度目标卸载返还冷却时也会调本方法，
     * 保证 {@code PENDING} / {@code LOCKED_TARGETS} 里不残留这位发起者的条目。</p>
     */
    public static void clearForCaster(UUID casterUuid) {
        if (casterUuid == null) {
            return;
        }
        Pending p = PENDING.remove(casterUuid);
        if (p != null) {
            LOCKED_TARGETS.remove(p.targetUuid(), casterUuid);
        }
        // 兜底：万一还有以该发起者登记的锁（数据不一致），一并清掉
        LOCKED_TARGETS.values().removeIf(casterUuid::equals);
    }

    /**
     * 记一条「最近死亡」（只服务端；带过期时间，读取 / 写入时顺手清理过期条目）。
     *
     * @param deadUuid 死亡实体的 UUID
     */
    private static synchronized void markRecentDead(UUID deadUuid) {
        if (deadUuid == null) {
            return;
        }
        pruneRecentDead();
        RECENT_DEAD.put(deadUuid, GameClock.now());
    }

    /**
     * 该 UUID 是否在「最近死亡」记录里（未过期）。
     *
     * <p>命中即表示「它是被移除的死亡实体」而不是「跨维度卸载」→ {@link #fire} 绝不返还冷却。</p>
     */
    private static synchronized boolean recentlyDead(UUID uuid) {
        if (uuid == null) {
            return false;
        }
        pruneRecentDead();
        return RECENT_DEAD.containsKey(uuid);
    }

    /** 清掉过期的「最近死亡」条目，保证集合不会无限增长。 */
    private static void pruneRecentDead() {
        if (RECENT_DEAD.isEmpty()) {
            return;
        }
        long now = GameClock.now();
        RECENT_DEAD.entrySet().removeIf(e -> e.getValue() == null || now - e.getValue() > RECENT_DEAD_KEEP_TICKS);
    }

    /** 取消一次待开决斗（摘锁已在上层 / 本方法内完成），并关掉双方的科幻显示屏。 */
    private static void cancel(MinecraftServer server, Pending p, String reason) {
        PENDING.remove(p.casterUuid());
        LOCKED_TARGETS.remove(p.targetUuid(), p.casterUuid());
        // 阶段三：延迟被取消（掉线 / 开战失败 / 目标失效）→ 把两端的 HUD 关掉，防止显示屏卡死
        sendFxClose(server, p.casterUuid(), NetHackerFxPayload.ROLE_ATTACKER);
        sendFxClose(server, p.targetUuid(), NetHackerFxPayload.ROLE_DEFENDER);
        DiceGameMod.LOGGER.info("[网络骇客] {} 对 {} 的延迟决斗取消：{}",
                p.casterName(), p.targetUuid(), reason);
    }

    /** 向某个在线玩家发「关闭显示屏」指令（纯表现，失败静默）。 */
    private static void sendFxClose(MinecraftServer server, UUID playerUuid, int role) {
        if (server == null || playerUuid == null) {
            return;
        }
        ServerPlayer p = server.getPlayerList().getPlayer(playerUuid);
        if (p == null) {
            return;
        }
        try {
            PacketDistributor.sendToPlayer(p, NetHackerFxPayload.close(role));
        } catch (Throwable ignored) {
            // 纯表现，忽略
        }
    }

    /**
     * ★ 阶段五：实体<b>死亡</b>时的处理（唯一监听入口，服务端专用 —— 客户端事件直接忽略）。
     *
     * <ol>
     *   <li><b>无条件记一条「最近死亡」</b>：即使这个目标此刻没被锁定（{@code LOCKED_TARGETS} 已被
     *       {@link #clearForCaster} 清掉），{@link #fire} 到点 {@code target == null} 也能认出
     *       「它死了」而不是「跨维度卸载」→ <b>绝不返还冷却</b>。</li>
     *   <li>被锁定的目标死亡 → 取消这次延迟决斗，但<b>不返还</b>冷却（用户裁定：「死亡」不在返还范围内）。
     *       这一条同时堵住一个边界：生物死亡后有 20 tick 的尸体动画，动画结束实体被移除，
     *       到点 {@code fire()} 时 {@code target == null} 会被误判成「区块卸载消失」而返还冷却。
     *       在这里提前把 PENDING 摘掉，{@code fire()} 就不会再跑。</li>
     * </ol>
     */
    @SubscribeEvent
    public static void onTargetDeath(LivingDeathEvent event) {
        LivingEntity dead = event.getEntity();
        if (dead == null) {
            return;
        }
        // ★ 阶段五补丁：只处理服务端（客户端的 LivingDeathEvent 绝不能污染这份记录）
        if (dead.level().isClientSide()) {
            return;
        }
        // ★ 阶段五补丁：无论这个目标是否被锁定，先无条件记一条「最近死亡」。
        //   这样即使 LOCKED_TARGETS 已被 clearForCaster 清掉（下面提前 return 兜不住），
        //   fire() 里 target == null 也能认出「它死了」而不是「跨维度卸载」，绝不返还冷却。
        markRecentDead(dead.getUUID());
        UUID casterUuid = LOCKED_TARGETS.get(dead.getUUID());
        if (casterUuid == null) {
            return;
        }
        Pending p = PENDING.get(casterUuid);
        if (p == null || !dead.getUUID().equals(p.targetUuid())) {
            LOCKED_TARGETS.remove(dead.getUUID());
            return;
        }
        MinecraftServer server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
        PENDING.remove(casterUuid);
        LOCKED_TARGETS.remove(dead.getUUID(), casterUuid);
        sendFxClose(server, casterUuid, NetHackerFxPayload.ROLE_ATTACKER);
        sendFxClose(server, dead.getUUID(), NetHackerFxPayload.ROLE_DEFENDER);
        DiceGameMod.LOGGER.info("[网络骇客] {} 对 {} 的延迟决斗取消：目标死亡（不返还冷却）",
                p.casterName(), dead.getName().getString());
    }

    /** 发起者 / 目标下线：清掉与其相关的待开决斗与锁定，避免残留。 */
    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer sp)) {
            return;
        }
        UUID id = sp.getUUID();
        Pending asCaster = PENDING.remove(id);
        if (asCaster != null) {
            LOCKED_TARGETS.remove(asCaster.targetUuid(), id);
        }
        // 该玩家若作为别人锁定的目标缺席：清掉对应发起者的待开（fire 时也会再校验，这里提前清）
        UUID lockerCaster = LOCKED_TARGETS.remove(id);
        if (lockerCaster != null) {
            PENDING.remove(lockerCaster);
        }
    }

    /** 停服/切档时清空残留的待开队列与目标锁定，避免跨存档串状态。 */
    @SubscribeEvent
    public static void onServerStopping(net.neoforged.neoforge.event.server.ServerStoppingEvent event) {
        PENDING.clear();
        LOCKED_TARGETS.clear();
        // ★ 阶段五补丁：死亡记录一并清空，避免跨局 / 跨存档残留导致误判「目标已死亡」
        synchronized (NetHackerDuelDelay.class) {
            RECENT_DEAD.clear();
        }
    }
}
