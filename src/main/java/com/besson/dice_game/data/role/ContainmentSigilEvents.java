package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.data.RoleSeals;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;

/**
 * role_29 收容生物 · 印记死亡清零接线。
 *
 * <h2>文案</h2>
 * <pre>
 * 印记：该角色专属，持有时星斗场中作为攻方时第一轮骰点必为6，之后层数-1。
 * （潜能源头：骰点为1时获得一层印记，上限1。开启主动技能时立刻获得一层印记。）
 * </pre>
 *
 * <p>用户口径（{@code RoleSeals.KEY_CONTAIN} 注释）：上限 1、<b>死亡清零</b>。</p>
 *
 * <h2>为什么挂在 {@link LivingDeathEvent} 且用 LOWEST</h2>
 * <ul>
 *   <li>印记存技能卡的 {@code ROLE_SEALS} 组件（跟着卡走），死亡当次清，而不是重生后清；</li>
 *   <li>用 {@link EventPriority#LOWEST} 且先判 {@code event.isCanceled()}：不死图腾等
 *       取消死亡的监听（HIGHEST）会取消死亡，取消后不应清零（与 {@link KoiPassiveEvents} 同款）。</li>
 * </ul>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class ContainmentSigilEvents {

    private ContainmentSigilEvents() {
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (event.isCanceled() || !(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (!ContainmentPassiveEvents.isContainment(player)) {
            return;
        }
        if (RoleSeals.get(player, RoleSeals.KEY_CONTAIN) <= 0) {
            return;
        }
        RoleSeals.clear(player, RoleSeals.KEY_CONTAIN);
        com.besson.dice_game.chip.layer.ChipLayerSync.push(player);
        DiceGameMod.LOGGER.info("[技能] 收容生物 {} 死亡：印记已归零",
                player.getName().getString());
    }
}
