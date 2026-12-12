package com.besson.dice_game.combat;

import com.besson.dice_game.util.Notify;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.config.Economy;
import com.besson.dice_game.data.RoleEquip;
import com.besson.dice_game.data.RoleState;
import com.besson.dice_game.mobeffect.Bounty;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * 枪匠 · 潜能突破副技能：朝「持悬赏目标」冲刺 → 命中后跃起 → 最高点向下 5 连发（§163）。
 *
 * <p>与主动技能同一个 T 键：主动在冷却中、且已潜能突破、且场上存在持悬赏的目标时，
 * 按 T 直接走这一条，不弹任何界面（用户要求「副技能按下即取视线目标、无提示字幕」）。</p>
 *
 * <p>规则（用户 m16710 全部按默认批准）：</p>
 * <ul>
 *   <li>冲刺穿透其它实体，只有持悬赏的目标算「撞到」；</li>
 *   <li>撞到后跃起高度 = 目标碰撞箱高度 × 2（从脚底算）；</li>
 *   <li>落空 = 原地结束、不跃起、照常退 3.4 秒副技能冷却；</li>
 *   <li>5 发子弹每发都是一次「无过程星斗场战斗」（{@link SilentDuel}），每发命中都把悬赏重置到 3 秒；</li>
 *   <li>子弹朝自身正下方，没越过目标就打在空地上、不给伤害。</li>
 * </ul>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class GunsmithBreak {

    /** 冲刺水平速度（格/tick） */
    private static final double DASH_SPEED = 1.9D;
    /**
     * 冲刺命中判定的外扩半径。
     *
     * <p>§173：0.85 → **0.15**。外扩 0.85 格等于「离目标还有一格多就判命中」，
     * 玩家看到的跃起点离目标还有两三个身位。扫掠盒本来就覆盖整段位移，
     * 不需要靠外扩防穿透，外扩只用来吃掉浮点误差与贴边擦过。</p>
     */
    private static final double HIT_PAD = 0.15D;
    /**
     * §173：「水平距离已贴近目标」的兜底判定容差。
     *
     * <p>旧值 0.9 同样导致提前跃起；现在只要贴到碰撞箱外一点点就算命中，
     * 配合扫掠盒即可保证「几乎贴脸才起跳」。</p>
     */
    private static final double CONTACT_PAD = 0.3D;
    /** 冲刺阶段最长 tick 数（落空判定） */
    /** §170：冲刺窗口对齐铁魔法伏特打击的 10 tick（0.5 秒）。 */
    private static final int DASH_TIMEOUT = 10;
    /** 搜索半径 */
    /**
     * §170：搜索半径与冲刺窗口匹配。窗口 10 tick × 1.9 格/tick ≈ 19 格，
     * 搜索半径设 18 是为了「选到的目标一定够得着」，不让玩家点了个 40 格外的怪然后原地落空。
     */
    private static final double SEARCH = 18.0D;
    /** 子弹发数与间隔 */
    private static final int SHOTS = 5;
    private static final int SHOT_INTERVAL = 2;
    /** 每发命中后把悬赏压到多少秒 */
    private static final int BOUNTY_AFTER_HIT = 3;
    /**
     * §174：跃起时保留的水平（向前）动量，格/tick。
     *
     * <p>伏特打击命中后是<b>向后</b>弹开，枪匠这里反过来——继续朝目标方向越过去，
     * 观感才是「撞上去把目标甩在身后、从头顶压着打」。</p>
     *
     * <p>数值不能大：0.42 配合 vy（顶点 ≈ 目标高度 + 0.6）大约在起跳后 6~8 tick 到达顶点，
     * 水平位移 2~3 格，刚好从目标身上越到它的另一侧；给到 1.0 以上就是「飞走了」，
     * 5 连射会打在自己身后的空地。</p>
     */
    private static final double JUMP_FORWARD = 0.42D;

    private enum Phase {
        DASH, JUMP, FIRE
    }

    private static final class Run {
        final ServerPlayer player;
        final LivingEntity target;
        /** 冲刺方向（水平单位向量），§165 起每 tick 复用以保证纯水平 */
        Vec3 dir = Vec3.ZERO;
        /** 这一趟最多冲多少 tick（§168：按到目标的距离算，不许一路冲到底） */
        int maxTicks = DASH_TIMEOUT;
        Phase phase = Phase.DASH;
        int ticks;
        long fireAt;
        int shots;
        double startY;

        Run(ServerPlayer player, LivingEntity target) {
            this.player = player;
            this.target = target;
        }
    }

    private static final Map<UUID, Run> ACTIVE = new HashMap<>();

    private GunsmithBreak() {
    }

    // ------------------------------------------------------------------
    // 入口
    // ------------------------------------------------------------------

    /**
     * 尝试施放副技能。
     *
     * @return true = 已经开始冲刺（调用方不要再走默认冷却提示）
     */
    public static boolean tryCast(ServerPlayer player) {
        return tryCast(player, false);
    }

    /**
     * §171：带失败原因的版本。主技能冷却中按 T 走这里——
     * 以前 {@link #tryCast(ServerPlayer)} 失败时静默返回 false，玩家只会看到
     * 「技能冷却中」这一句，根本不知道是没突破、副技能在冷却，还是附近没目标。
     *
     * @param notify true = 失败时给玩家一句说明
     */
    public static boolean tryCast(ServerPlayer player, boolean notify) {
        if (player == null) {
            return false;
        }
        if (ACTIVE.containsKey(player.getUUID())) {
            return false;
        }
        if (RoleEquip.equipped(player) != RoleSkills.ROLE_GUNSMITH) {
            return false;
        }
        if (!RoleState.potential(player)) {
            if (notify) {
                Notify.to(player, "notice.dice_game.subskill_locked", 0xFFFF7A7A);
            }
            return false;
        }
        if (RoleSkills.subRemain(player) > 0) {
            if (notify) {
                Notify.to(player, "notice.dice_game.subskill_cd", 0xFFFFD75E,
                        RoleSkills.subRemain(player) / 20 + 1);
            }
            return false;
        }
        LivingEntity target = findTarget(player);
        if (target == null) {
            if (notify) {
                Notify.to(player, "notice.dice_game.no_dash_target", 0xFFFF7A7A, (int) SEARCH);
            }
            return false;
        }
        // ★ 2026-11-21：文案写「获得 1s 伤害免疫」，原实现 = 原版无敌帧 10 tick（0.5s），
        //   按用户裁定「代码跟随文案」改为 20 tick = 1.0s。
        //   （invulnerableTime > 10 期间伤害被拦或只结算增量；这里取 20 让整段冲刺都免伤。）
        player.invulnerableTime = 20;
        // §168：方向 = **朝向目标**（水平），动量给大，但冲程按距离截断——
        // 之前方向取视线、时长又写死 24 tick（1.35×24 ≈ 32 格），所以怎么按都「冲老长」。
        Vec3 dir = new Vec3(target.getX() - player.getX(), 0.0D, target.getZ() - player.getZ());
        if (dir.lengthSqr() < 1.0E-4D) {
            dir = player.getLookAngle().multiply(1.0D, 0.0D, 1.0D);
        }
        dir = dir.lengthSqr() < 1.0E-4D ? new Vec3(0.0D, 0.0D, 1.0D) : dir.normalize();
        double gap = Math.hypot(target.getX() - player.getX(), target.getZ() - player.getZ());
        // §169：照铁魔法伏特打击的做法——**一次性冲量**，用「旧速度 lerp 0.75」叠上去，
        // 而不是每 tick 硬压。硬压会与玩家自己的方向键输入互相打架（一顿一顿/像瞬移）。
        // 另外必须先置 hasImpulse，否则服务端不会给客户端发 motion 包。
        player.hasImpulse = true;
        Vec3 impulse = new Vec3(dir.x * DASH_SPEED, 0.0D, dir.z * DASH_SPEED);
        Vec3 old = player.getDeltaMovement();
        player.setDeltaMovement(
                net.minecraft.util.Mth.lerp(0.75D, old.x, impulse.x), 0.0D,
                net.minecraft.util.Mth.lerp(0.75D, old.z, impulse.z));
        player.hurtMarked = true;
        player.fallDistance = 0.0F;
        SpinHelper.setSpinning(player, true);
        player.level().playSound(null, player.blockPosition(),
                SoundEvents.TRIDENT_THROW.value(), SoundSource.PLAYERS, 1.0F, 1.0F);
        Run run = new Run(player, target);
        run.dir = dir;
        // 冲程 = 到目标的距离 + 2 格余量，除以每 tick 速度；至少 3 tick、最多 DASH_TIMEOUT
        run.maxTicks = Math.max(3, Math.min(DASH_TIMEOUT,
                (int) Math.ceil((gap + 2.0D) / DASH_SPEED)));
        ACTIVE.put(player.getUUID(), run);
        DiceGameMod.LOGGER.info("[枪匠] {} 冲刺 → {}", player.getName().getString(),
                target.getName().getString());
        return true;
    }

    /** 视线锥 5° 内、最近的一名持悬赏生物。 */
    /**
     * §172：**不再用视线锥**（原来 5°）。
     *
     * <p>用户反馈「大部分生物都冲不了，只有史莱姆能冲」：旧实现拿玩家的视线方向去点
     * <b>目标的眼部坐标</b>（`e.getEyePosition()`），并要求和视线夹角 &lt; 5°。
     * 史莱姆眼高只有 0.4 格，平视正对；而铁傀儡眼高 2.53、坚守者 2.9，
     * 玩家平视时「到眼睛」的向量被抬高了近 30°，直接判不合格 → 只有矮生物能选。</p>
     *
     * <p>现在改成：在 18 格内所有带悬赏的活体里，按<b>水平距离</b>取最近的一个，
     * 只要求它在玩家前方半球（点积 &gt; 0，防止朝背后冲）。这样高低胖瘦一视同仁。</p>
     */
    private static LivingEntity findTarget(ServerPlayer player) {
        AABB box = player.getBoundingBox().inflate(SEARCH);
        List<LivingEntity> list = player.level().getEntitiesOfClass(LivingEntity.class, box,
                e -> e != player && Bounty.has(e) && ArenaTargets.isHarmableBy(player, e, false));
        if (list.isEmpty()) {
            return null;
        }
        Vec3 look = player.getLookAngle();
        Vec3 flatLook = new Vec3(look.x, 0.0D, look.z);
        flatLook = flatLook.lengthSqr() < 1.0E-4D ? new Vec3(0.0D, 0.0D, 1.0D) : flatLook.normalize();
        LivingEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (LivingEntity e : list) {
            AABB bb = e.getBoundingBox();
            double cx = (bb.minX + bb.maxX) * 0.5D;
            double cz = (bb.minZ + bb.maxZ) * 0.5D;
            Vec3 flat = new Vec3(cx - player.getX(), 0.0D, cz - player.getZ());
            double dist = flat.length();
            if (dist > 1.0E-3D && flat.normalize().dot(flatLook) < 0.0D) {
                continue;   // 在背后，不选
            }
            if (dist < bestDist) {
                bestDist = dist;
                best = e;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------
    // 推进
    // ------------------------------------------------------------------

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (ACTIVE.isEmpty()) {
            return;
        }
        long now = event.getServer().overworld().getGameTime();
        Iterator<Map.Entry<UUID, Run>> it = ACTIVE.entrySet().iterator();
        List<Run> finished = new ArrayList<>();
        while (it.hasNext()) {
            Run run = it.next().getValue();
            ServerPlayer player = run.player;
            if (player.isRemoved() || !player.isAlive() || run.target.isRemoved()
                    || !run.target.isAlive() || player.level() != run.target.level()) {
                it.remove();
                finished.add(run);
                continue;
            }
            switch (run.phase) {
                case DASH -> {
                    SpinHelper.keepSpinning(player);
                    run.ticks++;
                    Vec3 vel = new Vec3(run.dir.x * DASH_SPEED, 0.0D, run.dir.z * DASH_SPEED);
                    // §166：判定改成**扫掠盒**。以前只拿「当前位置」的碰撞箱去撞目标，
                    // 一 tick 走 1.35 格、目标只有 0.6 宽，经常整帧跨过去 → 表现为「穿过目标继续冲」。
                    // 现在把本 tick 的起点与终点并成一个盒子，再按 HIT_PAD 外扩，形成一条胶囊走廊。
                    AABB from = player.getBoundingBox();
                    AABB swept = from.minmax(from.move(vel)).inflate(HIT_PAD);
                    AABB tb = run.target.getBoundingBox();
                    // §173：除了扫掠盒，再加一条「水平距离已贴近目标」的判据：
                    // 高速冲刺时扫掠盒偶尔仍会擦边而过，用距离兜一层。
                    // 但**必须**先确认两者在同一高度带——否则站在地面朝山顶的怪冲，
                    // 一经过它的 x/z 就会凭空跃起。
                    double gap = Math.hypot(run.target.getX() - player.getX(),
                            run.target.getZ() - player.getZ());
                    boolean sameLevel = from.maxY > tb.minY + 0.05D && from.minY < tb.maxY + 0.05D;
                    boolean reach = gap <= run.target.getBbWidth() * 0.5D + CONTACT_PAD;
                    if (sameLevel && (reach || swept.intersects(tb.inflate(HIT_PAD)))) {
                        // 撞到：跃起。§166 高度改为「刚好越过目标」——每 tick 重力 0.08，
                        // 顶点 = vy²/(2×0.08) = vy²/0.16，所以 vy = sqrt(0.16 × apex)。
                        double apex = Math.max(1.4D, run.target.getBoundingBox().getYsize() + 0.6D);
                        double vy = Math.sqrt(0.16D * apex);
                        // 落点要压到目标头顶：给一点朝目标的水平漂移
                        Vec3 drift = new Vec3(run.target.getX() - player.getX(), 0.0D,
                                run.target.getZ() - player.getZ());
                        drift = drift.lengthSqr() < 1.0E-4D ? Vec3.ZERO : drift.normalize();
                        // §174：跃起时保留**向前**的动量（伏特打击命中后是向后弹，我们反过来）。
                        // 冲刺方向就是 run.dir，用它乘一个较小的系数，既能跨过目标头顶，
                        // 又不会一冲就飞出 3~4 格导致「5 连射打在自己身后」。
                        player.setDeltaMovement(drift.x * JUMP_FORWARD, vy, drift.z * JUMP_FORWARD);
                        player.hurtMarked = true;
                        // §169：照着铁魔法伏特打击，玩家抬升走 connection.teleport，
                        // 直接改 delta 的 Y 常被服务端的玩家位置校验拉回去（表现为「跃不起来/塌回地面」）。
                        // M3：抬升前校验上方净空，按可用净空抬升；无净空则仅给速度不硬传，防卡进天花板窒息。
                        double lift = 0.0D;
                        for (double candidate : new double[]{1.0D, 0.75D, 0.5D, 0.25D}) {
                            if (player.level().noCollision(player,
                                    player.getBoundingBox().move(0.0D, candidate, 0.0D))) {
                                lift = candidate;
                                break;
                            }
                        }
                        if (lift > 0.0D) {
                            player.connection.teleport(player.getX(), player.getY() + lift, player.getZ(),
                                    player.getYRot(), player.getXRot());
                        }
                        run.startY = player.getY();
                        run.phase = Phase.JUMP;
                        run.ticks = 0;
                        // §173：跃起瞬间收起激流旋转姿势——之前只在整段结束时才收，
                        // 于是「跃起 + 下落 + 5 连射」全程都挂着第三人称的旋转动作。
                        SpinHelper.setSpinning(player, false);
                        DiceGameMod.LOGGER.info("[枪匠] 命中 {}，跃起顶点 {} 格",
                                run.target.getName().getString(), String.format("%.2f", apex));
                        continue;
                    }
                    if (run.ticks > run.maxTicks) {
                        // 落空：原地结束、不跃起、照常进 3.4 秒冷却
                        it.remove();
                        finished.add(run);
                        continue;
                    }
                    // §169：撞墙即停（照伏特打击的 noCollision 判定）。
                    // 不判的话冲刺会贴着墙一路滑到 maxTicks，看起来就是「冲老长」。
                    if (player.horizontalCollision) {
                        DiceGameMod.LOGGER.info("[枪匠] 冲刺撞墙，落地收招");
                        it.remove();
                        finished.add(run);
                        continue;
                    }
                    // 每 tick 重新压速度（纯水平、无重力下沉）：只设一次会被重力/摩擦吃掉。
                    // §169：改成铁魔法伏特打击那种「向目标速度 lerp 0.75」——
                    // 硬 set 会与玩家自己按方向键的输入互相打架，看起来一顿一顿的。
                    Vec3 old = player.getDeltaMovement();
                    player.setDeltaMovement(
                            net.minecraft.util.Mth.lerp(0.75D, old.x, vel.x), 0.0D,
                            net.minecraft.util.Mth.lerp(0.75D, old.z, vel.z));
                    player.hurtMarked = true;
                    player.fallDistance = 0.0F;
                }
                case JUMP -> {
                    // §173：跃起阶段不再 keepSpinning —— 旋转姿势在起跳那一刻已经收掉了。
                    run.ticks++;
                    boolean apex = player.getDeltaMovement().y <= 0.0D
                            && player.getY() > run.startY - 0.05D;
                    if (apex || run.ticks > 40) {
                        run.phase = Phase.FIRE;
                        run.ticks = 0;
                        run.shots = 0;
                        run.fireAt = now;
                        DiceGameMod.LOGGER.info("[枪匠] 到达最高点，开始 {} 连射", SHOTS);
                    }
                }
                case FIRE -> {
                    run.ticks++;
                    if (now >= run.fireAt && run.shots < SHOTS) {
                        fire(player, run.target);
                        run.shots++;
                        run.fireAt = now + SHOT_INTERVAL;
                    }
                    if (run.shots >= SHOTS) {
                        it.remove();
                        finished.add(run);
                    } else if (run.ticks > 60) {
                        it.remove();
                        finished.add(run);
                    }
                }
                default -> {
                    it.remove();
                    finished.add(run);
                }
            }
        }
        for (Run run : finished) {
            SpinHelper.setSpinning(run.player, false);
            RoleSkills.startSubCooldown(run.player,
                    Math.max(1, Economy.gunsmithSubCooldownTicks));
        }
    }

    /** 打一发：只有目标在「自身正下方柱体」里才算命中。 */
    private static void fire(ServerPlayer player, LivingEntity target) {
        double px = player.getX();
        double py = player.getY();
        double pz = player.getZ();
        // §175：柱体稍微放宽（±1.2 格、向上 1.5、向下 4.5）。
        // 跃起带前冲以后，顶点常落在目标正上方偏前一点，旧 ±0.7 会让「看着打中了」判成落空。
        AABB column = new AABB(px - 1.2D, py - 4.5D, pz - 1.2D, px + 1.2D, py + 1.5D, pz + 1.2D);
        if (player.level() instanceof ServerLevel serverLevel) {
            serverLevel.sendParticles(ParticleTypes.ELECTRIC_SPARK, px, py - 0.2D, pz,
                    14, 0.18D, 0.35D, 0.18D, 0.06D);
        }
        player.level().playSound(null, player.blockPosition(),
                SoundEvents.TRIDENT_RIPTIDE_1.value(), SoundSource.PLAYERS, 0.9F, 1.5F);
        if (!column.intersects(target.getBoundingBox())) {
            DiceGameMod.LOGGER.info("[枪匠] 子弹打在空地上（目标不在正下方）");
            return;
        }
        if (!ArenaTargets.isHarmableBy(player, target, false)) {
            return;
        }
        int dealt = SilentDuel.strike(player, target, 0.0D);
        if (target.isAlive()) {
            Bounty.apply(target, BOUNTY_AFTER_HIT);
        }
        DiceGameMod.LOGGER.info("[枪匠] 子弹命中 {}，实扣 {}，悬赏压到 {} 秒",
                target.getName().getString(), dealt, BOUNTY_AFTER_HIT);
    }

    /** 退出 / 登出 / 关服清理 */


    public static void clearAll() {
        for (Run run : ACTIVE.values()) {
            SpinHelper.setSpinning(run.player, false);
        }
        ACTIVE.clear();
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            Run run = ACTIVE.remove(sp.getUUID());
            if (run != null) {
                SpinHelper.setSpinning(run.player, false);
            }
        }
    }

    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            Run run = ACTIVE.remove(sp.getUUID());
            if (run != null) {
                SpinHelper.setSpinning(run.player, false);
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            Run run = ACTIVE.remove(sp.getUUID());
            if (run != null) {
                SpinHelper.setSpinning(run.player, false);
            }
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        clearAll();
    }
}
