package com.besson.dice_game.client.particle;

import java.util.List;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Holder;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.registries.DeferredHolder;

/**
 * 客户端状态粒子发射器：
 * <ul>
 *   <li>猝死状态（{@code modification}）：在实体周围生成环绕旋转的 {@code sudden_death} 雪糕粒子；</li>
 *   <li>王之力 / 狂暴 / 鼓舞：独立发射对应效果牌物品图标的上浮 {@link BuffIconParticle} 粒子（不再使用竖条或原版药水粒子）；</li>
 *   <li>蓄力完毕 / 固若金汤 / 浑身是劲：在实体周围缓慢生成对应颜色的上浮竖条 {@code buff_bar} 粒子。</li>
 * </ul>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class StatusParticleEmitter {

    private StatusParticleEmitter() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.isPaused()) {
            return;
        }
        long tick = level.getGameTime();
        if ((tick & 3L) != 0L) {
            return; // 每 4 tick 发射一次，视觉清爽不遮挡
        }

        for (Entity entity : level.entitiesForRendering()) {
            if (!(entity instanceof LivingEntity living) || !living.isAlive() || living.isInvisible()) {
                continue;
            }
            if (mc.player != null && living.distanceToSqr(mc.player) > 48.0 * 48.0) {
                continue;
            }

            // 1. 猝死状态（modification）：每 8 tick 生成一枚环绕目标水平旋转的雪糕粒子
            if (living.hasEffect(DiceGameMod.MODIFICATION) && (tick & 7L) == 0L) {
                double startAngle = (tick * 0.25) + level.random.nextDouble() * Math.PI * 2.0;
                double radius = living.getBbWidth() * 0.65 + 0.15;
                double yOffset = 0.35 + level.random.nextDouble() * Math.max(0.55, living.getBbHeight() * 0.65);
                SuddenDeathParticle orbit = SuddenDeathParticle.createOrbit(level, living, startAngle, radius, yOffset);
                if (orbit != null) {
                    mc.particleEngine.add(orbit);
                }
            }

            // 2. 王之力 / 狂暴 / 鼓舞：按 12 tick 错峰发射对应效果牌图标上浮粒子（同时持有时并存轮流浮现）
            long slot = tick % 12L;
            if (hasAnySlot(living, DiceGameMod.KINGS_SLOTS) && slot == 0L) {
                spawnBuffIcon(mc, level, living, BuffIconParticle.SPRITE_KINGS_POWER);
            }
            if (hasAnySlot(living, DiceGameMod.RAGE_SLOTS) && slot == 4L) {
                spawnBuffIcon(mc, level, living, BuffIconParticle.SPRITE_RAGE);
            }
            if (hasAnySlot(living, DiceGameMod.INSPIRE_SLOTS) && slot == 8L) {
                spawnBuffIcon(mc, level, living, BuffIconParticle.SPRITE_INSPIRE);
            }

            // 3. 其余增益状态：强化/蓄力完毕(亮红橙)、固若金汤/岿然不动(冰蓝)、浑身是劲(暖橙)保留上浮竖条
            int buffColor = pickBuffBarColor(living);
            if (buffColor >= 0) {
                float r = ((buffColor >> 16) & 0xFF) / 255.0F;
                float g = ((buffColor >> 8) & 0xFF) / 255.0F;
                float b = (buffColor & 0xFF) / 255.0F;
                double rad = living.getBbWidth() * 0.6 + 0.12;
                double ang = level.random.nextDouble() * Math.PI * 2.0;
                double px = living.getX() + Math.cos(ang) * rad;
                double py = living.getY() + 0.2 + level.random.nextDouble() * Math.max(0.6, living.getBbHeight() * 0.7);
                double pz = living.getZ() + Math.sin(ang) * rad;
                level.addParticle(DiceGameMod.BUFF_BAR_PARTICLE.get(), px, py, pz, r, g, b);
            }
        }
    }

    private static void spawnBuffIcon(Minecraft mc, ClientLevel level, LivingEntity living, String spritePath) {
        double rad = living.getBbWidth() * 0.6 + 0.14;
        double ang = level.random.nextDouble() * Math.PI * 2.0;
        double px = living.getX() + Math.cos(ang) * rad;
        double py = living.getY() + 0.25 + level.random.nextDouble() * Math.max(0.55, living.getBbHeight() * 0.65);
        double pz = living.getZ() + Math.sin(ang) * rad;
        BuffIconParticle particle = BuffIconParticle.create(level, px, py, pz, spritePath);
        if (particle != null) {
            mc.particleEngine.add(particle);
        }
    }

    private static int pickBuffBarColor(LivingEntity living) {
        if (living.hasEffect(DiceGameMod.CHARGE_READY)) {
            return 0xFF7043; // 强化/蓄力完毕：橙红
        }
        if (living.hasEffect(DiceGameMod.IMMOVABLE)) {
            return 0x7EC8FF; // 固若金汤/岿然不动：冰蓝
        }
        if (hasAnySlot(living, DiceGameMod.VIGOR_SLOTS)) {
            return 0xFF9F43; // 浑身是劲：暖橙
        }
        return -1;
    }

    private static boolean hasAnySlot(LivingEntity living,
                                      List<DeferredHolder<MobEffect, MobEffect>> slots) {
        for (Holder<MobEffect> holder : slots) {
            if (living.hasEffect(holder)) {
                return true;
            }
        }
        return false;
    }
}
