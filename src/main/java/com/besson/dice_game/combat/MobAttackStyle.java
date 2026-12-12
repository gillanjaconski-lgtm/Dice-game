package com.besson.dice_game.combat;

import java.util.Locale;

import javax.annotation.Nullable;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.SnowGolem;
import net.minecraft.world.entity.animal.horse.Llama;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.AbstractSkeleton;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.entity.monster.CrossbowAttackMob;
import net.minecraft.world.entity.monster.Evoker;
import net.minecraft.world.entity.monster.Ghast;
import net.minecraft.world.entity.monster.Illusioner;
import net.minecraft.world.entity.monster.Guardian;
import net.minecraft.world.entity.monster.Pillager;
import net.minecraft.world.entity.monster.RangedAttackMob;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.entity.monster.Vex;
import net.minecraft.world.entity.monster.Vindicator;
import net.minecraft.world.entity.monster.Witch;
import net.minecraft.world.entity.monster.breeze.Breeze;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * 星斗场怪物原版攻击动画规格表与双端权威分类器（零 GeckoLib / 零 Iris 依赖）。
 *
 * <p>复用既有协议 v45 的 {@code ArenaJudgePayload.attackAnimId}（所有怪物动画 ID 统一带 {@code "mob:"} 前缀），
 * 无需修改网络包格式即可实现服务端精准对拍命中（箭矢/药水/声波/近战挥击抵达守方瞬间落地伤害与受击反馈）。</p>
 *
 * <h2>覆盖范围与扩展能力</h2>
 * <ul>
 *   <li>近战类（僵尸/卫道士/蜘蛛/铁傀儡/劫掠兽等）：走近守方 + 原版抬手/举斧/挥击动画；</li>
 *   <li>远程类（骷髅弓箭、掠夺者/猪灵上弩射箭、溺尸掷三叉戟、烈焰人/恶魂火球、旋风人风弹、
 *       唤魔者尖牙、雪傀儡雪球、潜影贝导弹、羊驼吐沫、守卫者激光与通用 {@link RangedAttackMob}）：原地蓄力/拉弓/发射；</li>
 *   <li>特殊类：恼鬼（红化充能 + 弧形俯冲掠过玩家造成伤害）、女巫（原地投掷剧毒/瞬间伤害喷溅药水）、
 *       监守者（原地完整播放原版 {@code WARDEN_SONIC_BOOM} 胸口张开声波吼 + 3D 声波环冲击）；</li>
 *   <li>数据包覆盖：支持 {@code #dice_game:mob_attack/<style>} 实体标签覆盖任意第三方模组生物的攻击方式。</li>
 * </ul>
 */
public enum MobAttackStyle {

    /** 通用近战（僵尸/僵尸村民/尸壳/近战溺尸/凋灵骷髅/蜘蛛/猪灵蛮兵/铁傀儡/劫掠兽/末影人/通用近战怪）：走过来 + 抬手攻击。 */
    MELEE("mob:melee", Motion.WALK_MELEE, 0.44f, 0.56f, 0.74f, 0.92f, false),
    /** 卫道士：高举铁斧（aggressive=true）疾步走近 + 劈砍。 */
    VINDICATOR("mob:vindicator", Motion.WALK_MELEE, 0.44f, 0.56f, 0.74f, 0.92f, false),
    /** 骷髅类（骷髅/流浪者/沼骸/幻术师/持弓怪）：原地拉满原版弓弦（bow_pulling_0→1→2）并射出 3D 箭矢。 */
    BOW("mob:bow", Motion.STATIONARY_RANGED, 0.72f, 0.96f, 1.12f, 1.28f, true),
    /** 掠夺者 / 持弩猪灵 / 持弩怪：原地拉弩上弦（crossbow_pulling_0→1→2）→ 举弩瞄准（crossbow_arrow）→ 射出高速弩箭。 */
    CROSSBOW("mob:crossbow", Motion.STATIONARY_RANGED, 0.92f, 1.10f, 1.26f, 1.42f, true),
    /** 恼鬼：红化冲锋姿态，沿优雅弧形轨迹飞掠穿过守方，在接触守方瞬间造成伤害。 */
    VEX("mob:vex", Motion.ARC_SWOOP, 0.18f, 0.56f, 0.76f, 1.06f, false),
    /** 女巫：原地拿出瞬间伤害喷溅药水并翘鼻蓄势 → 抛物线投掷至守方炸裂飞溅。 */
    WITCH("mob:witch", Motion.STATIONARY_RANGED, 0.44f, 0.92f, 1.08f, 1.28f, true),
    /** 监守者：原地完整播放原版声波吼蓄力与咆哮动画，并发射青蓝声波环冲击波。 */
    WARDEN("mob:warden", Motion.STATIONARY_RANGED, 1.65f, 1.78f, 2.02f, 2.65f, true),
    /** 监守者·近战拍击（双形态之一）：走近守方后双臂拍击（近战）。 */
    WARDEN_MELEE("mob:warden_melee", Motion.WALK_MELEE, 0.44f, 0.56f, 0.74f, 0.92f, false),
    /** 末影龙·龙息（双形态之一）：原地振翅张嘴喷吐原版紫色龙息火球（远程）。 */
    ENDER_DRAGON_BREATH("mob:ender_dragon_breath", Motion.STATIONARY_RANGED, 0.62f, 1.12f, 1.32f, 1.70f, true),
    /** 末影龙·冲撞（双形态之一）：俯冲贴近守方后撞击（近战）。 */
    ENDER_DRAGON_CHARGE("mob:ender_dragon_charge", Motion.WALK_MELEE, 0.44f, 0.56f, 0.74f, 0.92f, false),
    /** 持三叉戟生物（溺尸等）：原地举戟瞄准（throwing=1）→ 脱手投掷 3D 三叉戟。 */
    TRIDENT("mob:trident", Motion.STATIONARY_RANGED, 0.62f, 0.90f, 1.06f, 1.22f, true),
    /** 烈焰人：原地燃火蓄力（setCharged=true）+ 烈焰棒加速旋转 → 发射烈焰火球。 */
    FIREBALL("mob:fireball", Motion.STATIONARY_RANGED, 0.50f, 0.84f, 1.00f, 1.16f, true),
    /** 凋灵：原地三头瞄准摆动 → 发射原版 3D 凋灵之首（WitherSkull）。 */
    WITHER_SKULL("mob:wither_skull", Motion.STATIONARY_RANGED, 0.48f, 0.84f, 1.00f, 1.18f, true),
    /** 恶魂：原地张嘴红眼蓄力（setCharging=true）并发射大型火球。 */
    GHAST_FIREBALL("mob:ghast_fireball", Motion.STATIONARY_RANGED, 0.58f, 0.96f, 1.12f, 1.30f, true),
    /** 旋风人（1.21 Breeze）：原地完整播放 BreezeAnimation.SHOOT（1.125s），在 0.80s 前倾甩头瞬间发射原版 3D 旋风弹。 */
    WIND_CHARGE("mob:wind_charge", Motion.STATIONARY_RANGED, 0.80f, 1.04f, 1.16f, 1.24f, true),
    /** 唤魔者：原地举手抖动施法，在地面依次唤出一排原版 3D 鳄鱼尖牙咬合。 */
    EVOKER("mob:evoker", Motion.STATIONARY_RANGED, 0.44f, 0.90f, 1.08f, 1.28f, true),
    /** 雪傀儡：原地蓄势投掷原版雪球。 */
    SNOWBALL("mob:snowball", Motion.STATIONARY_RANGED, 0.40f, 0.74f, 0.88f, 1.04f, true),
    /** 潜影贝：原地开壳旋转探头 → 发射原版 3D 追踪潜影弹 → 合壳。 */
    SHULKER("mob:shulker", Motion.STATIONARY_RANGED, 0.56f, 0.96f, 1.12f, 1.32f, true),
    /** 羊驼：原地抬头前探吐出原版 3D 唾沫。 */
    LLAMA_SPIT("mob:llama_spit", Motion.STATIONARY_RANGED, 0.38f, 0.72f, 0.86f, 1.02f, true),
    /** 守卫者 / 远古守卫者：原地高频摆尾、尖刺蓄力并发射守卫者变色射线光束。 */
    GUARDIAN("mob:guardian", Motion.STATIONARY_RANGED, 0.16f, 0.92f, 1.08f, 1.26f, true),
    /** 通用远程兜底（第三方模组 {@link RangedAttackMob}）：原地蓄力并发射通用投射物。 */
    RANGED_GENERIC("mob:ranged", Motion.STATIONARY_RANGED, 0.46f, 0.74f, 0.88f, 1.04f, true);

    public static final String PREFIX = "mob:";

    /** 供数据包覆写任意模组怪物攻击类型的可选实体标签。 */
    public static final TagKey<EntityType<?>> TAG_MELEE = entityTag("melee");
    public static final TagKey<EntityType<?>> TAG_VINDICATOR = entityTag("vindicator");
    public static final TagKey<EntityType<?>> TAG_BOW = entityTag("bow");
    public static final TagKey<EntityType<?>> TAG_CROSSBOW = entityTag("crossbow");
    public static final TagKey<EntityType<?>> TAG_VEX = entityTag("vex");
    public static final TagKey<EntityType<?>> TAG_WITCH = entityTag("witch");
    public static final TagKey<EntityType<?>> TAG_WARDEN = entityTag("warden");
    public static final TagKey<EntityType<?>> TAG_TRIDENT = entityTag("trident");
    public static final TagKey<EntityType<?>> TAG_FIREBALL = entityTag("fireball");
    public static final TagKey<EntityType<?>> TAG_WITHER_SKULL = entityTag("wither_skull");
    public static final TagKey<EntityType<?>> TAG_WIND_CHARGE = entityTag("wind_charge");
    public static final TagKey<EntityType<?>> TAG_EVOKER = entityTag("evoker");
    public static final TagKey<EntityType<?>> TAG_RANGED = entityTag("ranged");

    public enum Motion {
        /** 走近守方（伴随原版迈腿行走循环）→ 停步挥击。 */
        WALK_MELEE,
        /** 原地站立蓄力 / 瞄准 / 发射投射物或声波。 */
        STATIONARY_RANGED,
        /** 恼鬼弧形飞掠穿过守方，在接触点造成伤害。 */
        ARC_SWOOP
    }

    private final String id;
    private final Motion motion;
    private final float releaseSeconds;
    private final float hitSeconds;
    private final float flowSeconds;
    private final float totalSeconds;
    private final boolean ranged;

    MobAttackStyle(String id, Motion motion, float releaseSeconds, float hitSeconds,
                   float flowSeconds, float totalSeconds, boolean ranged) {
        this.id = id;
        this.motion = motion;
        this.releaseSeconds = releaseSeconds;
        this.hitSeconds = hitSeconds;
        this.flowSeconds = flowSeconds;
        this.totalSeconds = totalSeconds;
        this.ranged = ranged;
    }

    public String id() {
        return id;
    }

    public Motion motion() {
        return motion;
    }

    /** 投射物出手 / 近战起挥 / 声波释放时刻（秒）。 */
    public float releaseSeconds() {
        return releaseSeconds;
    }

    /** 伤害落地时刻（秒，服务端按此转换为 {@link #hitTick()} 精准同步真伤害）。 */
    public float hitSeconds() {
        return hitSeconds;
    }

    public int hitTick() {
        return Math.max(1, Math.round(hitSeconds * 20.0f));
    }

    /** 客户端 ATTACK 阶段推进至 SETTLE / DEATH 的时刻（秒）。 */
    public float flowSeconds() {
        return flowSeconds;
    }

    /** 完整动画总时长（秒，确保收招/余韵不被提前截断）。 */
    public float totalSeconds() {
        return totalSeconds;
    }

    public boolean isRanged() {
        return ranged;
    }

    /** 近战走近守方抵达贴身位的时刻（秒）。 */
    public float walkEndSeconds() {
        return motion == Motion.WALK_MELEE ? 0.42f : 0.0f;
    }

    public static boolean isMobAnimId(@Nullable String animId) {
        return animId != null && animId.startsWith(PREFIX);
    }

    @Nullable
    public static MobAttackStyle byId(@Nullable String animId) {
        if (animId == null || animId.isEmpty()) {
            return null;
        }
        String key = animId.trim().toLowerCase(Locale.ROOT);
        for (MobAttackStyle style : values()) {
            if (style.id.equals(key)) {
                return style;
            }
        }
        return null;
    }

    /**
     * 按生物类型、标签覆盖与当前手持武器判定其星斗场攻击方式；玩家返回 {@code null}。
     */
    @Nullable
    public static MobAttackStyle resolve(@Nullable LivingEntity attacker) {
        if (attacker == null || attacker instanceof Player) {
            return null;
        }
        return resolveHeld(attacker);
    }

    /** Preview classifier. Equipment-dependent families are checked before all entity tags. */
    @Nullable
    public static MobAttackStyle resolveHeld(@Nullable LivingEntity attacker) {
        if (attacker == null || attacker instanceof Player) return null;
        return resolveHeld(attacker, attacker.getMainHandItem(), attacker.getOffhandItem());
    }

    // Freeze supplies copies from its single equipment read.
    @Nullable
    static MobAttackStyle resolveHeld(LivingEntity attacker, ItemStack main, ItemStack off) {
        if (attacker instanceof Player) return null;
        WeaponCategory mainCat = WeaponCategory.classify(main);
        WeaponCategory offCat = WeaponCategory.classify(off);
        if (attacker instanceof AbstractSkeleton || attacker instanceof Pillager) {
            if (mainCat == WeaponCategory.CROSSBOW || offCat == WeaponCategory.CROSSBOW) return CROSSBOW;
            if (mainCat == WeaponCategory.BOW || offCat == WeaponCategory.BOW) return BOW;
            return MELEE;
        }
        EntityType<?> type = attacker.getType();
        // 1) 数据包实体标签显式覆盖（最高优先级，方便整合包定制）
        if (type.is(TAG_WARDEN)) {
            return WARDEN;
        }
        if (type.is(TAG_WITCH)) {
            return WITCH;
        }
        if (type.is(TAG_VEX)) {
            return VEX;
        }
        if (type.is(TAG_VINDICATOR)) {
            return VINDICATOR;
        }
        if (type.is(TAG_EVOKER)) {
            return EVOKER;
        }
        if (type.is(TAG_WIND_CHARGE)) {
            return WIND_CHARGE;
        }
        if (type.is(TAG_WITHER_SKULL)) {
            return WITHER_SKULL;
        }
        if (type.is(TAG_FIREBALL)) {
            return FIREBALL;
        }
        if (type.is(TAG_TRIDENT)) {
            return TRIDENT;
        }
        if (type.is(TAG_CROSSBOW)) {
            return CROSSBOW;
        }
        if (type.is(TAG_BOW)) {
            return BOW;
        }
        if (type.is(TAG_MELEE)) {
            return MELEE;
        }
        if (type.is(TAG_RANGED)) {
            return RANGED_GENERIC;
        }

        // 2) 原版特殊机制怪物
        if (attacker instanceof Warden) {
            return WARDEN;
        }
        if (attacker instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon) {
            // 末影龙默认形态 = 龙息（远程）；双形态随机由 pickDualForm 决定
            return ENDER_DRAGON_BREATH;
        }
        if (attacker instanceof Witch) {
            return WITCH;
        }
        if (attacker instanceof Vex) {
            return VEX;
        }
        if (attacker instanceof Vindicator) {
            return VINDICATOR;
        }
        if (attacker instanceof Evoker) {
            return EVOKER;
        }
        if (attacker instanceof Illusioner) {
            return BOW;
        }
        if (attacker instanceof Breeze) {
            return WIND_CHARGE;
        }
        if (attacker instanceof Ghast) {
            return GHAST_FIREBALL;
        }
        if (attacker instanceof WitherBoss) {
            return WITHER_SKULL;
        }
        if (attacker instanceof Blaze) {
            return FIREBALL;
        }
        if (attacker instanceof Guardian) {
            return GUARDIAN;
        }
        if (attacker instanceof Shulker) {
            return SHULKER;
        }
        if (attacker instanceof SnowGolem) {
            return SNOWBALL;
        }
        if (attacker instanceof Llama) {
            return LLAMA_SPIT;
        }

        // 3) 手持远程武器判定（精确区分持弓骷髅 vs 持石剑凋灵骷髅、持弩掠夺者/猪灵 vs 持金剑猪灵、持三叉戟溺尸 vs 空手溺尸）
        if (mainCat == WeaponCategory.CROSSBOW || offCat == WeaponCategory.CROSSBOW) {
            return CROSSBOW;
        }
        if (mainCat == WeaponCategory.BOW || offCat == WeaponCategory.BOW) {
            return BOW;
        }
        if (mainCat == WeaponCategory.TRIDENT || offCat == WeaponCategory.TRIDENT) {
            return TRIDENT;
        }

        // 4) 其余骷髅/弩手接口/第三方模组远程生物
        if (attacker instanceof CrossbowAttackMob) {
            // 猪灵未持弩时拿金剑或空手 → 走近战；只有真持弩才在上面返回 CROSSBOW
            return MELEE;
        }
        if (attacker instanceof RangedAttackMob) {
            return RANGED_GENERIC;
        }

        // 5) 其余所有生物（僵尸族/蜘蛛/铁傀儡/劫掠兽/苦力怕/末影人/史莱姆/动物/模组近战怪）→ 走近近战攻击
        return MELEE;
    }

    /**
     * 该攻方是否属于「二选一随机攻击形态」的生物（监守者 / 末影龙）。
     *
     * <p>双形态生物在星斗场里每一轮由服务端随机挑一个形态：</p>
     * <ul>
     *   <li>监守者：{@link #WARDEN} 声波（远程） / {@link #WARDEN_MELEE} 拍击（近战）；</li>
     *   <li>末影龙：{@link #ENDER_DRAGON_BREATH} 龙息（远程） / {@link #ENDER_DRAGON_CHARGE} 冲撞（近战）。</li>
     * </ul>
     * <p>选中的形态既是动画 ID（客户端播放），也是「本次攻击是远 / 近战」的唯一真源，
     * 因此锦鲤守方的规避判定与动画完全一致。</p>
     */
    public static boolean hasDualForm(@Nullable LivingEntity attacker) {
        return attacker instanceof Warden
                || attacker instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon;
    }

    /**
     * 双形态生物本轮随机选一个攻击形态；非双形态生物返回 {@code null}（走 {@link #resolve}）。
     *
     * @param random 服务端随机源（必须是服务端权威的，客户端不得伪造）
     */
    @Nullable
    public static MobAttackStyle pickDualForm(@Nullable LivingEntity attacker,
                                              net.minecraft.util.RandomSource random) {
        if (attacker == null || random == null) {
            return null;
        }
        boolean ranged = random.nextBoolean();
        if (attacker instanceof Warden) {
            return ranged ? WARDEN : WARDEN_MELEE;
        }
        if (attacker instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon) {
            return ranged ? ENDER_DRAGON_BREATH : ENDER_DRAGON_CHARGE;
        }
        return null;
    }

    private static TagKey<EntityType<?>> entityTag(String name) {
        return TagKey.create(Registries.ENTITY_TYPE,
                ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "mob_attack/" + name));
    }
}
