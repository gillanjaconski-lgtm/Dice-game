package com.besson.dice_game.combat;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.world.entity.LivingEntity;

/**
 * 激流旋转外观的反射 helper（§163）。
 *
 * <p>为什么要反射：原版 {@code LivingEntity#setLivingEntityFlag(int, boolean)} 是
 * {@code protected}，{@code autoSpinAttackTicks} 也是 {@code protected} 字段。
 * 客户端判断「是否在旋转」读的是**同步实体数据** {@code DATA_LIVING_ENTITY_FLAGS & 4}
 * （{@code LivingEntity.java:2888-2890}），所以服务端只要把标志置上，客户端就会画旋转；
 * 但服务端 {@code checkAutoSpinAttack} 在 {@code autoSpinAttackTicks <= 0} 时会**自动把标志清掉**
 * （{@code LivingEntity.java:2874}），因此每 tick 都要把计时重新顶上去。</p>
 *
 * <p>选择反射而不是 mixin / AccessTransformer：只用到 2 个成员，且这两个成员从 1.13 至今没改过签名，
 * 反射失败也只是「没有旋转特效」，不会崩。</p>
 */
public final class SpinHelper {

    private static Method setFlag;
    private static Field spinTicks;
    private static boolean resolved;

    private SpinHelper() {
    }

    private static void resolve() {
        if (resolved) {
            return;
        }
        resolved = true;
        try {
            setFlag = LivingEntity.class.getDeclaredMethod("setLivingEntityFlag", int.class, boolean.class);
            setFlag.setAccessible(true);
        } catch (Throwable t) {
            setFlag = null;
            DiceGameMod.LOGGER.warn("[枪匠] 找不到 setLivingEntityFlag，激流旋转外观不可用");
        }
        try {
            spinTicks = LivingEntity.class.getDeclaredField("autoSpinAttackTicks");
            spinTicks.setAccessible(true);
        } catch (Throwable t) {
            spinTicks = null;
            DiceGameMod.LOGGER.warn("[枪匠] 找不到 autoSpinAttackTicks，激流旋转外观不可用");
        }
    }

    /**
     * 打开 / 关闭激流旋转（标志位同步给客户端，计时只在服务端用）。
     *
     * @param entity 目标实体
     * @param on     true = 进入旋转，false = 退出
     */
    public static void setSpinning(LivingEntity entity, boolean on) {
        resolve();
        if (entity == null) {
            return;
        }
        try {
            if (setFlag != null) {
                setFlag.invoke(entity, 4, on);
            }
        } catch (Throwable ignored) {
            // 外观失败不影响逻辑
        }
        try {
            if (spinTicks != null) {
                // 服务端在计时 <= 0 时会自己把标志清掉，所以这里顶一个够大的值
                spinTicks.setInt(entity, on ? 20 : 0);
            }
        } catch (Throwable ignored) {
            // 同上
        }
    }

    /** 每 tick 顶一次计时，避免被 {@code checkAutoSpinAttack} 清掉。 */
    public static void keepSpinning(LivingEntity entity) {
        resolve();
        if (entity == null || spinTicks == null) {
            return;
        }
        try {
            spinTicks.setInt(entity, 20);
        } catch (Throwable ignored) {
            // 忽略
        }
    }
}
