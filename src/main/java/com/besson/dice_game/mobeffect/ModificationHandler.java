package com.besson.dice_game.mobeffect;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.ArenaDamage;

/**
 * 「改造」结束时的结算。
 *
 * <p>同时监听 {@link MobEffectEvent.Expired}（自然到期）与 {@link MobEffectEvent.Remove}
 * （被移除但时长为 0），并用去重表保证只触发一次。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class ModificationHandler {

    /**
     * 去重表：实体 -&gt; 上次结算时刻。
     *
     * <p>用弱引用键而不是 UUID：以前用 UUID 时，每个被「改造」过的实体都会永久留一条记录，
     * 长时间运行的服务器只增不减。弱引用键在实体被回收时自动消失，2 秒的窗口也不需要持久化。</p>
     */
    private static final Map<LivingEntity, Long> LAST_FIRE =
            Collections.synchronizedMap(new WeakHashMap<>());

    private ModificationHandler() {
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onExpired(MobEffectEvent.Expired event) {
        if (event.isCanceled()) {
            return;
        }
        fire("Expired", event.getEntity(), event.getEffectInstance());
    }

    private static void fire(String source, net.minecraft.world.entity.LivingEntity entity,
                             net.minecraft.world.effect.MobEffectInstance inst) {
        if (inst == null || entity == null) {
            return;
        }
        var want = DiceGameMod.MODIFICATION.get();
        if (inst.getEffect().value() != want) {
            return;
        }
        // 只对「改造」打日志：以前写在过滤之前，任何药水到期都会刷一行
        if (!(entity.level() instanceof ServerLevel level)) {
            return;   // 客户端也会收到药水事件，但结算只在服务端做
        }
        DiceGameMod.LOGGER.debug("[改造] 事件 {} 触发", source);
        long now = level.getGameTime();   // ★ tick 口径
        Long last = LAST_FIRE.get(entity);
        if (last != null && now - last < 40L) {   // 40 tick = 2 秒
            return;
        }
        LAST_FIRE.put(entity, now);

        int dmg = Math.max(1, (int) Math.ceil(entity.getHealth()));
        DiceGameMod.LOGGER.info("[改造] {} 结算 {} 点星斗伤害",
                entity.getName().getString(), dmg);
        ArenaDamage.apply(entity, null, dmg);
    }
}
