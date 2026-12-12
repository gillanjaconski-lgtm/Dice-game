package com.besson.dice_game.combat;

import java.util.Locale;
import java.util.Set;

import javax.annotation.Nullable;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.compat.ModIds;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.server.level.ServerPlayer;

/**
 * 星斗场「远程 / 法术攻击」统一判定工具（服务端权威，客户端只读结果）。
 *
 * <h2>为什么单独抽一个类</h2>
 * <p>锦鲤守方「进攻」要靠「本次攻击是不是远程」决定能不能规避并爆回；反击触发、怪物双形态
 * （监守者声波/拍击、末影龙龙息/冲撞）也要用同一口径。散落在 {@link ArenaBattle} 里的
 * 关键词字符串判定（{@code id.contains("ranged")} 之类）既漏判（女巫药水、末影龙龙息、
 * 溺尸掷戟）又不可扩展，所以统一收到这里。</p>
 *
 * <h2>判定口径</h2>
 * <ul>
 *   <li><b>星斗场投掷 / 蓄力投掷</b>（{@code arenaThrowStage > 0}）→ 远程；</li>
 *   <li><b>玩家</b>：主手 / 副手弓、弩 → 远程；</li>
 *   <li><b>生物</b>：{@link MobAttackStyle#resolve} 出的风格 {@code isRanged()} 为真即远程
 *       （监守者声波、骷髅弓、掠夺者弩、溺尸掷三叉戟、女巫药水、烈焰人/恶魂火球、旋风人、
 *       唤魔者尖牙、雪傀儡、潜影贝、羊驼、守卫者射线、通用 {@code RangedAttackMob}、末影龙龙息）；</li>
 *   <li><b>已选定的攻击形态</b>（{@code forcedStyle}，双形态随机二选一的结果）优先级最高，
 *       保证「动画播放的形态」与「锦鲤规避判定」完全一致；</li>
 *   <li><b>伤害来源</b>（{@link #isRangedDamage}）：直接实体是 {@link Projectile}、
 *       或伤害类型路径属于原版远程/法术类型 → 远程。</li>
 * </ul>
 *
 * <h2>铁魔法（Iron's Spellbooks）预留</h2>
 * <p>零硬依赖：只按 {@link ModIds#IRONS} 是否加载 + 伤害类型命名空间 + 实体类名包前缀 +
 * 可选伤害类型标签 {@code #dice_game:irons_spellbooks_spells} 判定，
 * 没装该模组时这些分支恒为 false，绝不触发 {@code NoClassDefFoundError}。</p>
 */
public final class RangedAttackJudge {

    /** 铁魔法 modId（见 {@link ModIds#IRONS}）。 */
    public static final String IRONS_MOD_ID = ModIds.IRONS;
    /** 铁魔法实体/法术类包前缀（仅用于类名匹配，零类引用）。 */
    private static final String IRONS_PACKAGE = "io.redspace.ironsspellbooks";

