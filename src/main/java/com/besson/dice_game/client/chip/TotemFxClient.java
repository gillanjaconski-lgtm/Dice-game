package com.besson.dice_game.client.chip;

import com.besson.dice_game.net.TotemFxPayload;

import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;

/**
 * 图腾演出客户端：完全照抄原版 `ClientPacketListener#handleEntityEvent` 的 case 35，
 * 只是「飘出来的物品」由服务端给的 {@link TotemFxPayload#stack()} 决定。
 *
 * <p>粒子对所有附近玩家播；浮动物品动画只对当事人自己播（与原版一致）。</p>
 *
 * <p>注册在 `net/ModPayloads#registerChipTools`：`registrar.playToClient(TotemFxPayload.TYPE, ...)`。</p>
 */
public final class TotemFxClient {

    private TotemFxClient() {
    }

    public static void apply(TotemFxPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return;
        }
        Entity entity = mc.level.getEntity(payload.entityId());
        if (entity == null) {
            return;
        }
        // ① 绿色图腾粒子（30 tick 跟随发射器），与原版 case 35 同一句
        mc.particleEngine.createTrackingEmitter(entity, ParticleTypes.TOTEM_OF_UNDYING, 30);
        // ② 音效（客户端本地播，服务端不需要再播一次）
        mc.level.playLocalSound(entity.getX(), entity.getY(), entity.getZ(),
                SoundEvents.TOTEM_USE, entity.getSoundSource(), 1.0F, 1.0F, false);
        // ③ 浮动物品动画：只给自己播（空栈防护避免中断或异常渲染）
        if (mc.player != null && mc.player.getId() == payload.entityId() && !payload.stack().isEmpty()) {
            mc.gameRenderer.displayItemActivation(payload.stack());
        }
    }
}
