package com.besson.dice_game.mob;

import java.util.List;
import java.util.UUID;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.data.Coins;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.Level;

/**
 * 触手（role_27 魔物触手主动召唤的生物）。
 *
 * <h2>文案（{@code 角色升级文案.txt} / lang role_27）</h2>
 * <pre>
 * 「触手」：20 生命，每 10 秒对自身平面 3 格内目标索敌一次，
 *           对自身平面 3 格内生物造成无视方块阻挡的 2 伤害。
 *           自身收到的金币会直接转移至玩家。
 * </pre>
 *
 * <h2>实现要点</h2>
 * <ul>
 *   <li>20 HP，静态 {@link #createAttributes()}（在 {@code EntityAttributeCreationEvent} 注册）。</li>
 *   <li>召唤者 UUID 存 NBT（{@code Owner}），用于金币转移 + 伤害归属。</li>
 *   <li>每 {@value #SEARCH_INTERVAL} tick（11s）巡检一次：对<b>水平（平面）3 格内</b>的活体
 *       （排除自身与召唤者）造成 {@value #DAMAGE} 点伤害。<b>无视方块阻挡</b>——不看 LOS、不做 raytrace，
 *       只按水平距离筛选。伤害走 {@link com.besson.dice_game.combat.ArenaDamage#apply}
 *       （以召唤者为 source，与其它角色星斗伤害同一出口，便于被动/潜能钩子归因到召唤者）。</li>
 *   <li>被给金币时（{@code giveCoins}）立刻全额转给召唤者玩家。</li>
 * </ul>
 *
 * <p><b>注</b>：文案的「2 伤害」未明确是星斗伤害。本实装走 {@code ArenaDamage.apply}，
 * 因为召唤者是魔物触手玩家时，其被动「造成星斗伤害施标记」/潜能「按标记层数增伤」需要归因到玩家。
 * 若改用 {@code hurt(魔法源,2)} 则不会触发这些钩子。详细取舍见构建汇报。</p>
 */
public class TentacleEntity extends PathfinderMob {

    /** 索敌 / 伤害间隔：11 秒 = 220 tick（2026-11-20 用户：改为 11s 一次）。 */
    public static final int SEARCH_INTERVAL = 220;

    /** 平面（水平）索敌半径：3 格。 */
    public static final double SEARCH_RADIUS = 3.0D;

    /** 固定使用旧 0.9×0.9 逻辑体积索敌，不随 0.9×2.0 碰撞体增高而扩大攻击范围。 */
    private static final EntityDimensions SEARCH_DIMENSIONS = EntityDimensions.fixed(0.9F, 0.9F);

    /** 每次索敌造成的伤害：2。 */
    public static final int DAMAGE = 2;

    /** 召唤者 UUID（null = 无主，金币不转移、伤害 source 用自身）。 */
    private UUID owner;

    /** 距下次索敌剩余 tick（召唤时先给满一个间隔，避免刚生成立刻开打）。 */
    private int searchTimer = SEARCH_INTERVAL;

    /**
     * 攻击动画总时长（tick）：截断攻击动画尾段近似静止拖尾，有效动作段约 1.23s（25 tick，含平滑过渡回 idle）。
     * <p>★ 2026-12-04（用户要求）：攻击动画速度翻倍 —— 49 tick → 25 tick。模型侧按本常量归一化
     * （{@code TentacleModel#setupAnim}：{@code t = (1 - atkTicks / ATTACK_ANIM_TICKS) * ATK_PLAY_LEN}），
     * 所以时长减半即播放速度翻倍；伤害仍由索敌计时（{@link #SEARCH_INTERVAL}）独立触发，不受影响。</p>
     */
    public static final int ATTACK_ANIM_TICKS = 25;

    /**
     * 攻击序号：每次触发攻击 +1。0 = 从未攻击。
     * <p><b>为什么不用「剩余 tick 每帧递减」</b>：那样每 tick 都要 entityData.set()，
     * 每次 set 都向所有追踪者发一次元数据同步包 → 玩家多时客户端掉帧。
     * <b>为什么不用「服务端开始时刻」</b>：Entity#tickCount 客户端/服务端各自累加，
     * 减出来的 elapsed 可能是负数 → 动画永久卡在第 0 帧。
     * <b>序号方案</b>：只在攻击触发时 +1（一次同步），客户端发现序号变化后
     * 记下<b>本地</b> tickCount 作为起点，后续用本地时间算进度。</p>
     */
    private static final net.minecraft.network.syncher.EntityDataAccessor<Integer> DATA_ATTACK_SEQ =
            net.minecraft.network.syncher.SynchedEntityData.defineId(
                    TentacleEntity.class, net.minecraft.network.syncher.EntityDataSerializers.INT);