    /**
     * 铁魔法法术伤害的<b>可选</b>伤害类型标签钩子：整合包 / 数据包把铁魔法的法术伤害类型
     * （{@code irons_spellbooks:*}）挂进这个标签即可被判定为远程。
     */
    public static final TagKey<DamageType> TAG_IRONS_SPELLS = TagKey.create(
            Registries.DAMAGE_TYPE,
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "irons_spellbooks_spells"));

    /** 原版「远程 / 法术」伤害类型的注册路径（按字符串比对，零常量引用，跨版本最稳）。 */
    private static final Set<String> RANGED_DAMAGE_PATHS = Set.of(
            "arrow", "trident", "fireball", "mob_projectile", "thrown", "spit",
            "magic", "indirect_magic", "sonic_boom", "dragon_breath", "wither_skull",
            "wind_charge", "fireworks", "unattributed_fireball");

    private RangedAttackJudge() {
    }

    /** Freeze classification, hand, equipment and timing together; dual-form RNG runs exactly once. */
    public static AttackSnapshot freeze(LivingEntity attacker, int throwStage,
                                        net.minecraft.util.RandomSource serverRandom) {
        java.util.Objects.requireNonNull(attacker, "attacker");
        ItemStack main = attacker.getMainHandItem().copy();
        ItemStack off = attacker.getOffhandItem().copy();
        MobAttackStyle style = MobAttackStyle.hasDualForm(attacker)
                ? MobAttackStyle.pickDualForm(attacker, serverRandom) : null;
        if (style == null) style = MobAttackStyle.resolveHeld(attacker, main, off);
        int stage = Math.max(0, Math.min(2, throwStage));
        boolean ranged = style != null ? style.isRanged()
                : stage > 0 || isRangedWeapon(main) || isRangedWeapon(off) || isIronsSpellCaster(attacker);
        net.minecraft.world.InteractionHand hand = net.minecraft.world.InteractionHand.MAIN_HAND;
        WeaponCategory wanted = style == MobAttackStyle.CROSSBOW ? WeaponCategory.CROSSBOW
                : style == MobAttackStyle.BOW ? WeaponCategory.BOW
                : style == MobAttackStyle.TRIDENT ? WeaponCategory.TRIDENT : null;
        if (wanted == null && style == null && stage == 0) {
            if (WeaponCategory.classify(main) == WeaponCategory.CROSSBOW || WeaponCategory.classify(off) == WeaponCategory.CROSSBOW)
                wanted = WeaponCategory.CROSSBOW;
            else if (WeaponCategory.classify(main) == WeaponCategory.BOW || WeaponCategory.classify(off) == WeaponCategory.BOW)
                wanted = WeaponCategory.BOW;
        }
        if (wanted != null && WeaponCategory.classify(main) != wanted && WeaponCategory.classify(off) == wanted)
            hand = net.minecraft.world.InteractionHand.OFF_HAND;
        ItemStack selected = hand == net.minecraft.world.InteractionHand.MAIN_HAND ? main : off;
        KongfuTrigger.AttackAnimSpec spec = (style == null && stage == 0 && attacker instanceof ServerPlayer sp)
                ? KongfuTrigger.resolve(sp) : null;
        String anim = style != null ? style.id() : spec != null ? spec.id() : "";
        int hit = style != null ? style.hitTick() : spec != null ? spec.hitTick() : 6;
        int total = style != null ? totalTicks(style.totalSeconds()) : spec != null ? totalTicks(spec.totalSeconds()) : 15;
        return new AttackSnapshot(attacker.getUUID(), ranged, anim, hand, selected, main, off, stage, hit, total);
    }

    /** Pursuit is always the owner's ordinary main-hand attack, never a role special. */
    public static AttackSnapshot freezePursuit(ServerPlayer owner) {
        java.util.Objects.requireNonNull(owner, "owner");
        ItemStack main = owner.getMainHandItem().copy();
        ItemStack off = owner.getOffhandItem().copy();
        KongfuTrigger.AttackAnimSpec spec = KongfuTrigger.resolve(owner);
        return new AttackSnapshot(owner.getUUID(), false, spec == null ? "" : spec.id(),
                net.minecraft.world.InteractionHand.MAIN_HAND, main, main, off, 0,
                spec == null ? 6 : spec.hitTick(), spec == null ? 15 : totalTicks(spec.totalSeconds()));
    }

    private static int totalTicks(float seconds) {
        // Decimal spec values are float-backed; prevent 3.10f*20 rounding above exact 62.
        return Math.max(1, (int) Math.ceil(Double.parseDouble(Float.toString(seconds)) * 20.0));
    }

    /** 这件物品是不是弓 / 弩（其它远程武器靠 {@link WeaponCategory} 标签分类）。 */
    public static boolean isRangedWeapon(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        WeaponCategory cat = WeaponCategory.classify(stack);
        return cat == WeaponCategory.BOW || cat == WeaponCategory.CROSSBOW;
    }

    /**
     * 本轮攻方是否按远程 / 法术攻击结算。
     *
     * @param attacker        本轮攻方实体
     * @param arenaThrowStage 星斗场投掷状态（0 = 普通，1 = 投掷，2 = 蓄力投掷）
     * @param forcedStyle     服务端本轮已选定的攻击形态（双形态随机结果）；null = 按实体默认判定
     */
    public static boolean isRangedAttacker(@Nullable LivingEntity attacker,
                                           int arenaThrowStage,
                                           @Nullable MobAttackStyle forcedStyle) {
        // 双形态：形态一旦选定就是唯一真源（声波=远程 / 拍击=近战；龙息=远程 / 冲撞=近战）
        if (forcedStyle != null) {
            return forcedStyle.isRanged();
        }
        if (attacker == null) {
            return false;
        }
        // 星斗场投掷 / 蓄力投掷：一律按远程结算
        if (arenaThrowStage > 0) {
            return true;
        }
        if (attacker instanceof ServerPlayer sp) {
            if (isRangedWeapon(sp.getMainHandItem()) || isRangedWeapon(sp.getOffhandItem())) {
                return true;
            }
            return isIronsSpellCaster(sp);
        }
        MobAttackStyle style = MobAttackStyle.resolve(attacker);
        return style != null && style.isRanged();
    }

    /** 便捷重载：不带星斗场投掷状态与强制形态。 */
    public static boolean isRangedAttacker(@Nullable LivingEntity attacker) {
        return isRangedAttacker(attacker, 0, null);
    }

    /**
     * 这次伤害是不是远程 / 法术伤害（给反击触发、锦鲤规避等「按来源判定」的逻辑用）。
     *
     * <p>判定顺序：直接实体是投射物 → 铁魔法钩子 → 原版远程伤害类型路径。</p>
     */
    public static boolean isRangedDamage(@Nullable DamageSource source) {
        if (source == null) {
            return false;
        }
        Entity direct = source.getDirectEntity();
        if (direct instanceof Projectile) {
            return true;
        }
        if (isIronsSpellDamage(source)) {
            return true;
        }
        ResourceKey<DamageType> key = source.typeHolder().unwrapKey().orElse(null);
        if (key == null) {
            return false;
        }
        return RANGED_DAMAGE_PATHS.contains(key.location().getPath().toLowerCase(Locale.ROOT));
    }

    /**
     * 铁魔法（Iron's Spellbooks）法术伤害钩子（零硬依赖）。
     *
     * <p>命中任意一条即视为法术/远程：</p>
     * <ol>
     *   <li>伤害类型被挂进 {@link #TAG_IRONS_SPELLS}；</li>
     *   <li>伤害类型的命名空间是 {@code irons_spellbooks}；</li>
     *   <li>来源实体 / 直接实体的类继承链里出现 {@code io.redspace.ironsspellbooks} 包。</li>
     * </ol>
     * <p>未装该模组时恒 false（{@code ModList} 查询失败也按未装处理）。</p>
     */
    public static boolean isIronsSpellDamage(@Nullable DamageSource source) {
        if (source == null || !ironsLoaded()) {
            return false;
        }
        try {
            if (source.is(TAG_IRONS_SPELLS)) {
                return true;
            }
        } catch (Throwable ignored) {
            // 标签未生成 / 注册表异常：继续走下面两条，不影响判定
        }
        ResourceKey<DamageType> key = source.typeHolder().unwrapKey().orElse(null);
        if (key != null && IRONS_MOD_ID.equals(key.location().getNamespace())) {
            return true;
        }
        return hasIronsType(source.getEntity()) || hasIronsType(source.getDirectEntity());
    }

    /** 该施法者是否持有铁魔法的法术实体（类名包前缀判定，零类引用）。 */
    public static boolean isIronsSpellCaster(@Nullable LivingEntity caster) {
        return caster != null && ironsLoaded() && hasIronsType(caster);
    }

    private static boolean hasIronsType(@Nullable Entity entity) {
        if (entity == null) {
            return false;
        }
        for (Class<?> c = entity.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            if (c.getName().startsWith(IRONS_PACKAGE)) {
                return true;
            }
        }
        return false;
    }

    /** 铁魔法是否已加载（构造期 / 异常时一律按未装处理，绝不抛）。 */
    public static boolean ironsLoaded() {
        try {
            return ModIds.isLoaded(IRONS_MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }
}
