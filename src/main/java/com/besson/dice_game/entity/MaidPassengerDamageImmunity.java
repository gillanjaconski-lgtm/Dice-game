package com.besson.dice_game.entity;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.compat.touhoulittlemaid.TouhouLittleMaidCompat;

import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;

/**
 * ★ 2026-11-19 摩托后座「女仆乘客全伤害免疫」。
 *
 * <p><b>用户设定</b>：女仆乘坐在 {@link YouthMountEntity} 上时免疫全部伤害（后座保护）。</p>
 *
 * <h2>判定</h2>
 * <ul>
 *   <li>受伤实体是<b>车万女仆</b>（走 {@link TouhouLittleMaidCompat#isMaid(Entity)} 软联动判定，零硬依赖）；</li>
 *   <li>该女仆<b>正骑在</b> {@link YouthMountEntity} 上（{@code getVehicle() instanceof YouthMountEntity}），
 *       且不是摩托 owner；</li>
 *   <li>不依赖 {@code getPassengers().indexOf(hurt) != 0}：主驾下车后女仆会前移为 index 0，
 *       按实体身份判定可确保 5s 保留期与主驾重新上车期间女仆无敌持续生效。</li>
 * </ul>
 * 满足则 {@code setCanceled(true)} 彻底免疫（含星斗伤害/摔落/爆炸等所有来源）。
 *
 * <h2>为什么用 {@link LivingIncomingDamageEvent} + setCanceled</h2>
 * <p>「免疫全部伤害」= 彻底不让伤害进入结算，比 {@code setNewDamage(0)} 更干净（后者仍走后续
 * 伤害流程）。与 {@code ArenaFreeze#onIncomingDamage} 的拦截口径一致。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class MaidPassengerDamageImmunity {

    private MaidPassengerDamageImmunity() {
    }

    @SubscribeEvent
    public static void onIncomingDamage(LivingIncomingDamageEvent event) {
        Entity hurt = event.getEntity();
        if (!(hurt.getVehicle() instanceof YouthMountEntity mount) || mount.isRemoved()) {
            return;
        }
        // 按女仆实体身份判断乘车无敌（不按 passenger index 判断，避免主驾下车后女仆前移至 index 0 导致无敌失效）。
        if (!TouhouLittleMaidCompat.isMaid(hurt) || mount.isOwner(hurt)) {
            return;
        }
        event.setCanceled(true);
    }
}
