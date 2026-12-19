package com.besson.dice_game.combat;

import com.besson.dice_game.util.GameClock;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingHealEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

import com.besson.dice_game.DiceGameMod;

/**
 * 星斗场「战斗停滞」：冻结、免伤、离场保护。
 *
 * <h3>为什么按实体记账，而不是一张全局表</h3>
 * 旧实现用 {@code Set<UUID> FROZEN} + 单个 {@code frozenLevel} / {@code immunePlayer}，
 * 于是两个人同时开战时：任何一场结束都会 {@code releaseAll()} 把另一场的怪一起解冻；
 * 跨维度时 {@code frozenLevel} 被覆盖，先开战那一场的怪会永远解不开（{@code getEntity} 取不到）。
 *
 * <p>现在：每次开始冻结都返回「本场冻结了谁」的 id 集合，由会话（{@code ArenaBattle}）自己持有，
 * 结束只解冻自己的那一份。玩家免疫/清仇恨也改成 {@code Map<UUID, 到期毫秒>}。</p>
 *
 * <ul>
 *   <li>非玩家生物：取消 tick（AI / 重力 / 碰撞全部停止），并关闭 AI</li>
 *   <li>玩家：不干预 tick（会掉线），只做伤害免疫</li>
 *   <li>星斗伤害（{@code dice_game:arena}）是唯一放行的伤害类型</li>
 * </ul>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class ArenaFreeze {

    /** 被冻结的实体：UUID → 原始状态（是否原本就是无 AI + 所在服务端世界） */
    private record Frozen(ServerLevel level, boolean noAi) {
    }

    /** 全局冻结表：只做「这个实体现在冻着吗」的查询，释放按会话 id 集合精确解冻 */
    private static final Map<UUID, Frozen> FROZEN = new HashMap<>();
    /** 玩家伤害免疫到期时间（毫秒） */
    private static final com.besson.dice_game.util.Sessions<UUID, Long> IMMUNE_UNTIL =
            com.besson.dice_game.util.Sessions.ofTicks();
    /** 玩家「暂时不被怪物锁定」到期时间（毫秒） */
    private static final com.besson.dice_game.util.Sessions<UUID, Long> CALM_UNTIL =
            com.besson.dice_game.util.Sessions.ofTicks();

    /** 星斗伤害类型：免疫期间唯一放行的伤害 */
    private static final ResourceKey<DamageType> ARENA_DAMAGE = ResourceKey.create(
            Registries.DAMAGE_TYPE,
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "arena"));

    /** 离场后默认免伤时长 */
    public static final long EXIT_IMMUNITY_TICKS = 32L;   // 1.6 秒（★ tick 口径）

    private ArenaFreeze() {
    }

    // ------------------------------------------------------------------
    // 对外：冻结 / 解冻
    // ------------------------------------------------------------------

    /**
     * 开始冻结这一场的两个实体。
     *
     * @return 本场冻结的实体 id 集合，交给会话持有，结束时原样传回 {@link #thawAll}
     */
    public static Set<UUID> start(ServerLevel level, LivingEntity a, LivingEntity b) {
        Set<UUID> ids = new HashSet<>();
        freeze(level, a, ids);
        freeze(level, b, ids);
        DiceGameMod.LOGGER.info("[星斗场] 战斗停滞开始，本场冻结 {} 个实体（全局 {}）",
                ids.size(), FROZEN.size());
        return ids;
    }

    private static void freeze(ServerLevel level, LivingEntity entity, Set<UUID> out) {
        if (entity == null || level == null) {
            return;
        }
        UUID id = entity.getUUID();
        out.add(id);
        entity.setDeltaMovement(Vec3.ZERO);
        // ★ 跨维度：发起者的 level 未必是实体所在的维度（target 可能在另一个 ServerLevel），
        //   记「实体自己所在的维度」，否则结束时按发起者维度 getEntity 取不到 → NoAI 永远不还原。
        ServerLevel own = entity.level() instanceof ServerLevel sl ? sl : level;
        // P0 修复：不再改写可持久化的 Mob.setNoAi(true)，避免冻结期间区块卸载把 NoAI=true 写死进存档；
        // 冻结效果已由 EntityTickEvent.Pre 取消与仇恨拦截完整覆盖。
        FROZEN.computeIfAbsent(id, k -> new Frozen(own, false));
    }

    /**
     * 在所有已加载维度里按 UUID 找实体（跨维度兜底）。
     *
     * <p>{@code ServerLevel#getEntity} 只查本维度；实体在冻结期间换了维度、或者冻结时记录的是
     * 发起者维度时，必须全服扫一遍才能还原它的 AI 状态。</p>
     */
    private static Entity findInAnyLevel(UUID id, ServerLevel hintA, ServerLevel hintB) {
        if (id == null) {
            return null;
        }
        for (ServerLevel hint : new ServerLevel[]{hintA, hintB}) {
            if (hint == null) {
                continue;
            }
            var server = hint.getServer();
            if (server == null) {
                continue;
            }
            // 两个 hint 通常指向同一个 server，扫完一遍没找到就直接结束
            for (ServerLevel other : server.getAllLevels()) {
                if (other == null) {
                    continue;
                }
                Entity e = other.getEntity(id);
                if (e != null) {
                    return e;
                }
            }
            return null;
        }
        return null;
    }

    /**
     * 只解冻本场登记的实体（不影响其它同时进行的战斗）。
     *
     * @param fallbackLevel       会话所在维度（实体已不在该维度时兜底）
     * @param ids                 本场冻结的 id 集合
     * @param playerImmuneMillis  被解冻的玩家额外免伤多久
     */
    public static void thawAll(ServerLevel fallbackLevel, Collection<UUID> ids, long playerImmuneTicks) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        long until = GameClock.now() + Math.max(0L, playerImmuneTicks);
        for (UUID id : ids) {
            Frozen saved = FROZEN.remove(id);
            ServerLevel level = saved != null ? saved.level() : fallbackLevel;
            Entity entity = level == null ? null : level.getEntity(id);
            if (entity == null) {
                // ★ 跨维度兜底：记录的维度里查不到（实体在别的维度 / 冻结时记成了发起者维度），
                //   全服按 UUID 再找一遍，保证 setNoAi(原值) 一定执行。
                entity = findInAnyLevel(id, level, fallbackLevel);
            }
            if (entity instanceof Mob mob) {
                // 解冻后第一个 tick 会一次性释放 → 表现为「瞬移 / 弹射」。
                mob.setDeltaMovement(Vec3.ZERO);
                mob.setSpeed(0.0F);
                if (mob.getNavigation() != null) {
                    mob.getNavigation().stop();
                }
                mob.hurtMarked = true;   // 让客户端也把速度同步为 0
            } else if (entity instanceof Player player) {
                IMMUNE_UNTIL.put(id, until);
            }
        }
        DiceGameMod.LOGGER.info("[星斗场] 已解冻本场 {} 个实体（仍在冻结 {}）",
                ids.size(), FROZEN.size());
    }

    // ------------------------------------------------------------------
    // 对外：玩家保护
    // ------------------------------------------------------------------

    public static boolean isFrozen(UUID id) {
        return FROZEN.containsKey(id);
    }

    /**
     * 给该玩家一段「免疫一切伤害」的保护（毫秒）。
     *
     * <p>H1：突击格传送后要 1 秒免疫，走的就是这张 {@link #IMMUNE_UNTIL} 表——和
     * {@link #thawAll} 里给玩家写免疫是同一套记账，所以拦伤害（{@link #onIncomingDamage}）
     * 与「怪物选不中」（{@link #onChangeTarget}）两处会同时生效，不需要再挂新订阅。</p>
     *
     * <p>叠加规则取<b>较晚</b>的到期时刻：调用方只想「至少保护到 now + millis」，
     * 不会把一场星斗场结束时的长免疫（{@code EXIT_IMMUNITY_TICKS}）缩短。</p>
     *
     * <p>已知边界：星斗伤害（{@code dice_game:arena}）在 {@link #onIncomingDamage} 里
     * 走的是「本场双方才放行」的分支，先于免疫判定返回，所以决斗进行中的星斗伤害不受
     * 这段免疫影响。地块触发与决斗不会同时发生，实务上不构成问题。</p>
     */
    public static void grantImmunity(UUID id, long ticks) {
        if (id == null || ticks <= 0L) {
            return;
        }
        long now = GameClock.now();
        long until = now + ticks;
        Long existing = IMMUNE_UNTIL.live(id, now);
        if (existing != null && existing > until) {
            until = existing;
        }
        IMMUNE_UNTIL.put(id, until);
    }

    /** 退出后一段时间内，持续阻止怪物锁定该玩家（比免疫更自然） */
    public static void calmAfterExit(UUID id, long ticks) {
        if (id == null) {
            return;
        }
        CALM_UNTIL.put(id, GameClock.now() + Math.max(0L, ticks));
    }

    /** 立刻停止清仇恨（下线时调用） */
    public static void clearCalming(UUID id) {
        if (id != null) {
            CALM_UNTIL.remove(id);
        }
    }

    /** 撤销该玩家的全部保护状态 */
    public static void clearProtection(UUID id) {
        if (id == null) {
            return;
        }
        FROZEN.remove(id);
        IMMUNE_UNTIL.remove(id);
        CALM_UNTIL.remove(id);
    }

    /**
     * 让半径内所有怪物放弃对该实体的仇恨（一次性）。
     *
     * <p>只靠 {@link LivingChangeTargetEvent} 挡「新锁定」是不够的：
     * 战斗开始前就已经锁定玩家的怪会带着老目标一路追过来（实测就是「有攻击欲望、伤害被拦」）。</p>
     */
    public static void clearAggroAgainst(Entity victim, double radius) {
        if (victim == null) {
            return;
        }
        for (Mob mob : victim.level().getEntitiesOfClass(Mob.class, victim.getBoundingBox().inflate(radius))) {
            if (mob.getTarget() == victim) {
                mob.setTarget(null);
            }
        }
    }

    /** 兼容旧名：清一次针对该实体的仇恨 */
    public static void calmNear(Entity center, double radius) {
        clearAggroAgainst(center, radius);
    }

    // ------------------------------------------------------------------
    // 事件：tick / 仇恨 / 伤害 / 回血 / 药水
    // ------------------------------------------------------------------

    @SubscribeEvent
    public static void onEntityTick(EntityTickEvent.Pre event) {
        if (FROZEN.isEmpty()) {
            return;   // 空闲零 tick：没有战斗时这个订阅必须立刻返回
        }
        Entity entity = event.getEntity();
        if (entity instanceof Player) {
            return;   // 玩家不取消 tick
        }
        if (FROZEN.containsKey(entity.getUUID())) {
            // 跌落虚空的冻结生物不再取消 tick，放行原版 onBelowWorld() 施加虚空伤害以便安全退出星斗场
            if (!entity.level().isClientSide()
                    && entity.getY() < (double) (entity.level().getMinBuildHeight() - 64)) {
                return;
            }
            // 取消实体 tick 也停掉了 LivingEntity.baseTick 的受击冷却。按原版每 tick 递减一次，
            // 否则进场前的 lastHurt 会一直抵扣主攻击，主攻击又会一直抵扣后续追击。
            if (!entity.level().isClientSide() && entity instanceof LivingEntity living && living.invulnerableTime > 0) {
                living.invulnerableTime--;
            }
            event.setCanceled(true);
        }
    }

    /** 玩家下线：清掉自己的保护状态，避免 Map 长期留下过期条目 */
    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof Player player) {
            clearProtection(player.getUUID());
        }
    }

    /**
     * 事件式「阻止锁定」：保护期内，怪物选不中该玩家。
     * 按 UUID 记账，两个玩家同时有离场保护也互不覆盖。
     */
    @SubscribeEvent
    public static void onChangeTarget(LivingChangeTargetEvent event) {
        LivingEntity target = event.getNewAboutToBeSetTarget();
        if (target == null) {
            return;
        }
        UUID id = target.getUUID();
        long now = GameClock.now();
        boolean calm = CALM_UNTIL.isLive(id, now);
        boolean immune = IMMUNE_UNTIL.isLive(id, now);
        if (calm || immune) {
            event.setCanceled(true);
        }
    }

    /**
     * 免疫：拦截一切伤害，只放行「本场双方互相造成的」星斗伤害、/kill 与虚空。
     *
     * <p>用伤害类型判断而不是全局开关：多实体同时受伤时不会互相「借道」，
     * 也不存在开关忘记复位的风险。</p>
     *
     * <p>用户裁定（m10503）：战斗期间只放行来自星斗场内双方的星斗伤害——
     * 场外玩家拿效果牌打进来（旧实现的「抢断」问题）在这里被拦掉。</p>
     */
    @SubscribeEvent
    public static void onIncomingDamage(LivingIncomingDamageEvent event) {
        var source = event.getSource();
        var type = source.typeHolder();
        if (source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)
                || type.is(net.minecraft.world.damagesource.DamageTypes.GENERIC_KILL)
                || type.is(net.minecraft.world.damagesource.DamageTypes.FELL_OUT_OF_WORLD)) {
            return;   // 优先放行：/kill、虚空及所有绕过无敌类处决伤害
        }
        if (type.is(ARENA_DAMAGE)) {
            // 星斗伤害：只认本场双方，场外的一律当普通伤害拦掉
            if (!ArenaBattles.arenaDamageAllowed(event.getEntity(), source)) {
                event.setCanceled(true);
            }
            return;
        }
        UUID id = event.getEntity().getUUID();
        // §重构第 1 步：决斗标签与冻结表取并集——标签是「闸门唯一真源」，
        // 冻结表只判 tick；即便某条路径漏了登记，只要标签在就照样拦。
        if (FROZEN.containsKey(id)
                || IMMUNE_UNTIL.isLive(id, GameClock.now())
                || com.besson.dice_game.combat.duel.DuelTag.isDueling(event.getEntity())) {
            event.setCanceled(true);
            return;
        }
        // 反击机制：玩家拥有反击层数（★ 2026-12 统一走 {@code Counters}）时，<b>伤害来源实体距离自身 ≤ 2.0 米</b>：
        // 拦截该次伤害 + 消耗 1 层反击 + 强制双方进入星斗场（该玩家作为守方）。
        //
        // ★ 口径变更（本次需求）：旧实现要求「直接近战」（{@code isDirect() && getDirectEntity() == attacker}），
        //   只有贴身挥砍才能触发；现在改为按<b>伤害来源实体的距离</b>判定 —— 2 米内的近战、投射物、
        //   法术（铁魔法钩子见 {@link RangedAttackJudge}）只要来源实体在 2 米内都算触发。
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer victim
                && !victim.isCreative()
                && !victim.isSpectator()
                && event.getSource().getEntity() instanceof LivingEntity attacker
                && attacker != victim
                && attacker.isAlive()
                && !attacker.isSpectator()
                && ArenaBattles.withinCounterRange(attacker, victim)) {
            // M1：反击决斗拦截前校验攻击者非创造/非旁观，且 PvP 时符合 PvP 开关与 canHarmPlayer
            boolean attackerEligible = true;
            if (attacker instanceof Player atkPlayer) {
                if (atkPlayer.isCreative() || atkPlayer.isSpectator()) {
                    attackerEligible = false;
                } else if (attacker instanceof net.minecraft.server.level.ServerPlayer atkSp) {
                    var server = victim.getServer();
                    if ((server != null && !server.isPvpAllowed()) || !atkSp.canHarmPlayer(victim)) {
                        attackerEligible = false;
                    }
                }
            }
            // ★ 2026-12：反击资源统一走 Counters（锦鲤主动 / 酒葫芦同口径），不再读旧版 KEY_COUNTER 印记。
            boolean hasCounter = attackerEligible && com.besson.dice_game.data.Counters.has(victim);
            boolean reentryBlocked = ArenaBattles.isInReentryCooldown(victim.getUUID())
                    || (attacker instanceof net.minecraft.server.level.ServerPlayer atkSp
                    && ArenaBattles.isInReentryCooldown(atkSp.getUUID()));
            if (hasCounter
                    && !reentryBlocked
                    && ArenaBattles.of(victim) == null
                    && ArenaBattles.of(attacker) == null) {
                // ★ 2026-12：伤害照旧拦截，但「开战 + 扣反击层」推迟到本 tick 收尾时复核。
                //   苦力怕自爆这类来源会在同一 tick 内先伤害再自我移除，当场建会话只会得到
                //   「0 tick 就以目标消失结束」的空场，客户端却已经收到开战包并起了 BGM。
                event.setCanceled(true);
                ArenaBattles.scheduleCounterDuel(victim, attacker);
            }
        }
    }

    /** 战斗期间拦截一切回血（生命恢复、药水、金苹果等）→ 血量完全不变 */
    @SubscribeEvent
    public static void onHeal(LivingHealEvent event) {
        if (FROZEN.containsKey(event.getEntity().getUUID())
                || com.besson.dice_game.combat.duel.DuelTag.isDueling(event.getEntity())) {
            event.setCanceled(true);
        }
    }

    /** 战斗中新获得的药水：立刻记录一次时长 */
    @SubscribeEvent
    public static void onEffectAdded(MobEffectEvent.Added event) {
        if (FROZEN.containsKey(event.getEntity().getUUID())) {
            ArenaEffects.recordNew(event.getEntity(), event.getEffectInstance());
        }
    }

    /**
     * 战斗期间药水到期：只拦截一次，并把该效果重置成 20 秒（星斗场最长时长）。
     * 退出时再由服务端会话把时长改回进场记录值，因此不会再次到期，也不会每 tick 触发。
     */
    @SubscribeEvent
    public static void onEffectExpired(MobEffectEvent.Expired event) {
        if (event.getEffectInstance() != null && com.besson.dice_game.combat.chase.PursuitLifecycle
                .isPursuit(event.getEffectInstance().getEffect())) return;
        LivingEntity entity = event.getEntity();
        if (!FROZEN.containsKey(entity.getUUID())) {
            return;
        }
        event.setCanceled(true);
        // 计时重置 + 发包同步统一交给 ArenaEffects（客户端 HUD 才不会提前消失）
        ArenaEffects.hold(entity, event.getEffectInstance());
    }

}
