package com.besson.dice_game.mob;

import java.util.Comparator;
import java.util.List;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.data.CoinDropItem;
import com.besson.dice_game.data.Coins;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * 小浣熊（小偷）。
 *
 * <p>行为：生成 3 秒后开始靠近玩家；被十字准星注视时逃跑；3D 距离 1 格内偷星币（最多 4 枚），
 * 偷完立刻逃向离自己最近的其他玩家；冷却后再接近。</p>
 *
 * <p><b>刻意不实现 {@code Enemy}</b>（2026-10-31 裁定）：它是盗贼不是战斗单位，
 * 依靠速度和偷窃，<b>没有反击能力</b>。{@code BattleRules.counterAvailable()} 对非 Enemy
 * 返回 false，所以它在星斗场里不会触发反击轮；靠 {@code ArenaTargets} 的
 * 「可攻击即可开战」规则，它依然可以被拉进星斗场。</p>
 */
public class RaccoonThiefEntity extends PathfinderMob {

    private static final int SPAWN_GRACE = 60;
    private static final int FLEE_TICKS = 65;      // 3.25s
    private static final int COOLDOWN_TICKS = 60;  // 3s
    private static final double STEAL_DISTANCE = 1.6D;
    private static final int MAX_STEAL = 4;
    private static final double LOOK_RANGE = 16.0D;
    /** 无人交互且未携带金币时的最大闲置存活时间（10 分钟 = 12000 tick），防长跑服无限堆积且不吞玩家金币。 */
    private static final int IDLE_DESPAWN_TICKS = 12000;

    private enum State { IDLE, APPROACH, FLEE, COOLDOWN }

    private State state = State.IDLE;
    private int graceTicks = SPAWN_GRACE;
    private int fleeTicks;
    private int cooldownTicks;
    private int navTimer;
    private int idleTicks;

    /** 身上携带的星币（初始 5） */
    private int carriedCoins = 0;

