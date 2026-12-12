package com.besson.dice_game.data.role;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.ArenaDamage;
import com.besson.dice_game.combat.ArenaTargets;

/**
 * role_20 机械师「主动轰炸」的<b>非阻塞延时队列</b>（2026-11-19）。
 *
 * <h2>为什么要一个独立队列，而不是 onActive 里 sleep / 循环</h2>
 * <p>文案：「对自身 24 米内非自身的随机目标实施轰炸……次数为 N，轰炸间隔 0.6s」。
 * N 发、每发间隔 {@link MechanicSkillAdapter#BOMB_INTERVAL_TICKS}（12 tick = 0.6s），
 * 这是一个跨多 tick 的时间序列，<b>绝不能</b>在 {@code onActive} 里阻塞主线程
 * （{@code Thread.sleep} 会卡死整个服务端；{@code TickTask} 重排在本工程已踩过「runAllTasks 永不返回」的坑，
 * 见 {@code tile/TileApplyQueue} 的 A12b 注释）。所以沿用工程内已验证的
 * {@code TeleportQueue} 范式：<b>一张 {@code Map<UUID, Pending>} + 每 tick 巡检</b>。</p>
 *
 * <h2>语义要点</h2>
 * <ul>
 *   <li><b>每发重新随机目标</b>：目标可能中途跑远 / 死亡 / 被别的效果清掉，
 *       所以<b>每一发执行的那一刻</b>才 {@code getEntitiesOfClass} 重新取候选并随机选一个，
 *       绝不在排队时锁定目标。</li>
 *   <li><b>该发没有目标 → 跳过该发、继续下一发</b>（不中止整轮）。文案没规定，
 *       这里取「跳过」：24 格内暂时没人不代表后面几发也没人（别的目标可能走进来）。</li>
 *   <li><b>玩家下线 / 死亡 / 切维度 / 被移除 → 整轮中止</b>：每发执行前校验
 *       {@code player.isAlive() && !isRemoved()}；{@link PlayerLoggedOutEvent} /
 *       {@link LivingDeathEvent} 里主动清掉条目，避免「尸体还在轰炸」。</li>
 *   <li><b>伤害口径</b>：每发走 {@link ArenaDamage#apply}（<b>星斗伤害</b>，与文案「轰炸」、
 *       用户第 4 条确认一致），源实体是投弹的玩家本人。</li>
 *   <li><b>演出</b>：每发在<b>命中点</b>放爆炸粒子（{@link ParticleTypes#EXPLOSION}）+
 *       爆炸音效（{@link SoundEvents#GENERIC_EXPLODE}）。</li>
 * </ul>
 *
 * <h2>状态存哪</h2>
 * <p>纯内存 {@code static Map}，<b>不持久化</b>。轰炸过程最多持续 N×0.6s（几百毫秒到几秒），
 * 期间服务器重启丢掉这一轮完全可以接受，不值得进 {@code SavedData}。</p>
 *
 * <h2>线程约定</h2>
 * <p>只在服务端主线程读写（调用点全在服务端技能逻辑里），{@code HashMap} 即可。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class MechanicBombardment {

    /**
     * 一条正在进行的轰炸。
     *
     * <p>每发的时间点用「首发起始 {@code startAt} + 第几发 × 间隔」算出来，
     * 这样即使某一 tick 服务器卡顿错过了也没关系：巡检时把所有 {@code fireAt} 已到期的发一次执行掉。</p>
     *
     * @param dmg  每一发的伤害（排队时就算好；永久初始伤害加成已经并进去，中途不变）
     * @param total 总发数
     * @param fired 已经打出去几发
     * @param startAt 第一发的时间戳（{@code level.getGameTime()}）
     */
    private static final class Pending {
        final int dmg;
        final int total;
        final long startAt;
        final int intervalTicks;
        int fired;

        Pending(int dmg, int total, long startAt, int intervalTicks) {
            this.dmg = dmg;
            this.total = total;
            this.startAt = startAt;
            this.intervalTicks = intervalTicks;
        }

        /** 第 {@code fired} 发（0 基）应当在的时间点。 */
        long fireAt(int index) {
            return startAt + (long) index * intervalTicks;
        }
    }

    private static final Map<UUID, Pending> PENDING = new HashMap<>();

    private MechanicBombardment() {
    }

    // ------------------------------------------------------------------
    // 对外：排队
    // ------------------------------------------------------------------

    /**
     * 排一轮轰炸：{@code total} 发、每 {@code intervalTicks} tick 一发、每发 {@code dmg} 点星斗伤害。
     *
     * <p>同一玩家再排一轮会<b>覆盖</b>旧的一轮（新的主动取代旧的，符合「再按一次 T」的直觉）。</p>
     */
    public static void start(ServerPlayer player, int total, int dmg, int intervalTicks) {
        if (player == null || total <= 0) {
            return;
        }
        long now = player.level().getGameTime();
        PENDING.put(player.getUUID(), new Pending(dmg, total, now, Math.max(1, intervalTicks)));
        DiceGameMod.LOGGER.info("[机械师] {} 开始轰炸：{} 发 × {} 伤害，间隔 {} tick",
                player.getName().getString(), total, dmg, intervalTicks);
    }

    /** 该玩家是否还有轰炸在进行 */
    public static boolean isBombarding(UUID id) {
        return id != null && PENDING.containsKey(id);
    }

    /** 取消该玩家的轰炸（下线 / 死亡 / 主动作废） */
    public static void cancel(UUID id) {
        if (id != null) {
            PENDING.remove(id);
        }
    }

    /** 关服 / 换存档：整表丢弃 */
    public static void cancelAll() {
        PENDING.clear();
    }

    // ------------------------------------------------------------------
    // 巡检
    // ------------------------------------------------------------------

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (PENDING.isEmpty()) {
            return;   // 空闲零开销
        }
        MinecraftServer server = event.getServer();
        if (server == null) {
            return;
        }
        long now = server.overworld().getGameTime();
        // 先收集到期键：执行里可能又排新的轰炸（不会，但保持与 TeleportQueue 一致的安全做法）
        List<UUID> finished = null;
        for (Map.Entry<UUID, Pending> entry : PENDING.entrySet()) {
            UUID id = entry.getKey();
            Pending p = entry.getValue();
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            // 玩家下线 / 死亡 / 被移除 → 整轮中止
            if (player == null || player.isRemoved() || !player.isAlive()) {
                if (finished == null) {
                    finished = new ArrayList<>();
                }
                finished.add(id);
                continue;
            }
            // 把这一 tick 该打的都打掉（正常一次循环只推进 0~1 发）
            while (p.fired < p.total && p.fireAt(p.fired) <= now) {
                fireOne(player, p);
                p.fired++;
                if (p.fired >= p.total) {
                    break;
                }
            }
            if (p.fired >= p.total) {
                if (finished == null) {
                    finished = new ArrayList<>();
                }
                finished.add(id);
            }
        }
        if (finished != null) {
            for (UUID id : finished) {
                PENDING.remove(id);
            }
        }
    }

    /**
     * 打出一发：<b>此刻</b>在 24 格内重新随机选一个非自身活体目标，造成星斗伤害 + 播爆炸特效。
     *
     * <p>没有目标 → 跳过该发（不中止整轮）。</p>
     */
    private static void fireOne(ServerPlayer player, Pending p) {
        ServerLevel level = player.serverLevel();
        if (level == null) {
            return;
        }
        LivingEntity target = pickRandomTarget(player);
        if (target == null) {
            DiceGameMod.LOGGER.debug("[机械师] 第 {} 发无目标，跳过",
                    p.fired + 1);
            return;
        }
        // 星斗伤害（源实体是玩家本人，金币/胜负结算按星斗伤害口径）
        ArenaDamage.apply(target, player, p.dmg);

        // 命中点爆炸演出：粒子 + 音效
        Vec3 at = target.position();
        level.sendParticles(ParticleTypes.EXPLOSION,
                at.x, target.getY() + target.getBbHeight() * 0.5D, at.z,
                1, 0.0D, 0.0D, 0.0D, 0.0D);
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER,
                at.x, target.getY() + target.getBbHeight() * 0.5D, at.z,
                1, 0.0D, 0.0D, 0.0D, 0.0D);
        level.playSound(null, target.getX(), target.getY(), target.getZ(),
                SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 1.0F, 1.0F);
    }

    /**
     * 在玩家 24 格内随机选一个「非自身、活着、没被移除」的活体目标；没有则返回 {@code null}。
     */
    private static LivingEntity pickRandomTarget(ServerPlayer player) {
        List<LivingEntity> cands = player.serverLevel().getEntitiesOfClass(
                LivingEntity.class,
                player.getBoundingBox().inflate(MechanicSkillAdapter.BOMB_RADIUS),
                e -> e != player && ArenaTargets.isHarmableBy(player, e));
        if (cands.isEmpty()) {
            return null;
        }
        return cands.get(player.getRandom().nextInt(cands.size()));
    }

    // ------------------------------------------------------------------
    // 清理
    // ------------------------------------------------------------------

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        cancel(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            cancel(sp.getUUID());
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        cancelAll();
    }
}
