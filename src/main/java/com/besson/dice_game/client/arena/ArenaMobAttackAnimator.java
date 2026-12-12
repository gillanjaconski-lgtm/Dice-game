package com.besson.dice_game.client.arena;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import javax.annotation.Nullable;

import com.besson.dice_game.battle.BattleState;
import com.besson.dice_game.battle.BattleState.Phase;
import com.besson.dice_game.client.ArenaSound;
import com.besson.dice_game.combat.MobAttackStyle;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.AnimationState;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.monster.AbstractSkeleton;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.entity.monster.CrossbowAttackMob;
import net.minecraft.world.entity.monster.Evoker;
import net.minecraft.world.entity.monster.Ghast;
import net.minecraft.world.entity.monster.Guardian;
import net.minecraft.world.entity.monster.Illusioner;
import net.minecraft.world.entity.monster.Pillager;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.entity.monster.SpellcasterIllager;
import net.minecraft.world.entity.monster.Vex;
import net.minecraft.world.entity.monster.breeze.Breeze;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * 星斗场怪物原版攻击动画控制器（零 GeckoLib / 零 Iris 依赖）。
 *
 * <p>纯客户端视觉驱动：在渲染前临时覆写实体的原版动作与模型字段（行走步态、{@code setAggressive}、
 * 客户端 {@code DATA_LIVING_ENTITY_FLAGS / useItem / useItemRemaining} 驱动原版拉弓/拉弩/举戟模型、
 * {@code setChargingCrossbow}、弩上膛组件、女巫手持伤害喷溅药水、{@code Blaze.setCharged} 全身燃火、
 * {@code Shulker.currentPeekAmount} 开合外壳、{@code Guardian} 摆尾缩刺、{@code Evoker} 举手抖动施法、
 * {@code Ghast.setCharging}、{@code Breeze.shoot}、{@code Warden.sonicBoomAnimationState}、
 * {@code EnderDragon.flapTime} 张嘴振翅等），并在 {@code finally} 的 {@link #restorePose} 中 逐帧还原，
 * 绝不触发原版使用事件、绝不污染世界实体。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class ArenaMobAttackAnimator {

    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    /** 恼鬼弧形飞掠轨迹采样结果（屏幕/世界统一比例）。 */
    public record SwoopSample(
            /** 相对攻方→守方连线的水平进度：0 = 攻方原位，1 = 精准接触守方，>1 = 掠过守方。 */
            float xProgress,
            /** 相对地面基线的额外抬升高度（格，+Y 向上）。 */
            float liftBlocks,
            /** 俯冲/拉起时的前倾俯仰角（度，正值向前俯冲）。 */
            float pitchDeg) {
    }

    /** 客户端 LivingEntity 使用物品状态备份（绕开 startUsingItem 在客户端不置 flags 的原版限制）。 */
    private record SavedItemUse(byte origFlags, ItemStack origUseItem, int origUseRemaining) {
    }

    /** 潜影贝开合壳进度备份。 */
    private record SavedShulkerPeek(float peek, float peekO) {
    }

    /** 守卫者尾巴与尖刺动画字段备份。 */
    private record SavedGuardianAnim(float tail, float tailO, float spikes, float spikesO) {
    }

    /** 末影龙振翅与龙嘴张合相位备份。 */
    private record SavedDragonFlap(float flap, float oFlap) {
    }

    /** 每次渲染独立采样，主通道/阴影通道/世界 tick 不共享动画游标。 */
    private record SavedAnimations(AnimationState[] states, long[] last, long[] accumulated) {
    }

    /** 渲染前备份的原版实体字段快照，由 {@link #restorePose(PoseSnapshot)} 还原。 */
    public static final class PoseSnapshot {
        final LivingEntity entity;
        boolean frozenHands;
        ItemStack frozenOriginalMain;
        ItemStack frozenOriginalOff;
        final float origAttackAnim;
        final float origOAttackAnim;
        final boolean origSwinging;
        final int origSwingTime;
        final int origTickCount;
        final boolean changedAggressive;
        final boolean origAggressive;
        @Nullable
        final SavedItemUse savedItemUse;
        final boolean changedMainHandItem;
        final ItemStack origMainHandItem;
        final boolean changedOffHandItem;
        final ItemStack origOffHandItem;
        final boolean changedCrossbowCharge;
        final boolean origCrossbowCharge;
        final boolean changedVexCharge;
        final boolean origVexCharge;
        final boolean changedGhastCharge;
        final boolean origGhastCharge;
        final boolean changedBlazeCharge;
        final boolean origBlazeCharge;
        @Nullable
        final Byte savedSpell;
        @Nullable
        final SavedAnimations savedAnimations;
        @Nullable
        final SavedShulkerPeek savedShulkerPeek;
        @Nullable
        final SavedGuardianAnim savedGuardianAnim;
        @Nullable
        final SavedDragonFlap savedDragonFlap;
        final float renderPartialTick;
        final float extraLeanDeg;

        PoseSnapshot(LivingEntity entity, float origAttackAnim, float origOAttackAnim,
                     boolean origSwinging, int origSwingTime, int origTickCount,
                     boolean changedAggressive, boolean origAggressive,
                     @Nullable SavedItemUse savedItemUse,
                     boolean changedCrossbowCharge, boolean origCrossbowCharge,
                     boolean changedVexCharge, boolean origVexCharge,
                     boolean changedGhastCharge, boolean origGhastCharge,
                     boolean changedBlazeCharge, boolean origBlazeCharge,
                     @Nullable Byte savedSpell, @Nullable SavedAnimations savedAnimations,
                     boolean changedMainHandItem, ItemStack origMainHandItem,
                     boolean changedOffHandItem, ItemStack origOffHandItem,
                     @Nullable SavedShulkerPeek savedShulkerPeek,
                     @Nullable SavedGuardianAnim savedGuardianAnim,
                     @Nullable SavedDragonFlap savedDragonFlap,
                     float renderPartialTick, float extraLeanDeg) {
            this.entity = entity;
            this.origAttackAnim = origAttackAnim;
            this.origOAttackAnim = origOAttackAnim;
            this.origSwinging = origSwinging;
            this.origSwingTime = origSwingTime;
            this.origTickCount = origTickCount;
            this.changedAggressive = changedAggressive;
            this.origAggressive = origAggressive;
            this.savedItemUse = savedItemUse;
            this.changedCrossbowCharge = changedCrossbowCharge;
            this.origCrossbowCharge = origCrossbowCharge;
            this.changedVexCharge = changedVexCharge;
            this.origVexCharge = origVexCharge;
            this.changedGhastCharge = changedGhastCharge;
            this.origGhastCharge = origGhastCharge;
            this.changedBlazeCharge = changedBlazeCharge;
            this.origBlazeCharge = origBlazeCharge;
            this.savedSpell = savedSpell;
            this.savedAnimations = savedAnimations;
            this.changedMainHandItem = changedMainHandItem;
            this.origMainHandItem = origMainHandItem;
            this.changedOffHandItem = changedOffHandItem;
            this.origOffHandItem = origOffHandItem;
            this.savedShulkerPeek = savedShulkerPeek;
            this.savedGuardianAnim = savedGuardianAnim;
            this.savedDragonFlap = savedDragonFlap;
            this.renderPartialTick = renderPartialTick;
            this.extraLeanDeg = extraLeanDeg;
        }

        /** 传给 {@code EntityRenderDispatcher#render} 的平滑局部 tick（确保 WalkAnimation / Warden / Breeze / 旋转类动画 60fps 丝滑）。 */
        public float renderPartialTick() {
            return renderPartialTick;
        }

        /** 附加前倾/俯冲角（度，用于近战挥击冲势、拉弓后仰、女巫抛药蓄势与甩手、恼鬼弧线俯冲）。 */
        public float extraLeanDeg() {
            return extraLeanDeg;
        }
    }

    // 原版 AnimationState 私有时钟仅在渲染期间改动，随后恢复。
    private static boolean animationFieldsInit;
    @Nullable
    private static Field animationLastField;
    @Nullable
    private static Field animationAccumulatedField;

    // ---- 渲染期共享只读借用物品（绝不被修改，不污染世界实体） ----
    @Nullable
    private static ItemStack borrowedTrident;
    @Nullable
    private static ItemStack borrowedSplashHarming;

    // ---- LivingEntity 客户端物品使用状态反射句柄 ----
    private static boolean livingUseInit = false;
    @Nullable
    private static EntityDataAccessor<Byte> livingFlagsAccessor;
    @Nullable
    private static Field livingUseItemField;
    @Nullable
    private static Field livingUseRemainingField;

    // 只改客户端模型读取的施法标志，不调用会同时改 currentSpell 的服务器行为方法。
    private static boolean spellAccessorInit;
    @Nullable
    private static EntityDataAccessor<Byte> spellAccessor;

    // ---- Piglin 上弦读取反射句柄 ----
    private static boolean piglinChargeInit = false;
    @Nullable
    private static Method piglinIsChargingMethod;

    // ---- Blaze 燃火蓄力反射句柄 ----
    private static boolean blazeChargeInit = false;
    @Nullable
    private static Method blazeSetChargedMethod;

    // ---- Shulker 开合壳反射句柄 ----
    private static boolean shulkerPeekInit = false;
    @Nullable
    private static Field shulkerPeekField;
    @Nullable
    private static Field shulkerPeekOField;

    // ---- Guardian 摆尾与尖刺反射句柄 ----
    private static boolean guardianAnimInit = false;
    @Nullable
    private static Field guardianTailField;
    @Nullable
    private static Field guardianTailOField;
    @Nullable
    private static Field guardianSpikesField;
    @Nullable
    private static Field guardianSpikesOField;

    private ArenaMobAttackAnimator() {
    }

    // ------------------------------------------------------------------ 反射桥接（全懒加载 + 安全降级）

    @SuppressWarnings("unchecked")
    private static void ensureLivingUseReflect() {
        if (livingUseInit) {
            return;
        }
        livingUseInit = true;
        try {
            Field fFlags = LivingEntity.class.getDeclaredField("DATA_LIVING_ENTITY_FLAGS");
            fFlags.setAccessible(true);
            livingFlagsAccessor = (EntityDataAccessor<Byte>) fFlags.get(null);

            Field fItem = LivingEntity.class.getDeclaredField("useItem");
            fItem.setAccessible(true);
            livingUseItemField = fItem;

            Field fRem = LivingEntity.class.getDeclaredField("useItemRemaining");
            fRem.setAccessible(true);
            livingUseRemainingField = fRem;
        } catch (Throwable ignored) {
            livingFlagsAccessor = null;
            livingUseItemField = null;
            livingUseRemainingField = null;
            LOGGER.warn("[星斗场] 原版物品使用动画字段不可用，跳过拉弓/拉弩进度桥接", ignored);
        }
    }

    /**
     * 在客户端纯渲染期设置 {@link LivingEntity} 的物品使用状态（{@code isUsingItem / useItem / useItemRemaining}）。
     *
     * <p>为什么不调 {@link LivingEntity#startUsingItem}：原版 {@code startUsingItem} 在客户端被
     * {@code if (!level.isClientSide)} 拦截，不会置 {@code DATA_LIVING_ENTITY_FLAGS} 的 bit 1，导致
     * {@code ItemProperties}（弓 {@code pulling/pull}、弩 {@code pulling/pull}、三叉戟 {@code throwing}）
     * 与 {@code AnimationUtils.animateCrossbowCharge} 读到的 {@code isUsingItem()} 恒为 {@code false}、
     * {@code getTicksUsingItem()} 恒为 0。此处直接改写这三个渲染读字段并在 {@link #restorePose} 原样还原，
     * 零事件、零污染。</p>
     */
    @Nullable
    private static SavedItemUse applyClientItemUse(LivingEntity ent, InteractionHand hand,
                                                   ItemStack activeStack, int usedTicks) {
        ensureLivingUseReflect();
        if (livingFlagsAccessor == null || livingUseItemField == null || livingUseRemainingField == null) {
            return null;
        }
        SavedItemUse saved = null;
        try {
            byte origFlags = ent.getEntityData().get(livingFlagsAccessor);
            ItemStack origUseItem = (ItemStack) livingUseItemField.get(ent);
            int origUseRem = livingUseRemainingField.getInt(ent);
            saved = new SavedItemUse(origFlags, origUseItem, origUseRem);

            boolean using = activeStack != null && !activeStack.isEmpty();
            byte newFlags;
            if (using) {
                newFlags = (byte) ((origFlags | 1) & ~2);
                if (hand == InteractionHand.OFF_HAND) {
                    newFlags = (byte) (newFlags | 2);
                }
            } else {
                newFlags = (byte) (origFlags & ~1);
            }
            // 先写 SynchedEntityData，再写 useItem / useItemRemaining 覆盖 onSyncedDataUpdated 的默认重置
            ent.getEntityData().set(livingFlagsAccessor, newFlags);
            if (using) {
                int duration = Math.max(1, activeStack.getUseDuration(ent));
                int clampedUsed = Mth.clamp(usedTicks, 0, duration - 1);
                livingUseItemField.set(ent, activeStack);
                livingUseRemainingField.setInt(ent, duration - clampedUsed);
            } else {
                livingUseItemField.set(ent, ItemStack.EMPTY);
                livingUseRemainingField.setInt(ent, 0);
            }
            return saved;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            // 即使只写入了部分字段，也用写入前的快照回滚。
            restoreClientItemUse(ent, saved);
            return null;
        }
    }

    private static void restoreClientItemUse(LivingEntity ent, @Nullable SavedItemUse saved) {
        if (saved == null || livingFlagsAccessor == null || livingUseItemField == null || livingUseRemainingField == null) {
            return;
        }
        try {
            ent.getEntityData().set(livingFlagsAccessor, saved.origFlags);
            livingUseItemField.set(ent, saved.origUseItem);
            livingUseRemainingField.setInt(ent, saved.origUseRemaining);
        } catch (Throwable ignored) {
        }
    }

    @Nullable
    @SuppressWarnings("unchecked")
    private static Byte applySpellPose(SpellcasterIllager illager, byte spellId) {
        if (!spellAccessorInit) {
            spellAccessorInit = true;
            try {
                Field field = SpellcasterIllager.class.getDeclaredField("DATA_SPELL_CASTING_ID");
                field.setAccessible(true);
                spellAccessor = (EntityDataAccessor<Byte>) field.get(null);
            } catch (ReflectiveOperationException | RuntimeException failure) {
                LOGGER.warn("[星斗场] 原版施法动画字段不可用", failure);
            }
        }
        if (spellAccessor == null) {
            return null;
        }
        byte original = illager.getEntityData().get(spellAccessor);
        illager.getEntityData().set(spellAccessor, spellId);
        return original;
    }

    @Nullable
    private static SavedAnimations applyAnimationStates(AnimationState active, AnimationState... states) {
        if (!animationFieldsInit) {
            animationFieldsInit = true;
            try {
                animationLastField = AnimationState.class.getDeclaredField("lastTime");
                animationAccumulatedField = AnimationState.class.getDeclaredField("accumulatedTime");
                animationLastField.setAccessible(true);
                animationAccumulatedField.setAccessible(true);
            } catch (ReflectiveOperationException | RuntimeException failure) {
                animationLastField = null;
                animationAccumulatedField = null;
                LOGGER.warn("[星斗场] 原版关键帧动画时钟不可用", failure);
            }
        }
        if (animationLastField == null || animationAccumulatedField == null) {
            return null;
        }
        long[] last = new long[states.length];
        long[] accumulated = new long[states.length];
        try {
            for (int i = 0; i < states.length; i++) {
                last[i] = animationLastField.getLong(states[i]);
                accumulated[i] = animationAccumulatedField.getLong(states[i]);
            }
        } catch (ReflectiveOperationException failure) {
            return null; // 完整读取失败时不写任何字段。
        }
        for (AnimationState state : states) {
            state.stop();
        }
        active.start(0);
        return new SavedAnimations(states, last, accumulated);
    }

    private static void restoreAnimationStates(@Nullable SavedAnimations saved) {
        if (saved == null) {
            return;
        }
        try {
            for (int i = 0; i < saved.states.length; i++) {
                animationLastField.setLong(saved.states[i], saved.last[i]);
                animationAccumulatedField.setLong(saved.states[i], saved.accumulated[i]);
            }
        } catch (ReflectiveOperationException failure) {
            LOGGER.error("[星斗场] 原版动画时钟还原失败", failure);
        }
    }

    @Nullable
    private static Boolean readPiglinCharging(Piglin piglin) {
        if (!piglinChargeInit) {
            piglinChargeInit = true;
            try {
                Method m = Piglin.class.getDeclaredMethod("isChargingCrossbow");
                m.setAccessible(true);
                piglinIsChargingMethod = m;
            } catch (Throwable ignored) {
                piglinIsChargingMethod = null;
            }
        }
        if (piglinIsChargingMethod != null) {
            try {
                return Boolean.TRUE.equals(piglinIsChargingMethod.invoke(piglin));
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static void setBlazeCharged(Blaze blaze, boolean charged) {
        if (!blazeChargeInit) {
            blazeChargeInit = true;
            try {
                Method m = Blaze.class.getDeclaredMethod("setCharged", boolean.class);
                m.setAccessible(true);
                blazeSetChargedMethod = m;
            } catch (Throwable ignored) {
                blazeSetChargedMethod = null;
            }
        }
        if (blazeSetChargedMethod != null) {
            try {
                blazeSetChargedMethod.invoke(blaze, charged);
            } catch (Throwable ignored) {
            }
        }
    }

    @Nullable
    private static SavedShulkerPeek applyShulkerPeek(Shulker shulker, float peekAmount) {
        if (!shulkerPeekInit) {
            shulkerPeekInit = true;
            try {
                Field fCur = Shulker.class.getDeclaredField("currentPeekAmount");
                fCur.setAccessible(true);
                shulkerPeekField = fCur;

                Field fOld = Shulker.class.getDeclaredField("currentPeekAmountO");
                fOld.setAccessible(true);
                shulkerPeekOField = fOld;
            } catch (Throwable ignored) {
                shulkerPeekField = null;
                shulkerPeekOField = null;
            }
        }
        if (shulkerPeekField == null || shulkerPeekOField == null) {
            return null;
        }
        try {
            float origCur = shulkerPeekField.getFloat(shulker);
            float origOld = shulkerPeekOField.getFloat(shulker);
            float p = Mth.clamp(peekAmount, 0f, 1f);
            shulkerPeekField.setFloat(shulker, p);
            shulkerPeekOField.setFloat(shulker, p);
            return new SavedShulkerPeek(origCur, origOld);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void restoreShulkerPeek(Shulker shulker, @Nullable SavedShulkerPeek saved) {
        if (saved == null || shulkerPeekField == null || shulkerPeekOField == null) {
            return;
        }
        try {
            shulkerPeekField.setFloat(shulker, saved.peek);
            shulkerPeekOField.setFloat(shulker, saved.peekO);
        } catch (Throwable ignored) {
        }
    }

    @Nullable
    private static SavedGuardianAnim applyGuardianAnim(Guardian guardian, float tailOffset, float spikesAmount) {
        if (!guardianAnimInit) {
            guardianAnimInit = true;
            try {
                Field fTail = Guardian.class.getDeclaredField("clientSideTailAnimation");
                fTail.setAccessible(true);
                guardianTailField = fTail;

                Field fTailO = Guardian.class.getDeclaredField("clientSideTailAnimationO");
                fTailO.setAccessible(true);
                guardianTailOField = fTailO;

                Field fSpikes = Guardian.class.getDeclaredField("clientSideSpikesAnimation");
                fSpikes.setAccessible(true);
                guardianSpikesField = fSpikes;

                Field fSpikesO = Guardian.class.getDeclaredField("clientSideSpikesAnimationO");
                fSpikesO.setAccessible(true);
                guardianSpikesOField = fSpikesO;
            } catch (Throwable ignored) {
                guardianTailField = null;
                guardianTailOField = null;
                guardianSpikesField = null;
                guardianSpikesOField = null;
            }
        }
        if (guardianTailField == null || guardianTailOField == null
                || guardianSpikesField == null || guardianSpikesOField == null) {
            return null;
        }
        try {
            float origTail = guardianTailField.getFloat(guardian);
            float origTailO = guardianTailOField.getFloat(guardian);
            float origSpikes = guardianSpikesField.getFloat(guardian);
            float origSpikesO = guardianSpikesOField.getFloat(guardian);

            float newTail = origTail + tailOffset;
            float sp = Mth.clamp(spikesAmount, 0f, 1f);
            guardianTailField.setFloat(guardian, newTail);
            guardianTailOField.setFloat(guardian, newTail);
            guardianSpikesField.setFloat(guardian, sp);
            guardianSpikesOField.setFloat(guardian, sp);
            return new SavedGuardianAnim(origTail, origTailO, origSpikes, origSpikesO);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void restoreGuardianAnim(Guardian guardian, @Nullable SavedGuardianAnim saved) {
        if (saved == null || guardianTailField == null || guardianTailOField == null
                || guardianSpikesField == null || guardianSpikesOField == null) {
            return;
        }
        try {
            guardianTailField.setFloat(guardian, saved.tail);
            guardianTailOField.setFloat(guardian, saved.tailO);
            guardianSpikesField.setFloat(guardian, saved.spikes);
            guardianSpikesOField.setFloat(guardian, saved.spikesO);
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ 会话与时间窗口

    /** 关键帧状态已逐帧恢复；结束时只清理本界面驱动的行走步速。 */
    public static void resetSession(@Nullable LivingEntity atkEntity) {
        if (atkEntity != null) {
            atkEntity.walkAnimation.setSpeed(0f);
        }
    }

    /** 当前战斗状态是否正处于怪物攻击演出窗口（ATTACK → SETTLE → DEATH → FADE）。 */
    public static boolean isMobAttackWindow(BattleState S) {
        return S != null
                && S.hasMobAttackAnim()
                && S.kongfuStartMs != 0L
                && S.atkEntity != null
                && (S.phase == Phase.ATTACK || S.phase == Phase.WAIT_CHAIN || S.phase == Phase.CHASE
                        || S.phase == Phase.SETTLE || S.phase == Phase.DEATH || S.phase == Phase.FADE);
    }

    /** 返回当前活跃怪物攻击的连续秒数（非怪物攻击期返回 {@code -1f}）。 */
    public static float activeElapsedSec(BattleState S) {
        if (!isMobAttackWindow(S)) {
            return -1f;
        }
        return Math.max(0f, (System.currentTimeMillis() - S.kongfuStartMs) / 1000f);
    }

    /**
     * 每 client tick（20Hz）更新近战怪物的原版迈腿行走步态（{@code WalkAnimationState}），
     * 避开在 60/120fps 渲染循环内推进导致的帧率依赖与阴影/主通道重复加速。
     */
    public static void tickClient(BattleState S) {
        if (S == null || S.atkEntity == null) {
            return;
        }
        MobAttackStyle style = MobAttackStyle.byId(S.attackAnimId);
        if (style != null && style.motion() == MobAttackStyle.Motion.WALK_MELEE && isMobAttackWindow(S)) {
            float elapsed = activeElapsedSec(S);
            boolean walking = !S.atkLunged && elapsed >= 0f && elapsed < style.walkEndSeconds() - 0.02f;
            if (walking) {
                S.atkEntity.walkAnimation.update(0.90f, 0.55f);
            } else {
                S.atkEntity.walkAnimation.update(0.0f, 0.45f);
            }
        } else if (S.atkEntity.walkAnimation.speed() > 0.005f) {
            S.atkEntity.walkAnimation.update(0.0f, 0.45f);
        }
    }

    /**
     * 计算近战怪走近守方的水平插值进度 {@code [0..1]}（0 = 攻方原位，1 = 贴身攻击位）。
     * 一旦 {@code atkLunged} 置真即稳定停在贴身位，不再回退瞬移。
     */
    public static float meleeWalkProgress(MobAttackStyle style, float elapsedSec, boolean atkLunged) {
        if (style == null || style.motion() != MobAttackStyle.Motion.WALK_MELEE) {
            return 0f;
        }
        if (atkLunged) {
            return 1f;
        }
        float walkEnd = Math.max(0.05f, style.walkEndSeconds());
        float k = Mth.clamp(elapsedSec / walkEnd, 0f, 1f);
        // 平滑加速迈步并稳健刹停
        return k * k * (3f - 2f * k);
    }

    /**
     * 计算恼鬼弧形飞掠穿过守方的实时轨迹：
     * <ul>
     *   <li>{@code 0.00..0.18s}：轻微后拉并向上蓄力抬升至 +0.95 格；</li>
     *   <li>{@code 0.18..0.56s}：沿优雅下弯弧线俯冲直抵守方身体（{@code t = 0.56s} 时 {@code xProgress = 1.0} 精准接触）；</li>
     *   <li>{@code 0.56..1.06s}：穿过守方后顺势向上扬起飞掠至 {@code xProgress = 1.38} 优雅悬停。</li>
     * </ul>
     */
    public static SwoopSample sampleVexSwoop(float elapsedSec) {
        float t = Math.max(0f, elapsedSec);
        if (t < 0.18f) {
            float k = t / 0.18f;
            float s = k * k * (3f - 2f * k);
            return new SwoopSample(-0.10f * s, 0.95f * s, -12f * s);
        }
        if (t < 0.56f) {
            float u = (t - 0.18f) / 0.38f;
            float xEase = u * u * (2.2f - 1.2f * u);
            float xProg = -0.10f + 1.10f * Mth.clamp(xEase, 0f, 1f);
            // 二次下弯弧线：从 +0.95 格顺滑俯冲切入守方胸腰高度（+0.12 格）
            float lift = 0.95f * (1f - u) * (1f - u) + 0.12f * u;
            float pitch = Mth.lerp(u, -10f, 28f);
            return new SwoopSample(xProg, lift, pitch);
        }
        float v = Mth.clamp((t - 0.56f) / 0.50f, 0f, 1f);
        float outEase = 1f - (1f - v) * (1f - v);
        float xProg = 1.00f + 0.38f * outEase;
        float lift = 0.12f + 0.86f * (float) Math.sin(v * Math.PI * 0.65);
        float pitch = Mth.lerp(outEase, 24f, -8f);
        return new SwoopSample(xProg, lift, pitch);
    }

    // ------------------------------------------------------------------ 节拍原版音效

    /**
     * 每帧检查并播放怪物攻击的各节拍原版音效（通过 {@code S.mobAudioCueMask} 位图保证每拍只播一次）。
     */
    public static void tickAudioCues(BattleState S) {
        if (!isMobAttackWindow(S)) {
            return;
        }
        MobAttackStyle style = MobAttackStyle.byId(S.attackAnimId);
        if (style == null) {
            return;
        }
        float t = activeElapsedSec(S);
        switch (style) {
            case MELEE -> {
                if (t >= 0.42f) {
                    cueOnce(S, 0, SoundEvents.PLAYER_ATTACK_STRONG, 0.95f, 0.72f);
                }
            }
            case VINDICATOR -> {
                if (t >= 0.04f) {
                    cueOnce(S, 0, SoundEvents.VINDICATOR_AMBIENT, 1.05f, 0.85f);
                }
                if (t >= 0.42f) {
                    cueOnce(S, 1, SoundEvents.PLAYER_ATTACK_STRONG, 0.88f, 0.95f);
                }
            }
            case BOW -> {
                if (t >= style.releaseSeconds()) {
                    cueOnce(S, 0, SoundEvents.SKELETON_SHOOT, 1.0f, 1.05f);
                }
                if (t >= style.hitSeconds()) {
                    cueOnce(S, 1, SoundEvents.ARROW_HIT, 1.0f, 1.05f);
                }
            }
            case CROSSBOW -> {
                if (t >= 0.02f) {
                    cueOnce(S, 0, SoundEvents.CROSSBOW_LOADING_START.value(), 1.0f, 0.95f);
                }
                if (t >= 0.56f) {
                    cueOnce(S, 1, SoundEvents.CROSSBOW_LOADING_END.value(), 1.0f, 1.0f);
                }
                if (t >= style.releaseSeconds()) {
                    cueOnce(S, 2, SoundEvents.CROSSBOW_SHOOT, 1.0f, 1.05f);
                }
                if (t >= style.hitSeconds()) {
                    cueOnce(S, 3, SoundEvents.CROSSBOW_HIT, 1.0f, 1.05f);
                }
            }
            case VEX -> {
                if (t >= 0.02f) {
                    cueOnce(S, 0, SoundEvents.VEX_CHARGE, 1.0f, 1.10f);
                }
                if (t >= style.hitSeconds()) {
                    cueOnce(S, 1, SoundEvents.PLAYER_ATTACK_SWEEP, 1.15f, 0.95f);
                }
            }
            case WITCH -> {
                if (t >= style.releaseSeconds()) {
                    cueOnce(S, 0, SoundEvents.WITCH_THROW, 1.0f, 1.05f);
                }
                if (t >= style.hitSeconds()) {
                    cueOnce(S, 1, SoundEvents.SPLASH_POTION_BREAK, 1.0f, 1.10f);
                }
            }
            case WARDEN -> {
                if (t >= 0.02f) {
                    cueOnce(S, 0, SoundEvents.WARDEN_SONIC_CHARGE, 1.0f, 1.25f);
                }
                if (t >= style.releaseSeconds()) {
                    cueOnce(S, 1, SoundEvents.WARDEN_SONIC_BOOM, 1.0f, 1.35f);
                }
            }
            case TRIDENT -> {
                if (t >= style.releaseSeconds()) {
                    cueOnce(S, 0, SoundEvents.TRIDENT_THROW.value(), 1.0f, 1.10f);
                }
                if (t >= style.hitSeconds()) {
                    cueOnce(S, 1, SoundEvents.TRIDENT_HIT, 1.0f, 1.05f);
                }
            }
            case FIREBALL -> {
                if (t >= style.releaseSeconds()) {
                    cueOnce(S, 0, SoundEvents.BLAZE_SHOOT, 1.0f, 1.05f);
                }
            }
            case WITHER_SKULL -> {
                if (t >= style.releaseSeconds()) {
                    cueOnce(S, 0, SoundEvents.WITHER_SHOOT, 1.0f, 1.15f);
                }
                if (t >= style.hitSeconds()) {
                    cueOnce(S, 1, SoundEvents.GENERIC_EXPLODE.value(), 1.20f, 0.65f);
                }
            }
            case GHAST_FIREBALL -> {
                if (t >= 0.04f) {
                    cueOnce(S, 0, SoundEvents.GHAST_WARN, 1.0f, 1.05f);
                }
                if (t >= style.releaseSeconds()) {
                    cueOnce(S, 1, SoundEvents.GHAST_SHOOT, 1.0f, 1.15f);
                }
                if (t >= style.hitSeconds()) {
                    cueOnce(S, 2, SoundEvents.GENERIC_EXPLODE.value(), 1.05f, 0.75f);
                }
            }
            case WIND_CHARGE -> {
                if (t >= 0.04f) {
                    cueOnce(S, 0, SoundEvents.BREEZE_INHALE, 1.0f, 1.0f);
                }
                if (t >= style.releaseSeconds()) {
                    cueOnce(S, 1, SoundEvents.BREEZE_SHOOT, 1.0f, 1.10f);
                }
                if (t >= style.hitSeconds()) {
                    cueOnce(S, 2, SoundEvents.BREEZE_WIND_CHARGE_BURST.value(), 1.0f, 0.95f);
                }
            }
            case EVOKER -> {
                if (t >= 0.06f) {
                    cueOnce(S, 0, SoundEvents.EVOKER_CAST_SPELL, 1.0f, 1.10f);
                }
                if (t >= style.hitSeconds() - 0.14f) {
                    cueOnce(S, 1, SoundEvents.EVOKER_FANGS_ATTACK, 1.0f, 1.10f);
                }
            }
            case SNOWBALL -> {
                if (t >= style.releaseSeconds()) {
                    cueOnce(S, 0, SoundEvents.SNOWBALL_THROW, 0.9f, 1.0f);
                }
            }
            case SHULKER -> {
                if (t >= 0.04f) {
                    cueOnce(S, 0, SoundEvents.SHULKER_OPEN, 1.0f, 0.95f);
                }
                if (t >= style.releaseSeconds()) {
                    cueOnce(S, 1, SoundEvents.SHULKER_SHOOT, 1.0f, 1.05f);
                }
                if (t >= 0.84f) {
                    cueOnce(S, 2, SoundEvents.SHULKER_CLOSE, 1.0f, 0.85f);
                }
                if (t >= style.hitSeconds()) {
                    cueOnce(S, 3, SoundEvents.SHULKER_BULLET_HIT, 1.0f, 1.05f);
                }
            }
            case LLAMA_SPIT -> {
                if (t >= style.releaseSeconds()) {
                    cueOnce(S, 0, SoundEvents.LLAMA_SPIT, 1.0f, 1.05f);
                }
            }
            case GUARDIAN -> {
                if (t >= 0.14f) {
                    cueOnce(S, 0, SoundEvents.GUARDIAN_ATTACK, 1.0f, 1.05f);
                }
            }
            case RANGED_GENERIC -> {
                if (t >= style.releaseSeconds()) {
                    cueOnce(S, 0, SoundEvents.SKELETON_SHOOT, 1.0f, 1.0f);
                }
            }
            case WARDEN_MELEE -> {
                if (t >= 0.02f) {
                    cueOnce(S, 0, SoundEvents.WARDEN_SONIC_CHARGE, 1.30f, 0.55f);
                }
                if (t >= 0.42f) {
                    cueOnce(S, 1, SoundEvents.PLAYER_ATTACK_STRONG, 0.70f, 1.10f);
                }
            }
            case ENDER_DRAGON_BREATH -> {
                if (t >= style.releaseSeconds()) {
                    cueOnce(S, 0, SoundEvents.ENDER_DRAGON_SHOOT, 1.0f, 1.15f);
                }
                if (t >= style.hitSeconds()) {
                    cueOnce(S, 1, SoundEvents.DRAGON_FIREBALL_EXPLODE, 1.0f, 1.00f);
                }
            }
            case ENDER_DRAGON_CHARGE -> {
                if (t >= 0.02f) {
                    cueOnce(S, 0, SoundEvents.PLAYER_ATTACK_SWEEP, 0.72f, 1.00f);
                }
                if (t >= 0.42f) {
                    cueOnce(S, 1, SoundEvents.PLAYER_ATTACK_STRONG, 0.62f, 1.20f);
                }
            }
        }
    }

    private static void cueOnce(BattleState S, int bit, @Nullable SoundEvent sound, float pitch, float volume) {
        if (sound == null) {
            return;
        }
        int mask = 1 << bit;
        if ((S.mobAudioCueMask & mask) != 0) {
            return;
        }
        S.mobAudioCueMask |= mask;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getSoundManager() != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, volume * ArenaSound.MASTER_VOLUME));
        }
    }

    // ------------------------------------------------------------------ 实体原版姿势切换与还原

    /**
     * 在调用 {@code EntityRenderDispatcher#render} 前，将怪物实体的原版动作状态切换到本帧精确姿势。
     * 必须与 {@link #restorePose(PoseSnapshot)} 在 {@code try / finally} 中配对调用。
     */
    public static PoseSnapshot applyPose(LivingEntity ent, com.besson.dice_game.combat.AttackSnapshot attack,
                                         float elapsedSec, long animStartMs) {
        if (attack == null || !ent.getUUID().equals(attack.actorId())) return null;
        ItemStack main = ent.getMainHandItem();
        ItemStack off = ent.getOffhandItem();
        boolean applied = false;
        try {
            ent.setItemInHand(InteractionHand.MAIN_HAND, attack.mainHand());
            ent.setItemInHand(InteractionHand.OFF_HAND, attack.offHand());
            ent.setItemInHand(attack.selectedHand(), attack.selectedWeapon());
            MobAttackStyle style = MobAttackStyle.byId(attack.animId());
            PoseSnapshot pose = applyPose(ent, style == null ? MobAttackStyle.MELEE : style, elapsedSec, animStartMs);
            pose.frozenHands = true;
            pose.frozenOriginalMain = main;
            pose.frozenOriginalOff = off;
            if (style == null) {
                float swing = Mth.clamp(elapsedSec / Math.max(.05f, attack.hitOffsetTicks() / 20f), 0f, 1f);
                ent.attackAnim = ent.oAttackAnim = elapsedSec < attack.totalTicks() / 20f ? swing : 0f;
                ent.swinging = swing < 1f;
            }
            applied = true;
            return pose;
        } finally {
            if (!applied) {
                ent.setItemInHand(InteractionHand.MAIN_HAND, main);
                ent.setItemInHand(InteractionHand.OFF_HAND, off);
            }
        }
    }

    public static PoseSnapshot applyPose(LivingEntity ent, MobAttackStyle style,
                                         float elapsedSec, long animStartMs) {
        float origAtk = ent.attackAnim;
        float origOAtk = ent.oAttackAnim;
        boolean origSwinging = ent.swinging;
        int origSwingTime = ent.swingTime;
        int origTick = ent.tickCount;

        boolean changedAgg = false;
        boolean origAgg = false;
        SavedItemUse savedItemUse = null;
        boolean changedMainHand = false;
        ItemStack origMainHand = ItemStack.EMPTY;
        boolean changedOffHand = false;
        ItemStack origOffHand = ItemStack.EMPTY;
        boolean changedCrossbow = false;
        boolean origCrossbow = false;
        boolean changedVex = false;
        boolean origVex = false;
        boolean changedGhast = false;
        boolean origGhast = false;
        boolean changedBlaze = false;
        boolean origBlaze = false;
        Byte savedSpell = null;
        SavedAnimations savedAnimations = null;
        SavedShulkerPeek savedShulker = null;
        SavedGuardianAnim savedGuardian = null;
        SavedDragonFlap savedDragon = null;

        Minecraft mc = Minecraft.getInstance();
        float renderPartial = mc != null ? mc.getTimer().getGameTimeDeltaPartialTick(true) : 1.0f;
        float extraLeanDeg = 0f;

        float t = Math.max(0f, elapsedSec);

        switch (style) {
            case MELEE, VINDICATOR, WARDEN_MELEE, ENDER_DRAGON_CHARGE -> {
                if (ent instanceof Mob mob) {
                    origAgg = mob.isAggressive();
                    changedAgg = true;
                    // 僵尸双臂前举、卫道士举斧、凋灵骷髅举剑：走近与出击全程保持战斗姿态
                    mob.setAggressive(t < style.totalSeconds() - 0.08f);
                }
                // 到达贴身位后播放清晰有力的原版抬手挥击（0.40s .. 0.78s）
                if (t >= 0.40f && t <= 0.78f) {
                    float swing = Mth.clamp((t - 0.40f) / 0.36f, 0f, 1f);
                    ent.attackAnim = swing;
                    ent.oAttackAnim = swing;
                    ent.swinging = swing < 1f;
                    // 附带自然前冲微倾，令蜘蛛/史莱姆/劫掠兽/苦力怕等无挥臂模型也能看出扑击力度
                    extraLeanDeg = 14f * (float) Math.sin(swing * Math.PI);
                } else {
                    ent.attackAnim = 0f;
                    ent.oAttackAnim = 0f;
                    ent.swinging = false;
                    ent.swingTime = 0;
                }
            }
            case BOW -> {
                // Preserve the real/tagged weapon. Never conjure a bow for an unarmed skeleton.
                InteractionHand bowHand = InteractionHand.MAIN_HAND;
                if (com.besson.dice_game.combat.WeaponCategory.classify(ent.getMainHandItem())
                        != com.besson.dice_game.combat.WeaponCategory.BOW
                        && com.besson.dice_game.combat.WeaponCategory.classify(ent.getOffhandItem())
                        == com.besson.dice_game.combat.WeaponCategory.BOW) {
                    bowHand = InteractionHand.OFF_HAND;
                    if (ent instanceof AbstractSkeleton || ent instanceof Illusioner) {
                        origMainHand = ent.getMainHandItem();
                        origOffHand = ent.getOffhandItem();
                        changedMainHand = changedOffHand = true;
                        ent.setItemInHand(InteractionHand.MAIN_HAND, origOffHand);
                        ent.setItemInHand(InteractionHand.OFF_HAND, origMainHand);
                        bowHand = InteractionHand.MAIN_HAND;
                    }
                }
                if (ent instanceof Mob mob) {
                    origAgg = mob.isAggressive();
                    changedAgg = true;
                    // 全程抬弓瞄准直至放箭收势
                    mob.setAggressive(t < style.releaseSeconds() + 0.24f);
                }
                if (ent instanceof Illusioner illusioner) {
                    // 施法姿势优先级高于拉弓；仅此帧隐藏原有施法标志，之后原样恢复。
                    savedSpell = applySpellPose(illusioner, (byte) 0);
                }
                // 驱动原版弓拉弦动画：0..0.56s 从 bow_pulling_0 → 1 → 2 完整拉满，0.56..0.72s 满弓稳瞄，0.72s 放箭弹回！
                if (t < style.releaseSeconds()) {
                    ItemStack bowStack = ent.getItemInHand(bowHand);
                    if (!bowStack.isEmpty()) {
                        float drawK = Mth.clamp(t / Math.max(0.05f, style.releaseSeconds() - 0.16f), 0f, 1f);
                        int usedTicks = Math.round(drawK * 20.0f);
                        savedItemUse = applyClientItemUse(ent, bowHand, bowStack, usedTicks);
                    }
                    // 随拉弓缓缓后仰蓄力
                    float k = Mth.clamp(t / Math.max(0.05f, style.releaseSeconds()), 0f, 1f);
                    extraLeanDeg = -5.5f * k * k * (3f - 2f * k);
                } else {
                    savedItemUse = applyClientItemUse(ent, bowHand, ItemStack.EMPTY, 0);
                    if (t < style.releaseSeconds() + 0.18f) {
                        float kick = 1f - (t - style.releaseSeconds()) / 0.18f;
                        extraLeanDeg = -7.5f * kick; // 放箭瞬间轻微后坐力
                    }
                }
                ent.attackAnim = 0f;
                ent.oAttackAnim = 0f;
                ent.swinging = false;
            }
            case CROSSBOW -> {
                // 原版三段式拉弩动画：
                // 1) 0.00..0.62s 上弦（CROSSBOW_CHARGE）：左手沿弦拉动 + 弩模型 crossbow_pulling_0 → 1 → 2；
                // 2) 0.62..0.92s 瞄准（CROSSBOW_HOLD）：双手端平举弩 + 弩切换 crossbow_arrow 上膛箭模型；
                // 3) 0.92s+ 击发：弩恢复未装填空弩 + 后坐力 + 高速弩箭射出。
                final float chargeEnd = 0.62f;
                final float rel = style.releaseSeconds();
                boolean charging = t < chargeEnd;
                boolean loadedAim = t >= chargeEnd && t < rel;
                boolean holdingPose = t >= chargeEnd && t < rel + 0.24f;

                InteractionHand cbHand = InteractionHand.MAIN_HAND;
                ItemStack origHandStack = ent.getMainHandItem();
                if (com.besson.dice_game.combat.WeaponCategory.classify(origHandStack)
                        != com.besson.dice_game.combat.WeaponCategory.CROSSBOW
                        && com.besson.dice_game.combat.WeaponCategory.classify(ent.getOffhandItem())
                        == com.besson.dice_game.combat.WeaponCategory.CROSSBOW) {
                    cbHand = InteractionHand.OFF_HAND;
                    origHandStack = ent.getOffhandItem();
                }

                if (cbHand == InteractionHand.OFF_HAND && (ent instanceof Pillager || ent instanceof Piglin)) {
                    // 原版模型以主手/主臂为准。避免猪灵主手近战武器抢占 CROSSBOW_CHARGE。
                    origOffHand = ent.getOffhandItem();
                    changedOffHand = true;
                    ent.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
                    cbHand = InteractionHand.MAIN_HAND;
                }

                // 渲染期替换对应装填状态的弩副本（保留原弩附魔光效，绝不改动原物品栈）
                ItemStack variantStack = makeCrossbowVariant(origHandStack, loadedAim);
                if (cbHand == InteractionHand.MAIN_HAND) {
                    origMainHand = ent.getMainHandItem();
                    changedMainHand = true;
                    ent.setItemInHand(InteractionHand.MAIN_HAND, variantStack);
                } else {
                    origOffHand = ent.getOffhandItem();
                    changedOffHand = true;
                    ent.setItemInHand(InteractionHand.OFF_HAND, variantStack);
                }

                if (ent instanceof CrossbowAttackMob cb) {
                    Boolean chargeBefore = ent instanceof Pillager p ? p.isChargingCrossbow()
                            : ent instanceof Piglin piglin ? readPiglinCharging(piglin) : null;
                    // 不可读取第三方弩手的原状态时，不盲目改写其蓄力标志。
                    if (chargeBefore != null) {
                        origCrossbow = chargeBefore;
                        changedCrossbow = true;
                        cb.setChargingCrossbow(charging);
                    }
                }
                if (ent instanceof Mob mob) {
                    origAgg = mob.isAggressive();
                    changedAgg = true;
                    mob.setAggressive(charging || holdingPose);
                }

                if (charging) {
                    ItemStack activeCb = ent.getItemInHand(cbHand);
                    int chargeDur = Math.max(1, CrossbowItem.getChargeDuration(activeCb, ent));
                    float pullK = Mth.clamp(t / Math.max(0.05f, chargeEnd - 0.08f), 0f, 1f);
                    int usedTicks = Math.round(pullK * chargeDur);
                    savedItemUse = applyClientItemUse(ent, cbHand, activeCb, usedTicks);
                    extraLeanDeg = -3.5f * pullK;
                } else {
                    savedItemUse = applyClientItemUse(ent, cbHand, ItemStack.EMPTY, 0);
                    if (t >= rel && t < rel + 0.18f) {
                        float kick = 1f - (t - rel) / 0.18f;
                        extraLeanDeg = -9.5f * kick;
                    }
                }
                ent.attackAnim = 0f;
                ent.oAttackAnim = 0f;
                ent.swinging = false;
            }
            case VEX -> {
                if (ent instanceof Vex vex) {
                    origVex = vex.isCharging();
                    changedVex = true;
                    vex.setIsCharging(t < style.totalSeconds() - 0.10f);
                }
                SwoopSample swoop = sampleVexSwoop(t);
                extraLeanDeg = swoop.pitchDeg();
                if (t >= 0.44f && t <= 0.72f) {
                    float swing = Mth.clamp((t - 0.44f) / 0.28f, 0f, 1f);
                    ent.attackAnim = swing;
                    ent.oAttackAnim = swing;
                    ent.swinging = swing < 1f;
                } else {
                    ent.attackAnim = 0f;
                    ent.oAttackAnim = 0f;
                    ent.swinging = false;
                }
            }
            case WITCH -> {
                // 原版 WitchModel 继承 VillagerModel（抱臂模型，不读 attackAnim）：
                // WitchRenderer 在 !mainHandItem.isEmpty() 时置 holdingItem=true（招牌翘鼻），
                // CrossedArmsItemLayer 会把主手里的瞬间伤害喷溅药水画在抱臂胸前！
                // 0..releaseSeconds：胸前捧着伤害喷溅药水、翘鼻后仰蓄势→前倾甩出；
                // releaseSeconds+：药水脱手主手变空，同时 3D 旋转喷溅药水飞向守方！
                origMainHand = ent.getMainHandItem();
                changedMainHand = true;
                float rel = style.releaseSeconds();
                if (t < rel) {
                    ent.setItemInHand(InteractionHand.MAIN_HAND, borrowedSplashHarming());
                    // 推进 tickCount 让原版女巫翘鼻微颤
                    float animTicks = origTick + t * 20.0f;
                    int wholeTick = (int) animTicks;
                    ent.tickCount = wholeTick;
                    renderPartial = animTicks - wholeTick;
                    if (t < rel * 0.62f) {
                        float k = t / (rel * 0.62f);
                        extraLeanDeg = -8.0f * (k * k * (3f - 2f * k));
                    } else {
                        float k = (t - rel * 0.62f) / Math.max(0.05f, rel * 0.38f);
                        extraLeanDeg = Mth.lerp(k * k, -8.0f, 16.0f);
                    }
                } else {
                    ent.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    if (t < rel + 0.22f) {
                        float k = (t - rel) / 0.22f;
                        extraLeanDeg = 16.0f * (1f - k) * (1f - k);
                    }
                }
                ent.attackAnim = 0f;
                ent.oAttackAnim = 0f;
                ent.swinging = false;
            }
            case WARDEN -> {
                if (ent instanceof Warden warden) {
                    savedAnimations = applyAnimationStates(warden.sonicBoomAnimationState,
                            warden.sonicBoomAnimationState, warden.roarAnimationState,
                            warden.sniffAnimationState, warden.emergeAnimationState,
                            warden.diggingAnimationState, warden.attackAnimationState);
                    // 连续驱动 WardenAnimation.WARDEN_SONIC_BOOM（3.0s 完整张胸蓄力 + 抬头声波吼）
                    float animTicks = Mth.clamp(t * 20.0f, 0f, 59.5f);
                    int wholeTick = (int) animTicks;
                    ent.tickCount = wholeTick;
                    renderPartial = animTicks - wholeTick;
                }
                ent.attackAnim = 0f;
                ent.oAttackAnim = 0f;
                ent.swinging = false;
            }
            case TRIDENT -> {
                float rel = style.releaseSeconds();
                ItemStack spear = ent.getMainHandItem();
                if (!(spear.getItem() instanceof TridentItem) && ent.getOffhandItem().getItem() instanceof TridentItem) {
                    spear = ent.getOffhandItem();
                    origOffHand = spear;
                    changedOffHand = true;
                    ent.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
                }
                if (ent instanceof Mob mob) {
                    origAgg = mob.isAggressive();
                    changedAgg = true;
                    // DrownedModel 检查 mainHand.is(Items.TRIDENT) && isAggressive → 切 THROW_SPEAR 高举过头顶
                    mob.setAggressive(t < rel + 0.22f);
                }
                if (t < rel) {
                    if (changedOffHand || !(ent.getMainHandItem().getItem() instanceof TridentItem)) {
                        origMainHand = ent.getMainHandItem();
                        changedMainHand = true;
                        ent.setItemInHand(InteractionHand.MAIN_HAND,
                                spear.getItem() instanceof TridentItem ? spear : borrowedTrident());
                    }
                    // 驱动 Items.TRIDENT 的 throwing=1 属性，使三叉戟翻转成举戟投掷姿态
                    ItemStack tri = ent.getMainHandItem();
                    savedItemUse = applyClientItemUse(ent, InteractionHand.MAIN_HAND, tri, Math.round(t * 20.0f));
                    float k = Mth.clamp(t / Math.max(0.05f, rel), 0f, 1f);
                    extraLeanDeg = -7.0f * k * k * (3f - 2f * k);
                    ent.attackAnim = 0f;
                    ent.oAttackAnim = 0f;
                    ent.swinging = false;
                } else {
                    // 投出瞬间三叉戟脱手飞出（手里临时清空，避免“手里一把天上飞一把”的穿帮）
                    origMainHand = ent.getMainHandItem();
                    changedMainHand = true;
                    ent.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    savedItemUse = applyClientItemUse(ent, InteractionHand.MAIN_HAND, ItemStack.EMPTY, 0);
                    if (t <= rel + 0.30f) {
                        float swing = Mth.clamp((t - rel) / 0.30f, 0f, 1f);
                        ent.attackAnim = swing;
                        ent.oAttackAnim = swing;
                        ent.swinging = swing < 1f;
                        extraLeanDeg = 14f * (float) Math.sin(swing * Math.PI);
                    } else {
                        ent.attackAnim = 0f;
                        ent.oAttackAnim = 0f;
                        ent.swinging = false;
                    }
                }
            }
            case FIREBALL -> {
                // 烈焰人：原版 setCharged(true) 触发全身燃火 + 加速推进 tickCount 让 12 根烈焰棒高速旋转！
                float rel = style.releaseSeconds();
                if (ent instanceof Blaze blaze) {
                    origBlaze = blaze.isOnFire();
                    changedBlaze = true;
                    setBlazeCharged(blaze, t < rel + 0.24f);
                }
                float animTicks = origTick + t * 48.0f;
                int wholeTick = (int) animTicks;
                ent.tickCount = wholeTick;
                renderPartial = animTicks - wholeTick;
                if (t >= rel - 0.12f && t <= rel + 0.20f) {
                    float k = Mth.clamp((t - (rel - 0.12f)) / 0.32f, 0f, 1f);
                    extraLeanDeg = 9f * (float) Math.sin(k * Math.PI);
                }
                ent.attackAnim = 0f;
                ent.oAttackAnim = 0f;
                ent.swinging = false;
            }
            case WITHER_SKULL -> {
                // 凋灵：驱动 tickCount 让原版肋骨/尾部动态摆动，并在发射瞬间三头前探
                float rel = style.releaseSeconds();
                float animTicks = origTick + t * 28.0f;
                int wholeTick = (int) animTicks;
                ent.tickCount = wholeTick;
                renderPartial = animTicks - wholeTick;
                if (t >= rel - 0.12f && t <= rel + 0.22f) {
                    float k = Mth.clamp((t - (rel - 0.12f)) / 0.34f, 0f, 1f);
                    extraLeanDeg = 10f * (float) Math.sin(k * Math.PI);
                }
                ent.attackAnim = 0f;
                ent.oAttackAnim = 0f;
                ent.swinging = false;
            }
            case GHAST_FIREBALL -> {
                // 恶魂：原版 setCharging(true) 切换红眼张嘴贴图 + 推进 tickCount 驱动 9 条触手摆动
                float rel = style.releaseSeconds();
                if (ent instanceof Ghast ghast) {
                    origGhast = ghast.isCharging();
                    changedGhast = true;
                    ghast.setCharging(t < rel + 0.18f);
                }
                float animTicks = origTick + t * 26.0f;
                int wholeTick = (int) animTicks;
                ent.tickCount = wholeTick;
                renderPartial = animTicks - wholeTick;
                if (t < rel) {
                    float k = Mth.clamp(t / Math.max(0.05f, rel), 0f, 1f);
                    extraLeanDeg = -5f * k;
                } else if (t < rel + 0.20f) {
                    float kick = 1f - (t - rel) / 0.20f;
                    extraLeanDeg = -9f * kick;
                }
                ent.attackAnim = 0f;
                ent.oAttackAnim = 0f;
                ent.swinging = false;
            }
            case SHULKER -> {
                // 潜影贝：原版 currentPeekAmount 驱动外壳旋转打开探头 → 发射潜影弹 → 平稳合壳！
                float rel = style.releaseSeconds();
                float peek;
                if (t < 0.42f) {
                    float k = t / 0.42f;
                    peek = k * k * (3f - 2f * k);
                } else if (t < 0.80f) {
                    peek = 1.0f;
                } else {
                    float k = Mth.clamp((t - 0.80f) / 0.40f, 0f, 1f);
                    peek = 1.0f - (k * k * (3f - 2f * k));
                }
                if (ent instanceof Shulker shulker) {
                    savedShulker = applyShulkerPeek(shulker, peek);
                }
                float animTicks = origTick + t * 24.0f;
                int wholeTick = (int) animTicks;
                ent.tickCount = wholeTick;
                renderPartial = animTicks - wholeTick;
                if (t >= rel && t < rel + 0.16f) {
                    float kick = 1f - (t - rel) / 0.16f;
                    extraLeanDeg = -5f * kick;
                }
                ent.attackAnim = 0f;
                ent.oAttackAnim = 0f;
                ent.swinging = false;
            }
            case GUARDIAN -> {
                // 守卫者 / 远古守卫者：复用原版摆尾和尖刺插值，蓄力时外伸，发射后回落。
                float hit = style.hitSeconds();
                if (ent instanceof Guardian guardian) {
                    float spikes;
                    if (t < hit) {
                        float k = Mth.clamp(t / Math.max(0.05f, hit), 0f, 1f);
                        spikes = Mth.lerp(k, 0.20f, 0.95f); // 原版 spikes=1 外伸，=0 缩进
                    } else {
                        float k = Mth.clamp((t - hit) / 0.24f, 0f, 1f);
                        spikes = Mth.lerp(k, 0.95f, 0.05f);
                    }
                    savedGuardian = applyGuardianAnim(guardian, t * 14.0f, spikes);
                }
                float animTicks = origTick + t * 24.0f;
                int wholeTick = (int) animTicks;
                ent.tickCount = wholeTick;
                renderPartial = animTicks - wholeTick;
                ent.attackAnim = 0f;
                ent.oAttackAnim = 0f;
                ent.swinging = false;
            }
            case ENDER_DRAGON_BREATH -> {
                // 末影龙龙息：原版 flapTime 驱动振翅 + 龙嘴张大吐息！
                float rel = style.releaseSeconds();
                if (ent instanceof EnderDragon dragon) {
                    savedDragon = new SavedDragonFlap(dragon.flapTime, dragon.oFlapTime);
                    // jaw.xRot = (sin(flap * 2π) + 1) * 0.2F → flap=0.25 时嘴张最大
                    float flapPhase = 0.25f + (t - rel) * 0.85f;
                    dragon.flapTime = flapPhase;
                    dragon.oFlapTime = flapPhase;
                }
                if (t >= rel - 0.12f && t <= rel + 0.34f) {
                    float k = Mth.clamp((t - (rel - 0.12f)) / 0.46f, 0f, 1f);
                    extraLeanDeg = 10f * (float) Math.sin(k * Math.PI);
                }
                ent.attackAnim = 0f;
                ent.oAttackAnim = 0f;
                ent.swinging = false;
            }
            case EVOKER -> {
                // 唤魔者：原版 SPELLCASTING 高举双臂 + 推进 tickCount 让双臂高频抖动施法！
                if (ent instanceof Evoker evoker) {
                    // 1.21.1 IllagerSpell.FANGS 的协议标志为 2；只改渲染标志，不改 currentSpell。
                    savedSpell = applySpellPose(evoker, (byte) (t < style.hitSeconds() + 0.12f ? 2 : 0));
                }
                float animTicks = origTick + t * 26.0f;
                int wholeTick = (int) animTicks;
                ent.tickCount = wholeTick;
                renderPartial = animTicks - wholeTick;
                ent.attackAnim = 0f;
                ent.oAttackAnim = 0f;
                ent.swinging = false;
            }
            case WIND_CHARGE -> {
                // 旋风人：完整播放原版 BreezeAnimation.SHOOT（1.125s = 22.5 tick），在 0.80s 前倾甩头瞬间发射风弹
                if (ent instanceof Breeze breeze) {
                    savedAnimations = applyAnimationStates(breeze.shoot, breeze.shoot,
                            breeze.idle, breeze.slide, breeze.slideBack, breeze.longJump, breeze.inhale);
                    float animTicks = Mth.clamp(t * 20.0f, 0f, 22.5f);
                    int wholeTick = (int) animTicks;
                    ent.tickCount = wholeTick;
                    renderPartial = animTicks - wholeTick;
                }
                ent.attackAnim = 0f;
                ent.oAttackAnim = 0f;
                ent.swinging = false;
            }
            case SNOWBALL, LLAMA_SPIT -> {
                float rel = style.releaseSeconds();
                if (t < rel) {
                    float k = Mth.clamp(t / Math.max(0.05f, rel), 0f, 1f);
                    extraLeanDeg = -7f * (k * k * (3f - 2f * k));
                } else if (t < rel + 0.24f) {
                    float k = (t - rel) / 0.24f;
                    extraLeanDeg = 13f * (float) Math.sin((1f - k) * Math.PI * 0.5f);
                }
                ent.attackAnim = 0f;
                ent.oAttackAnim = 0f;
                ent.swinging = false;
            }
            case RANGED_GENERIC -> {
                ent.attackAnim = 0f;
                ent.oAttackAnim = 0f;
                ent.swinging = false;
                float rel = style.releaseSeconds();
                if (ent instanceof Mob mob) {
                    origAgg = mob.isAggressive();
                    changedAgg = true;
                    mob.setAggressive(t < rel + 0.18f);
                }
                // 第三方模组远程怪若确实持弓/非空物品，驱动使用动作并配合蓄力与后坐力
                ItemStack main = ent.getMainHandItem();
                if (t < rel && main.getItem() instanceof BowItem) {
                    float drawK = Mth.clamp(t / Math.max(0.05f, rel), 0f, 1f);
                    savedItemUse = applyClientItemUse(ent, InteractionHand.MAIN_HAND, main, Math.round(drawK * 20f));
                }
                if (t < rel) {
                    float k = Mth.clamp(t / Math.max(0.05f, rel), 0f, 1f);
                    extraLeanDeg = -5f * k;
                } else if (t <= rel + 0.22f) {
                    float k = Mth.clamp((t - rel) / 0.22f, 0f, 1f);
                    ent.attackAnim = k;
                    ent.oAttackAnim = k;
                    ent.swinging = k < 1f;
                    extraLeanDeg = 9f * (float) Math.sin(k * Math.PI);
                } else {
                    ent.attackAnim = 0f;
                    ent.oAttackAnim = 0f;
                    ent.swinging = false;
                }
            }
        }

        return new PoseSnapshot(
                ent, origAtk, origOAtk, origSwinging, origSwingTime, origTick,
                changedAgg, origAgg, savedItemUse,
                changedCrossbow, origCrossbow,
                changedVex, origVex,
                changedGhast, origGhast,
                changedBlaze, origBlaze,
                savedSpell, savedAnimations,
                changedMainHand, origMainHand,
                changedOffHand, origOffHand,
                savedShulker, savedGuardian, savedDragon,
                renderPartial, extraLeanDeg);
    }

    // ------------------------------------------------------------------ 渲染期共享借用物品

    private static ItemStack makeCrossbowVariant(ItemStack orig, boolean loaded) {
        if (orig == null || orig.isEmpty()) return ItemStack.EMPTY;
        // Tag-recognised custom crossbows retain their actual model/components as well.
        ItemStack copy = orig.copy();
        copy.set(DataComponents.CHARGED_PROJECTILES,
                loaded ? ChargedProjectiles.of(new ItemStack(Items.ARROW)) : ChargedProjectiles.EMPTY);
        return copy;
    }

    private static ItemStack borrowedTrident() {
        if (borrowedTrident == null || borrowedTrident.isEmpty()) {
            borrowedTrident = new ItemStack(Items.TRIDENT);
        }
        return borrowedTrident;
    }

    private static ItemStack borrowedSplashHarming() {
        if (borrowedSplashHarming == null || borrowedSplashHarming.isEmpty()) {
            borrowedSplashHarming = PotionContents.createItemStack(Items.SPLASH_POTION, Potions.HARMING);
        }
        return borrowedSplashHarming;
    }

    // ------------------------------------------------------------------ 逐帧还原

    /** 渲染完毕后 还原实体全部原版状态，绝不污染世界实体。 */
    public static void restorePose(@Nullable PoseSnapshot snap) {
        if (snap == null) {
            return;
        }
        LivingEntity ent = snap.entity;
        ent.attackAnim = snap.origAttackAnim;
        ent.oAttackAnim = snap.origOAttackAnim;
        ent.swinging = snap.origSwinging;
        ent.swingTime = snap.origSwingTime;
        ent.tickCount = snap.origTickCount;
        // 先还原使用物品状态，再归还手部物品，避免 onSyncedDataUpdated 残留引用借用物品
        restoreClientItemUse(ent, snap.savedItemUse);
        if (snap.changedMainHandItem) {
            ent.setItemInHand(InteractionHand.MAIN_HAND, snap.origMainHandItem);
        }
        if (snap.changedOffHandItem) {
            ent.setItemInHand(InteractionHand.OFF_HAND, snap.origOffHandItem);
        }
        if (snap.changedAggressive && ent instanceof Mob mob) {
            mob.setAggressive(snap.origAggressive);
        }
        if (snap.changedCrossbowCharge && ent instanceof CrossbowAttackMob cb) {
            cb.setChargingCrossbow(snap.origCrossbowCharge);
        }
        if (snap.changedVexCharge && ent instanceof Vex vex) {
            vex.setIsCharging(snap.origVexCharge);
        }
        if (snap.changedGhastCharge && ent instanceof Ghast ghast) {
            ghast.setCharging(snap.origGhastCharge);
        }
        if (snap.changedBlazeCharge && ent instanceof Blaze blaze) {
            setBlazeCharged(blaze, snap.origBlazeCharge);
        }
        if (snap.savedSpell != null && spellAccessor != null && ent instanceof SpellcasterIllager) {
            ent.getEntityData().set(spellAccessor, snap.savedSpell);
        }
        if (snap.frozenHands) { ent.setItemInHand(InteractionHand.MAIN_HAND, snap.frozenOriginalMain); ent.setItemInHand(InteractionHand.OFF_HAND, snap.frozenOriginalOff); }
        restoreAnimationStates(snap.savedAnimations);
        if (snap.savedShulkerPeek != null && ent instanceof Shulker shulker) {
            restoreShulkerPeek(shulker, snap.savedShulkerPeek);
        }
        if (snap.savedGuardianAnim != null && ent instanceof Guardian guardian) {
            restoreGuardianAnim(guardian, snap.savedGuardianAnim);
        }
        if (snap.savedDragonFlap != null && ent instanceof EnderDragon dragon) {
            dragon.flapTime = snap.savedDragonFlap.flap;
            dragon.oFlapTime = snap.savedDragonFlap.oFlap;
        }
    }
}