    /** 客户端：上次看到的攻击序号 */
    private int clientLastSeq = 0;
    /** 客户端：本段攻击的本地起始 tick */
    private int clientAtkStart = 0;

    @Override
    protected void defineSynchedData(net.minecraft.network.syncher.SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_ATTACK_SEQ, 0);
    }

    /**
     * 渲染用：攻击动画剩余 tick（0 = 不在攻击）。
     * <p>客户端用<b>本地</b> tickCount 与本地记录的起始 tick 差值，避免跨端基准不同。</p>
     */
    public float getAttackTicks() {
        return getAttackTicks(0.0F);
    }

    /**
     * 渲染用：带 partialTick 的连续攻击进度（浮点剩余 tick）。
     * <p><b>为什么需要 partialTick</b>：整数 tickCount 每 1/20 秒才变一次，
     * 直接用整数算进度 → 动画只有 20fps，看起来一跳一跳。
     * 加上 partialTick（0~1 的帧内插值）后进度连续，动画达到渲染帧率。</p>
     */
    public float getAttackTicks(float partialTick) {
        int seq = this.entityData.get(DATA_ATTACK_SEQ);
        if (seq <= 0) {
            return 0.0F;
        }
        if (seq != this.clientLastSeq) {
            this.clientLastSeq = seq;
            this.clientAtkStart = this.tickCount;
        }
        float elapsed = (this.tickCount - this.clientAtkStart) + partialTick;
        float remain = ATTACK_ANIM_TICKS - elapsed;
        return remain > 0.0F ? remain : 0.0F;
    }

    public TentacleEntity(EntityType<? extends TentacleEntity> type, Level level) {
        super(type, level);
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20.0D)
                .add(Attributes.MOVEMENT_SPEED, 0.0D)
                .add(Attributes.FOLLOW_RANGE, 8.0D)
                .add(Attributes.ATTACK_DAMAGE, 0.0D)
                .add(Attributes.ARMOR, 0.0D)
                // ★ 原版铁傀儡 / 监守者（Warden）/ 凋灵 同款：击退抗性 100% = 完全免疫击退位移。
                //   「从地里长出的固定炮台」不该被击退——用标准属性而非空 knockback override，
                //   这样乘骑 / 推挤 / 其它物理照常，只把击退位移归零（LivingEntity#knockback 内部
                //   按 (1 - knockbackResistance) 缩放位移，=1 时为 0）。
                .add(Attributes.KNOCKBACK_RESISTANCE, 1.0D);
    }

    @Override
    protected void registerGoals() {
        // 触手是固定炮台：不寻路、不追人，仅保留浮水，避免沉入水中窒息。
        this.goalSelector.addGoal(0, new FloatGoal(this));
    }

    public void setOwner(UUID owner) {
        this.owner = owner;
    }

    /** 召唤者 UUID（无主返回 null）。 */
    public UUID getOwnerUuid() {
        return this.owner;
    }

    /** 召唤者（服务端解析）。找不到返回 null。 */
    public ServerPlayer getOwnerPlayer() {
        if (this.owner == null || !(this.level() instanceof ServerLevel level)) {
            return null;
        }
        return level.getServer().getPlayerList().getPlayer(this.owner);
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
        if (this.searchTimer > 0) {
            this.searchTimer--;
            return;
        }
        this.searchTimer = SEARCH_INTERVAL;
        // ★ 2026-11-20 用户：先索敌，范围内有可攻击目标 → 攻击(+播动画)；没有 → 不攻击、不播动画，等下一轮。
        if (this.doSearchAndDamage()) {
            // 序号 +1（一次同步）→ 客户端发现变化后按本地时间播放攻击动画（仅真有攻击时才播）
            int seq = this.entityData.get(DATA_ATTACK_SEQ) + 1;
            this.entityData.set(DATA_ATTACK_SEQ, seq);
        }
    }

    /**
     * 索敌一次：水平距离 {@value #SEARCH_RADIUS} 格内的活体（排除自身、召唤者），
     * 无视方块阻挡，造成 {@value #DAMAGE} 点伤害。
     *
     * @return 是否命中了至少一个目标（true 才播攻击动画）
     */
    private boolean doSearchAndDamage() {
        if (!(this.level() instanceof ServerLevel level)) {
            return false;
        }
        ServerPlayer ownerPlayer = this.getOwnerPlayer();
        double r = SEARCH_RADIUS;
        // 独立旧尺寸盒：脚下 -4 至约 +4.9，碰撞体增高不扩大索敌范围；平面距离仍另判。
        AABB box = SEARCH_DIMENSIONS.makeBoundingBox(this.position()).inflate(r, 4.0D, r);
        List<LivingEntity> targets = level.getEntitiesOfClass(LivingEntity.class, box,
                e -> e != this && e != ownerPlayer
                        && (this.owner == null || !this.owner.equals(e.getUUID()))
                        // ★ 2026-11-20 用户：只不攻击「同一玩家召唤的触手」；不同 owner 的触手照打。
                        && !(e instanceof TentacleEntity other && other.isSameOwner(this))
                        && com.besson.dice_game.combat.ArenaTargets.isHarmableBy(this, e)
                        && horizontalDistSqr(e) <= r * r);

        // 伤害来源：优先召唤者玩家（以便被动/潜能钩子归因），否则用自身。
        net.minecraft.world.entity.Entity source = ownerPlayer != null ? ownerPlayer : this;
        for (LivingEntity target : targets) {
            // 无视方块阻挡：只用水平距离判定，不做射线遮挡检测。
            level.sendParticles(ParticleTypes.SQUID_INK,
                    target.getX(), target.getY() + 0.8D, target.getZ(),
                    4, 0.2D, 0.2D, 0.2D, 0.0D);
            com.besson.dice_game.combat.ArenaDamage.apply(target, source, DAMAGE);
        }
        if (!targets.isEmpty()) {
            DiceGameMod.LOGGER.info("[触手] 索敌：命中 {} 个目标 × {} 伤害（owner={}）",
                    targets.size(), DAMAGE,
                    ownerPlayer != null ? ownerPlayer.getName().getString() : this.owner);
        }
        return !targets.isEmpty();
    }

    /** 与目标的水平（XZ）距离平方。 */
    private double horizontalDistSqr(LivingEntity e) {
        double dx = e.getX() - this.getX();
        double dz = e.getZ() - this.getZ();
        return dx * dx + dz * dz;
    }

    // ------------------------------------------------------------------
    // 金币转移
    // ------------------------------------------------------------------

    /**
     * 收到金币：立刻全额转给召唤者玩家（触手身上不留金币）。
     *
     * @return 实际转移给玩家的数量（无召唤者时为 0）
     */
    public int giveCoins(int amount) {
        if (amount <= 0) {
            return 0;
        }
        ServerPlayer ownerPlayer = this.getOwnerPlayer();
        if (ownerPlayer == null) {
            return 0;
        }
        Coins.add(ownerPlayer, amount);
        ownerPlayer.displayClientMessage(net.minecraft.network.chat.Component
                .literal("§6触手转交 +" + amount + " 星币"), true);
        return amount;
    }

    // ------------------------------------------------------------------
    // 杂项 / 存档
    // ------------------------------------------------------------------

    /**
     * ★ 2026-11-20 用户澄清：触手<b>不是</b>完全免伤——它<b>仍然能受到其它伤害</b>（可被打死、按
     * {@code ArenaKillReward} 不掉币）；只有「触手不攻击同一玩家召唤的触手」这一条限制（见索敌 filter）。
     * 因此这里不再拦截伤害，走 {@code super.hurt} 正常受伤结算。
     */
    @Override
    public boolean hurt(DamageSource source, float amount) {
        return super.hurt(source, amount);
    }

    /** 两个触手是否是「同一玩家召唤」（owner UUID 相同）。owner 都为空视为同源。 */
    public boolean isSameOwner(TentacleEntity other) {
        if (other == null) {
            return false;
        }
        if (this.owner == null || other.owner == null) {
            return this.owner == other.owner;   // 都 null → 视同源
        }
        return this.owner.equals(other.owner);
    }

    // 击退免疫改用属性 {@code KNOCKBACK_RESISTANCE = 1.0}（见 createAttributes，同原版铁傀儡/监守者），
    // 不再 override knockback()，让原版击退结算流程正常走、位移被抗性归零。

    /**
     * ★ 2026-11-20 用户：增加碰撞体积，像其他生物一样可被推动。
     * 去掉原来的「不可推动」限制——{@code isPushable}=true、不 override doPush（用原版推挤）。
     * 注：击退抗性=1.0 只挡「伤害击退」，实体推挤（玩家/生物挤压推动）不受影响，仍可被推动。
     */
    @Override
    public boolean isPushable() {
        return true;
    }

    /** ★ 2026-11-20 用户：自身死亡不掉落金币/战利品（触手是召唤物）。 */
    @Override
    protected boolean shouldDropLoot() {
        return false;
    }

    @Override
    protected void dropAllDeathLoot(ServerLevel level, DamageSource source) {
        // 不掉落任何东西（含金币）。
    }

    @Override
    public boolean removeWhenFarAway(double distance) {
        return false;
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (this.owner != null) {
            tag.putUUID("Owner", this.owner);
        }
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (tag.hasUUID("Owner")) {
            this.owner = tag.getUUID("Owner");
        }
    }
}