    public RaccoonThiefEntity(EntityType<? extends RaccoonThiefEntity> type, Level level) {
        super(type, level);
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 12.0D)
                .add(Attributes.MOVEMENT_SPEED, 0.32D)
                .add(Attributes.FOLLOW_RANGE, 16.0D)
                .add(Attributes.ATTACK_DAMAGE, 0.0D)
                .add(Attributes.ARMOR, 0.0D);
    }

    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(0, new FloatGoal(this));
        // 用户 m04153 #30：无目标时像僵尸一样原地游荡
        this.goalSelector.addGoal(3, new net.minecraft.world.entity.ai.goal.RandomStrollGoal(this, 1.0D));
        this.goalSelector.addGoal(4, new net.minecraft.world.entity.ai.goal.LookAtPlayerGoal(this,
                net.minecraft.world.entity.player.Player.class, 8.0F));
    }

    // ------------------------------------------------------------------
    // 主逻辑
    // ------------------------------------------------------------------

    @Override
    public void tick() {
        super.tick();
        if (this.level().isClientSide()) {
            return;
        }
        if (this.graceTicks > 0) {
            this.graceTicks--;
            return;
        }
        if (this.fleeTicks > 0) {
            this.fleeTicks--;
        }
        if (this.cooldownTicks > 0) {
            this.cooldownTicks--;
        }
        if (this.navTimer > 0) {
            this.navTimer--;
        }

        ServerPlayer nearest = this.nearestPlayer();

        // 无人交互超时兜底：仅当未命名、未强制持久化、周围无有效玩家且未携带玩家金币时累计并清理，绝不吞玩家金币
        if (nearest != null || this.state != State.IDLE || this.hasCustomName() || this.isPersistenceRequired()) {
            this.idleTicks = 0;
        } else if (this.carriedCoins <= 0) {
            this.idleTicks++;
            if (this.idleTicks >= IDLE_DESPAWN_TICKS) {
                DiceGameMod.LOGGER.debug("[小浣熊] 无人交互满 {} tick 且未携带星币，自动清理", IDLE_DESPAWN_TICKS);
                this.discard();
                return;
            }
        } else {
            this.idleTicks = 0;
        }

        // 被注视 → 立刻逃跑
        if (nearest != null && this.isLookedAtBy(nearest) && this.state != State.FLEE) {
            this.startFlee(nearest);
        }

        switch (this.state) {
            case FLEE -> {
                if (this.fleeTicks <= 0) {
                    this.state = State.COOLDOWN;
                    this.cooldownTicks = COOLDOWN_TICKS;
                    this.getNavigation().stop();
                } else if (this.navTimer == 0) {
                    this.moveFlee();
                    this.navTimer = 10;
                }
            }
            case COOLDOWN -> {
                if (this.cooldownTicks <= 0) {
                    this.state = State.IDLE;
                }
            }
            case IDLE, APPROACH -> {
                if (nearest == null) {
                    this.state = State.IDLE;
                    return;
                }
                this.state = State.APPROACH;
                double d2 = this.distanceToSqr(nearest);
                if (d2 <= STEAL_DISTANCE * STEAL_DISTANCE) {
                    this.steal(nearest);
                    return;
                }
                // 近身（3 格内）改用「直接朝玩家迈步」：玩家站着不动时，
                // 寻路的目标格就是自己脚下那一格，moveTo 会算出一条空路径 → 原地发呆。
                if (d2 <= 9.0D) {
                    this.getNavigation().stop();
                    this.getMoveControl().setWantedPosition(
                            nearest.getX(), nearest.getY(), nearest.getZ(), 1.25D);
                    return;
                }
                if (this.navTimer == 0) {
                    this.getNavigation().moveTo(nearest, 1.1D);
                    this.navTimer = 5;
                }
            }
            default -> {
            }
        }
    }

    private ServerPlayer nearestPlayer() {
        Player p = this.level().getNearestPlayer(
                this.getX(), this.getY(), this.getZ(), LOOK_RANGE,
                e -> e instanceof ServerPlayer sp && sp.isAlive() && !sp.isCreative() && !sp.isSpectator());
        return p instanceof ServerPlayer sp ? sp : null;
    }

    /** 第三人称注视检测（与原版末影人一致，不免疫南瓜头） */
    private boolean isLookedAtBy(Player player) {
        Vec3 toEntity = new Vec3(this.getX() - player.getX(),
                this.getEyeY() - player.getEyeY(),
                this.getZ() - player.getZ());
        double dist = toEntity.length();
        if (dist < 1.0E-4D) {
            return true;
        }
        double dot = player.getLookAngle().dot(toEntity.normalize());
        return dot > 1.0D - 0.025D / dist;
    }

    private void steal(ServerPlayer player) {
        int available = Coins.get(player);
        // 用户 m04153 #38：金币低于 1（含负债）的玩家不偷，否则会「偷走 -61」反而给对方加钱
        if (available < 1) {
            this.startFlee(player);
            return;
        }
        int amount = Math.min(MAX_STEAL, available);
        if (amount > 0) {
            Coins.take(player, amount);
            this.carriedCoins += amount;
        }
        // 消耗星币音效：每枚一次，间隔 3 tick（TickTask 参数为服务端绝对 tick）
        var server = player.getServer();
        if (server != null) {
            int baseTick = server.getTickCount();
            for (int i = 0; i < amount; i++) {
                final int delay = i * 3;
                final long seed = this.random.nextLong();
                // A12b：一次性延迟（音效错峰），回调不重排，无 TickTask 递归风险（编码规范禁止的是递归重排）
                server.tell(new net.minecraft.server.TickTask(baseTick + delay, () -> {
                    if (player.hasDisconnected() || player.connection == null) {
                        return;
                    }
                    player.connection.send(new ClientboundSoundPacket(
                            net.minecraft.core.Holder.direct(DiceGameMod.SND_COIN_COST.get()),
                            SoundSource.PLAYERS, player.getX(), player.getY(), player.getZ(),
                            1.0F, 1.0F, seed));
                }));
            }
        }
        DiceGameMod.LOGGER.info("[小浣熊] 从 {} 偷取 {} 星币（共持有 {}）",
                player.getName().getString(), amount, this.carriedCoins);
        this.startFlee(player);
    }

    /** 进入逃跑状态：朝离自己最近的其他玩家跑 */
    private void startFlee(ServerPlayer exclude) {
        this.state = State.FLEE;
        this.fleeTicks = FLEE_TICKS;
        this.navTimer = 0;
        this.fleeTarget = this.nearestOtherPlayer(exclude);
    }

    private ServerPlayer fleeTarget;

    private ServerPlayer nearestOtherPlayer(ServerPlayer exclude) {
        List<ServerPlayer> list = ((ServerLevel) this.level()).getServer().getPlayerList().getPlayers();
        return list.stream()
                .filter(p -> p != exclude && p.level() == this.level()
                        && p.isAlive() && !p.isCreative() && !p.isSpectator())
                .min(Comparator.comparingDouble(this::distanceToSqr))
                .orElse(null);
    }

    private void moveFlee() {
        if (this.fleeTarget != null && this.fleeTarget.isAlive()
                && !this.fleeTarget.isRemoved() && this.fleeTarget.level() == this.level()) {
            this.getNavigation().moveTo(this.fleeTarget, 1.6D);
        } else {
            this.fleeTarget = null;
            // 没有其他玩家：向远处随机跑（防护零向量 normalize）
            Vec3 raw = new Vec3(this.random.nextDouble() - 0.5D, 0.0D, this.random.nextDouble() - 0.5D);
            Vec3 dir = (raw.lengthSqr() < 1.0E-6D ? new Vec3(1.0D, 0.0D, 0.0D) : raw.normalize())
                    .scale(10.0D);
            this.getNavigation().moveTo(this.getX() + dir.x, this.getY(), this.getZ() + dir.z, 1.6D);
        }
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        boolean hurt = super.hurt(source, amount);
        if (hurt) {
            this.idleTicks = 0;
            if (source.getEntity() instanceof ServerPlayer attacker) {
                this.startFlee(attacker);
            }
        }
        return hurt;
    }

    @Override
    protected void dropCustomDeathLoot(ServerLevel level, DamageSource source, boolean recentlyHit) {
        super.dropCustomDeathLoot(level, source, recentlyHit);
    }

    @Override
    public void die(DamageSource source) {
        if (this.level() instanceof ServerLevel level && !level.isClientSide()) {
            if (source.getEntity() instanceof ServerPlayer killer) {
                if (this.carriedCoins > 0) {
                    Coins.add(killer, this.carriedCoins);
                }
            } else {
                int coins = this.carriedCoins;
                if (coins > 0) {
                    int stacks = coins <= 6 ? 1 : (coins <= 10 ? 2 : 3);
                    int per = coins / stacks;
                    int rest = coins % stacks;
                    for (int i = 0; i < stacks; i++) {
                        int value = per + (i < rest ? 1 : 0);
                        ItemStack drop = CoinDropItem.of(value);
                        this.spawnAtLocation(drop);
                    }
                }
            }
        }
        super.die(source);
    }

    // ------------------------------------------------------------------
    // 存档
    // ------------------------------------------------------------------

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt("CarriedCoins", Math.max(0, this.carriedCoins));
        tag.putInt("IdleTicks", Math.max(0, this.idleTicks));
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (tag.contains("CarriedCoins")) {
            this.carriedCoins = Math.max(0, tag.getInt("CarriedCoins"));
        }
        if (tag.contains("IdleTicks")) {
            this.idleTicks = Math.max(0, tag.getInt("IdleTicks"));
        }
    }

    public int getCarriedCoins() {
        return carriedCoins;
    }

    public void setCarriedCoins(int value) {
        this.carriedCoins = Math.max(0, value);
    }

    @Override
    public boolean removeWhenFarAway(double distance) {
        return false;
    }
}
