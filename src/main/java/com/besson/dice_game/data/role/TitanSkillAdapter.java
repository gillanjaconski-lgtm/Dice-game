package com.besson.dice_game.data.role;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.combat.ArenaDamage;
import com.besson.dice_game.combat.ArenaTargets;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.combat.TargetSessions;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.RoleState;
import com.besson.dice_game.dice.DiceItem;
import com.besson.dice_game.tile.DiceMods;
import com.besson.dice_game.tile.TileEffect;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.joml.Vector3f;

/**
 * role_26 巨力怪神：两段式主动技能重做。
 *
 * <h2>状态机</h2>
 * <pre>
 *   第一段 onActive → 弹出「选择点数」(1~7 点 + 不重复随机地块)
 *      ↓ 确认选择（取消/超时不进冷却、不进黄圆）
 *   PENDING（3s = 60 tick 待发黄圆窗口，不进冷却）
 *      ├─ 3s 内再次按主动 → 第二段：写入 1~7 点定骰 → 激流 III 冲刺（20 tick，冲刺起至结束 1s 免伤）
 *      │   ├─ 冲刺每 tick：路径 3.5 格捕获活体并强力拉取跟随至终点
 *      │   └─ 冲刺结束瞬间：补扫终点 3.0 格 + 聚拢 + 100% 攻击力星斗伤害 + 潜能力量 + 主动冷却 + 立刻触发地块骰点
 *      └─ 3s 超时 / 切换角色 / 死亡 / 下线 → 清黄圆回退（不进冷却）
 * </pre>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class TitanSkillAdapter implements RoleSkill {

    /** 巨力怪神在 {@code RoleCards.NAMES} 里的编号（<b>1 起算</b>）= role_26。 */
    public static final int ROLE_TITAN = 26;

    /** 冲刺持续 tick：对齐原版三叉戟激流（startAutoSpinAttack 20 tick = 1.0s）。 */
    public static final int DASH_TICKS = 20;

    /** 原版激流 III 推进强度（1.5 + 0.75 * 2 = 3.0F，见 TridentItem#releaseUsing）。 */
    public static final float RIPTIDE_STRENGTH = 3.0F;

    /** 主动第一段选完点数后的待发黄圆窗口：3s = 60 tick。 */
    public static final int READY_WINDOW_TICKS = 60;

    /** 冲刺路径遇敌捕获半径（米 = 格）：3.5 米。 */
    public static final double PATH_PULL_RADIUS = 3.5D;

    /** 结束补充扫描伤害半径（米 = 格）：3 米。 */
    public static final double DAMAGE_RADIUS = 3.0D;

    /** 结束伤害系数：攻击力 × 100%。 */
    public static final double DMG_COEF = 1.0D;

    /** 冲刺结束后的免伤余量：1s = 20 tick（冲刺 20 + 结束后 20 = 40 tick 免伤）。 */
    public static final int IMMUNE_AFTER_TICKS = 20;

    /** 被动：自身触发强化路障时获得 +2 攻击力 / +2 护甲值，持续 60s（1200 tick）。 */
    public static final int BARRIER_BUFF_TICKS = 60 * 20;
    public static final String KEY_BARRIER_UNTIL = "dice_game_titan_barrier_until";
    private static final ResourceLocation MOD_BARRIER_ATK =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "titan_barrier_atk");
    private static final ResourceLocation MOD_BARRIER_ARMOR =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "titan_barrier_armor");

    /** 潜能：冲刺结束获得力量的持续秒数（不设人为等级上限，仅统计真实生物）。 */
    public static final int STRENGTH_SECONDS = 60;

    /** 路径拉取单轴最大跟随速度（格/tick），防过冲飞出。 */
    private static final double PATH_PULL_MAX_SPEED = 2.2D;

    /** 金色尘埃颜色：0xFFD700 = (1.0, 0.84, 0.0)。 */
    private static final DustParticleOptions GOLD_DUST =
            new DustParticleOptions(new Vector3f(1.0F, 0.84F, 0.0F), 1.0F);

    /** 巨力怪神免伤窗口到期 tick（玩家 UUID → 到期 gameTime）。 */
    private static final Map<UUID, Long> IMMUNE_UNTIL = new HashMap<>();

    /** 第一段选完 1~7 点后的待发状态（3s 黄圆窗口）。 */
    private record PendingCast(int point, TileEffect effect, long readyUntil) {
    }

    private static final Map<UUID, PendingCast> PENDING = new HashMap<>();

    /** 一次冲刺的状态。 */
    private static final class DashState {
        final ServerPlayer player;
        /** DASH 已冲 tick 数。 */
        int ticks;
        /** 上一 tick 的玩家位置（用于推导运动反方向做拖尾）。 */
        Vec3 lastPos;
        /** 冲刺路径与终点捕获的存活活体列表。 */
        final List<LivingEntity> captured = new ArrayList<>();
        /** 已捕获生物 UUID（去重），用于防止重复加入及潜能力量等级计数。 */
        final Set<UUID> attracted = new HashSet<>();

        DashState(ServerPlayer player) {
            this.player = player;
        }
    }

    private static final Map<UUID, DashState> ACTIVE = new HashMap<>();

    // ------------------------------------------------------------------
    // 主动技能（两段式）
    // ------------------------------------------------------------------

    @Override
    public boolean onActive(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        UUID uuid = player.getUUID();
        if (ACTIVE.containsKey(uuid)) {
            // 已经在冲刺中，忽略
            return false;
        }

        long now = player.level().getGameTime();
        PendingCast pending = PENDING.get(uuid);
        if (pending != null) {
            if (now < pending.readyUntil()) {
                // 第二段：3s 待发窗口内再次按主动 → 消费待发状态并冲刺
                PENDING.remove(uuid);
                RoleSkills.push(player);
                return startDash(player, pending);
            }
            // 已超时，清掉旧待发状态后走第一段重选
            PENDING.remove(uuid);
            RoleSkills.push(player);
        }

        // 第一段：构造 1~7 点定骰选项（复用 DiceMods.table 已有记录，缺位用不重复随机地块补齐）
        int maxPoints = DiceMods.REMOTE_MAX_EXTENDED;
        List<TileEffect> effects = new ArrayList<>(maxPoints);
        List<String> labels = new ArrayList<>(maxPoints);
        Random rng = new Random(player.getRandom().nextLong());
        Map<Integer, TileEffect> recorded = DiceMods.table(player);
        Set<TileEffect> used = new HashSet<>();
        for (int i = 1; i <= maxPoints; i++) {
            TileEffect old = recorded.get(i);
            if (old != null) {
                used.add(old);
            }
        }
        for (int i = 0; i < maxPoints; i++) {
            TileEffect e = recorded.get(i + 1);
            if (e == null) {
                e = pickUnused(rng, used);
                recorded.put(i + 1, e);
            }
            effects.add(e);
            used.add(e);
            labels.add((i + 1) + " 点 · " + e.label());
        }
        DiceMods.saveTable(player, effects);
        DiceMods.markTablePending(player);

        TargetSessions.requestOptions(player, "选择点数", labels, (sp, index) -> {
            if (index < 0 || index >= effects.size()) {
                return;
            }
            if (!sp.isAlive() || sp.isRemoved() || !isTitan(sp) || ACTIVE.containsKey(sp.getUUID())) {
                return;
            }
            int point = index + 1;
            TileEffect effect = effects.get(index);
            long readyUntil = sp.level().getGameTime() + READY_WINDOW_TICKS;
            PENDING.put(sp.getUUID(), new PendingCast(point, effect, readyUntil));
            RoleSkills.push(sp);
            sp.level().playSound(null, sp.blockPosition(),
                    SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.85F, 1.2F);
            DiceGameMod.LOGGER.info("[巨力怪神] {} 第一段确认定骰 {} 点（{}），进入 3s 待发窗口",
                    sp.getName().getString(), point, effect.label());
        });

        return true;
    }

    private static TileEffect pickUnused(Random rng, Set<TileEffect> used) {
        List<TileEffect> avail = new ArrayList<>();
        for (TileEffect e : TileEffect.all()) {
            if (!used.contains(e)) {
                avail.add(e);
            }
        }
        if (avail.isEmpty()) {
            return TileEffect.random(rng);
        }
        return avail.get(rng.nextInt(avail.size()));
    }

    /** 第二段：写入 1~7 点定骰，启动激流 III 冲刺与免伤窗口。 */
    private static boolean startDash(ServerPlayer player, PendingCast pending) {
        // 写入本次定骰，供冲刺落点 performRoll 精准消费
        DiceMods.setRemote(player, pending.point(), pending.effect());
        DiceMods.recordPoint(player, pending.point(), pending.effect());

        // 原版三叉戟激流 III 冲刺（TridentItem#releaseUsing）
        float yRot = player.getYRot();
        float xRot = player.getXRot();
        float f2 = -Mth.sin(yRot * ((float) Math.PI / 180.0F)) * Mth.cos(xRot * ((float) Math.PI / 180.0F));
        float f3 = -Mth.sin(xRot * ((float) Math.PI / 180.0F));
        float f4 = Mth.cos(yRot * ((float) Math.PI / 180.0F)) * Mth.cos(xRot * ((float) Math.PI / 180.0F));
        float f5 = Mth.sqrt(f2 * f2 + f3 * f3 + f4 * f4);
        if (f5 > 1.0E-5F) {
            f2 *= RIPTIDE_STRENGTH / f5;
            f3 *= RIPTIDE_STRENGTH / f5;
            f4 *= RIPTIDE_STRENGTH / f5;
        }
        boolean onGround = player.onGround();
        if (onGround && f3 < 0.35F) {
            f3 = 0.35F;
        }
        player.push(f2, f3, f4);
        player.hasImpulse = true;
        player.hurtMarked = true;
        player.fallDistance = 0.0F;
        player.startAutoSpinAttack(DASH_TICKS, 0.0F, ItemStack.EMPTY);
        if (onGround) {
            player.move(MoverType.SELF, new Vec3(0.0D, 1.1999999F, 0.0D));
        }

        Vec3 rawDir = new Vec3(f2, f3, f4);
        Vec3 dir = rawDir.lengthSqr() < 1.0E-6D ? player.getLookAngle() : rawDir.normalize();

        DashState st = new DashState(player);
        st.lastPos = player.position();
        ACTIVE.put(player.getUUID(), st);

        // 免伤窗口：冲刺 20 tick + 冲刺结束后 1s(20 tick) = 40 tick
        grantImmunity(player, DASH_TICKS + IMMUNE_AFTER_TICKS);

        player.level().playSound(null, player.blockPosition(),
                SoundEvents.WITHER_SHOOT, SoundSource.PLAYERS, 1.0F, 1.0F);

        DiceGameMod.LOGGER.info("[巨力怪神] {} 第二段激流冲刺启动 定骰={}点({}) dir=({}, {}, {})",
                player.getName().getString(), pending.point(), pending.effect().label(),
                String.format("%.2f", dir.x), String.format("%.2f", dir.y), String.format("%.2f", dir.z));

        // 保留既有被动联动
        ChipEngine.dispatchSkillCast(player, null);
        com.besson.dice_game.tile.TileProgress.triggerNearestBarrierNow(player);

        return true;
    }

    // ------------------------------------------------------------------
    // 每 tick 推进
    // ------------------------------------------------------------------

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (ACTIVE.isEmpty()) {
            return;
        }
        Iterator<Map.Entry<UUID, DashState>> it = ACTIVE.entrySet().iterator();
        while (it.hasNext()) {
            DashState st = it.next().getValue();
            ServerPlayer player = st.player;
            // 下线 / 死亡 / 移除 → 中止并清理（不再结算伤害）。
            if (player.isRemoved() || !player.isAlive() || player.isSpectator()) {
                it.remove();
                continue;
            }
            if (!(player.level() instanceof ServerLevel level)) {
                it.remove();
                continue;
            }
            if (tickDash(st, level)) {
                it.remove();
            }
        }
    }

    /**
     * 巨力怪神冲刺可捕获/结算的目标判定：仅限真实生物（{@link Player} 或 {@link Mob}），
     * 从根上排除盔甲架、矿车、船、载具及各类非生物装饰/假人实体，并复用统一保护谓词。
     */
    private static boolean isTitanTarget(ServerPlayer player, LivingEntity e) {
        return e != null && e != player
                && (e instanceof Player || e instanceof Mob)
                && ArenaTargets.isHarmableBy(player, e, false);
    }

    /**
     * 冲刺每 tick：防摔 + 路径遇敌捕获与跟随拉取 + 身后金色拖尾。
     *
     * @return {@code true} 表示冲刺已结束并完成结算，调用方应移除状态
     */
    private static boolean tickDash(DashState st, ServerLevel level) {
        ServerPlayer player = st.player;
        if (st.ticks >= DASH_TICKS || (st.ticks >= 2 && !player.isAutoSpinAttack())) {
            finishDash(st, level);
            return true;
        }
        st.ticks++;
        player.fallDistance = 0.0F;

        // 1. 路径扫描捕获：以玩家当前位置为中心、半径 PATH_PULL_RADIUS 捕获真实可伤害生物
        AABB scanBox = player.getBoundingBox().inflate(PATH_PULL_RADIUS);
        double rSq = PATH_PULL_RADIUS * PATH_PULL_RADIUS;
        List<LivingEntity> nearby = level.getEntitiesOfClass(LivingEntity.class, scanBox,
                e -> isTitanTarget(player, e) && e.distanceToSqr(player) <= rSq);
        for (LivingEntity e : nearby) {
            if (st.attracted.add(e.getUUID())) {
                st.captured.add(e);
            }
        }

        // 2. 将所有已捕获存活目标沿朝向玩家位置强力拉取跟随至终点
        Vec3 anchor = player.position().add(0.0D, 0.2D, 0.0D);
        Vec3 playerVel = player.getDeltaMovement();
        for (LivingEntity target : st.captured) {
            if (target == null || target.level() != level
                    || !isTitanTarget(player, target)) {
                continue;
            }
            Vec3 toPlayer = anchor.subtract(target.position());
            double vx = Mth.clamp(toPlayer.x * 0.6D + playerVel.x * 0.45D, -PATH_PULL_MAX_SPEED, PATH_PULL_MAX_SPEED);
            double vy = Mth.clamp(toPlayer.y * 0.6D + playerVel.y * 0.45D, -PATH_PULL_MAX_SPEED, PATH_PULL_MAX_SPEED);
            double vz = Mth.clamp(toPlayer.z * 0.6D + playerVel.z * 0.45D, -PATH_PULL_MAX_SPEED, PATH_PULL_MAX_SPEED);
            target.setDeltaMovement(vx, vy, vz);
            target.hasImpulse = true;
            target.hurtMarked = true;
            target.fallDistance = 0.0F;

            if ((st.ticks & 1) == 0) {
                level.sendParticles(GOLD_DUST,
                        target.getX(), target.getY() + target.getEyeHeight() * 0.5D, target.getZ(),
                        1, 0.1D, 0.1D, 0.1D, 0.0D);
            }
        }

        // 3. 身后金色拖尾
        Vec3 pos = player.position();
        Vec3 move = pos.subtract(st.lastPos);
        Vec3 backDir = move.lengthSqr() > 1.0E-4D ? move.normalize() : player.getLookAngle().normalize();
        Vec3 tail = pos.subtract(backDir.scale(1.5D)).add(0.0D, 0.9D, 0.0D);
        level.sendParticles(GOLD_DUST, tail.x, tail.y, tail.z,
                3, 0.12D, 0.12D, 0.12D, 0.0D);
        st.lastPos = pos;
        return false;
    }

    /**
     * 冲刺结束瞬间：补扫终点 3.0 米漏网活体 → 温和聚拢 → 100% 攻击力星斗伤害 → 潜能力量 → 主动冷却 → 立刻触发地块骰点。
     */
    private static void finishDash(DashState st, ServerLevel level) {
        ServerPlayer player = st.player;

        // ① 补扫终点 3.0 米内漏网真实可伤害生物加入 captured
        AABB endBox = player.getBoundingBox().inflate(DAMAGE_RADIUS);
        double endRSq = DAMAGE_RADIUS * DAMAGE_RADIUS;
        List<LivingEntity> endFound = level.getEntitiesOfClass(LivingEntity.class, endBox,
                e -> isTitanTarget(player, e) && e.distanceToSqr(player) <= endRSq);
        for (LivingEntity e : endFound) {
            if (st.attracted.add(e.getUUID())) {
                st.captured.add(e);
            }
        }

        // ② 100% 攻击力星斗伤害 + 终点温和聚拢
        double atk = player.getAttributeValue(Attributes.ATTACK_DAMAGE);
        int dmg = (int) Math.floor(atk * DMG_COEF);
        int hitCount = 0;
        for (LivingEntity target : st.captured) {
            if (target == null || target.level() != level
                    || !isTitanTarget(player, target)) {
                continue;
            }
            if (target.distanceToSqr(player) > 1.5D * 1.5D) {
                Vec3 diff = target.position().subtract(player.position());
                double horizLen = Math.hypot(diff.x, diff.z);
                double hx = horizLen > 1.0E-4D ? diff.x / horizLen : 1.0D;
                double hz = horizLen > 1.0E-4D ? diff.z / horizLen : 0.0D;
                Vec3 dest = new Vec3(player.getX() + hx * 1.1D, player.getY(), player.getZ() + hz * 1.1D);
                Vec3 fallback = player.position();
                if (level.noCollision(target, target.getBoundingBox().move(dest.subtract(target.position())))) {
                    target.teleportTo(dest.x, dest.y, dest.z);
                    target.setDeltaMovement(Vec3.ZERO);
                    target.hurtMarked = true;
                } else if (level.noCollision(target, target.getBoundingBox().move(fallback.subtract(target.position())))) {
                    target.teleportTo(fallback.x, fallback.y, fallback.z);
                    target.setDeltaMovement(Vec3.ZERO);
                    target.hurtMarked = true;
                }
                // 目标碰撞箱太大（两处均存在碰撞）则不硬传，避免将大型生物塞进实心墙窒息
            }
            target.fallDistance = 0.0F;
            level.sendParticles(GOLD_DUST,
                    target.getX(), target.getY() + 1.0D, target.getZ(),
                    3, 0.25D, 0.4D, 0.25D, 0.0D);
            ArenaDamage.apply(target, player, dmg);
            hitCount++;
        }

        level.sendParticles(GOLD_DUST,
                player.getX(), player.getY() + 1.0D, player.getZ(),
                8, 0.9D, 0.6D, 0.9D, 0.0D);
        player.level().playSound(null, player.blockPosition(),
                SoundEvents.GENERIC_EXPLODE.value(), SoundSource.PLAYERS, 0.9F, 1.2F);

        // ③ 潜能突破：60s 等级 = 捕获真实生物数量的力量（不设人为硬上限）
        int count = st.attracted.size();
        if (RoleState.potential(player) && count > 0) {
            int amp = Math.max(0, count - 1);
            player.addEffect(new MobEffectInstance(
                    MobEffects.DAMAGE_BOOST, STRENGTH_SECONDS * 20, amp, false, true, true));
            DiceGameMod.LOGGER.info("[巨力怪神] {} 潜能：捕获 {} 只 → 力量 {}（{}s）",
                    player.getName().getString(), count, amp + 1, STRENGTH_SECONDS);
        }

        // ④ 启动主动冷却
        int cd = Math.max(1, Skills.cooldownOf(ROLE_TITAN));
        RoleSkills.startCooldown(player, cd * 20, cd * 20);

        DiceGameMod.LOGGER.info("[巨力怪神] {} 冲刺结算：{} 个目标 × {} 星斗伤害（attracted={}，冷却 {}s），立即触发地块骰点",
                player.getName().getString(), hitCount, dmg, count, cd);

        // ⑤ 落点立刻触发地块骰点（不消耗骰子冷却，精准消费刚才写入的 1~7 点定骰）
        DiceItem.performRoll(player, false, 0);
    }

    // ------------------------------------------------------------------
    // 免伤（照 ArenaFreeze 范式，本类自维护，不改星斗场全局逻辑）
    // ------------------------------------------------------------------

    /** 登记免伤窗口：到期 tick 取「较晚者」（与 ArenaFreeze.grantImmunity 同口径）。 */
    public static void grantImmunity(ServerPlayer player, long ticks) {
        if (player == null || ticks <= 0L) {
            return;
        }
        long now = player.level().getGameTime();
        long until = now + ticks;
        Long existing = IMMUNE_UNTIL.get(player.getUUID());
        if (existing != null && existing > until && existing > now) {
            until = existing;
        }
        IMMUNE_UNTIL.put(player.getUUID(), until);
    }

    /** 该玩家当前是否在巨力怪神免伤窗口内。 */
    public static boolean isImmune(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        Long until = IMMUNE_UNTIL.get(player.getUUID());
        long now = player.level().getGameTime();
        if (until == null) {
            return false;
        }
        if (until <= now) {
            IMMUNE_UNTIL.remove(player.getUUID());
            return false;
        }
        return true;
    }

    /**
     * 巨力怪神免伤窗口内拦截「大部分伤害」（照 {@code ArenaFreeze.onIncomingDamage} 范式）。
     * 窗口内除 {@code GENERIC_KILL}（/kill）、{@code FELL_OUT_OF_WORLD}（虚空）外全部取消，
     * 含星斗伤害（arena）。免疫的是自己受到的伤害，不影响自己攻击别人。
     */
    @SubscribeEvent
    public static void onIncomingDamage(LivingIncomingDamageEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (!isImmune(player)) {
            return;
        }
        var type = event.getSource().typeHolder();
        // 只放行：/kill、虚空及绕过无敌类强制处决伤害。
        if (event.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)
                || type.is(DamageTypes.GENERIC_KILL)
                || type.is(DamageTypes.FELL_OUT_OF_WORLD)) {
            return;
        }
        // 其余全部免疫（含星斗伤害 arena）。
        event.setCanceled(true);
    }

    // ------------------------------------------------------------------
    // 清理
    // ------------------------------------------------------------------

    /** 这个玩家当前装备的是不是巨力怪神（role_26）。 */
    public static boolean isTitan(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_TITAN;
    }

    /** 被动：自身触发强化路障 → +2 攻击力 / +2 护甲值 60s（重复触发刷新为 60s），同步黄圆。 */
    public static void onBarrierBoostTriggered(ServerPlayer player) {
        if (player == null) {
            return;
        }
        long now = player.level().getGameTime();
        player.getPersistentData().putLong(KEY_BARRIER_UNTIL, now + BARRIER_BUFF_TICKS);
        var atk = player.getAttribute(Attributes.ATTACK_DAMAGE);
        if (atk != null) {
            atk.removeModifier(MOD_BARRIER_ATK);
            atk.addTransientModifier(new AttributeModifier(
                    MOD_BARRIER_ATK, 2.0D, AttributeModifier.Operation.ADD_VALUE));
        }
        var armor = player.getAttribute(Attributes.ARMOR);
        if (armor != null) {
            armor.removeModifier(MOD_BARRIER_ARMOR);
            armor.addTransientModifier(new AttributeModifier(
                    MOD_BARRIER_ARMOR, 2.0D, AttributeModifier.Operation.ADD_VALUE));
        }
        RoleSkills.push(player);
    }

    /** 主动二段 3s 待发窗口的剩余 tick。 */
    public static int readyRemainingTicks(ServerPlayer player) {
        if (player == null || !isTitan(player)) {
            return 0;
        }
        PendingCast pending = PENDING.get(player.getUUID());
        if (pending == null) {
            return 0;
        }
        long left = pending.readyUntil() - player.level().getGameTime();
        return left > 0L ? (int) Math.min(READY_WINDOW_TICKS, left) : 0;
    }

    /** 巨力怪神黄圆时长：优先展示主动二段 3s 待发窗口，否则展示强化路障 60s（+2 攻/+2 甲）。 */
    public static int[] hudDuration(ServerPlayer player) {
        int ready = readyRemainingTicks(player);
        if (ready > 0) {
            return new int[]{ready, READY_WINDOW_TICKS};
        }
        return new int[]{barrierRemainingTicks(player), BARRIER_BUFF_TICKS};
    }

    /** 强化路障 +2 攻/+2 甲的剩余 tick（供 RoleSkills 黄圆使用）。 */
    public static int barrierRemainingTicks(ServerPlayer player) {
        if (player == null || !isTitan(player)) {
            return 0;
        }
        long until = player.getPersistentData().getLong(KEY_BARRIER_UNTIL);
        if (until <= 0L) {
            return 0;
        }
        long left = until - player.level().getGameTime();
        return left > 0L ? (int) Math.min(BARRIER_BUFF_TICKS, left) : 0;
    }

    private static void clearBarrierBuff(ServerPlayer player) {
        player.getPersistentData().remove(KEY_BARRIER_UNTIL);
        var atk = player.getAttribute(Attributes.ATTACK_DAMAGE);
        if (atk != null) {
            atk.removeModifier(MOD_BARRIER_ATK);
        }
        var armor = player.getAttribute(Attributes.ARMOR);
        if (armor != null) {
            armor.removeModifier(MOD_BARRIER_ARMOR);
        }
    }

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        long now = player.level().getGameTime();
        boolean dirtyHud = false;

        // 3s 待发窗口超时 / 切角 / 死亡回退（不消耗冷却）
        PendingCast pending = PENDING.get(player.getUUID());
        if (pending != null && (now >= pending.readyUntil() || !isTitan(player) || !player.isAlive() || player.isRemoved())) {
            PENDING.remove(player.getUUID());
            dirtyHud = true;
        }

        // 强化路障 60s buff 到期清理
        long until = player.getPersistentData().getLong(KEY_BARRIER_UNTIL);
        if (until > 0L && (!isTitan(player) || now >= until)) {
            clearBarrierBuff(player);
            dirtyHud = true;
        }

        if (dirtyHud) {
            RoleSkills.push(player);
        }
    }

    /** 被动：从地面拾取新路障时自动转化为强化路障（背包已有旧路障不动）。 */
    @SubscribeEvent
    public static void onPickupRoadblock(ItemEntityPickupEvent.Pre event) {
        if (!(event.getPlayer() instanceof ServerPlayer player)
                || event.canPickup() == TriState.FALSE
                || !isTitan(player)) {
            return;
        }
        var rb = DiceGameMod.CARDS.get(DiceGameMod.CARDS_KEY_ROADBLOCK);
        var det = DiceGameMod.CARDS.get(DiceGameMod.CARDS_KEY_DETERRENCE);
        if (rb == null || det == null) {
            return;
        }
        ItemStack stack = event.getItemEntity().getItem();
        if (!stack.isEmpty() && stack.is(rb.get())) {
            event.getItemEntity().setItem(new ItemStack(det.get(), stack.getCount()));
        }
    }

    public static void clearAll() {
        ACTIVE.clear();
        PENDING.clear();
        IMMUNE_UNTIL.clear();
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            ACTIVE.remove(sp.getUUID());
            PENDING.remove(sp.getUUID());
            IMMUNE_UNTIL.remove(sp.getUUID());
            clearBarrierBuff(sp);
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        clearAll();
    }
}
