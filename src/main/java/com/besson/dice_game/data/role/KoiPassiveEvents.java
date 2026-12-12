package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.data.RoleSeals;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.TickTask;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;

/**
 * role_30 锦鲤 · 死亡清零接线。
 *
 * <h2>文案</h2>
 * <pre>
 * 被动：每次使用「酒」获得 1 层印记「龙鳞」，最高 4 层。<b>死亡后层数归零。</b>
 * </pre>
 *
 * <h2>为什么挂在 {@link LivingDeathEvent} 且用 LOWEST</h2>
 * <ul>
 *   <li>死亡当次清，而不是重生后清：印记存技能卡的 {@code ROLE_SEALS} 组件（跟着卡走），
 *       重生（{@code PlayerEvent.Clone / isWasDeath}）不会重置卡组件，若不在此刻清会跟到重生后；</li>
 *   <li>用 {@link EventPriority#LOWEST} 且先判 {@code event.isCanceled()}：不死图腾
 *       （{@code ChipLethalGuard}，HIGHEST）会取消死亡，取消后不应清零。</li>
 * </ul>
 * <p>这里清「龙鳞」{@link RoleSeals#KEY_KOI}（文案明确死亡清零）；同时顺手清掉旧档残留的
 * 「反击」{@link RoleSeals#KEY_COUNTER} —— ★ 2026-12 起反击已统一走玩家持久化 NBT 的
 * {@code Counters}，技能卡上若还留着这层旧印记就是「隐形反击」，死亡时一并清掉。</p>
 *
 * <p>⚠ <b>不清 {@code Counters}</b>：反击资源现在与酒葫芦同一口径（存在玩家 NBT），
 * 死亡归零的只是锦鲤的临场印记。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class KoiPassiveEvents {

    /** 醉意唯一聚合属性ID；不进入星斗场①②③，不按层创建多个modifier。 */
    public static final ResourceLocation KOI_ATTACK =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "koi_attack");

    private KoiPassiveEvents() {
    }

    /** 装备/层数/登录/重生/换维驱动的幂等对账，无tick监听。 */
    public static void refresh(ServerPlayer player) {
        if (player == null) return;
        var attribute = player.getAttribute(Attributes.ATTACK_DAMAGE);
        if (attribute == null) return;
        double amount = RoleSeals.koiAttackBonus(player);
        var current = attribute.getModifier(KOI_ATTACK);
        if (amount <= 0.0D) {
            attribute.removeModifier(KOI_ATTACK);
            return;
        }
        if (current != null && Double.compare(current.amount(), amount) == 0
                && current.operation() == AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL) return;
        attribute.removeModifier(KOI_ATTACK);
        attribute.addPermanentModifier(new AttributeModifier(KOI_ATTACK, amount,
                AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
    }

    /** 卸卡只移除生效的属性；卡上的醉意层数保持不动。 */
    public static void clear(ServerPlayer player) {
        if (player == null) return;
        var attribute = player.getAttribute(Attributes.ATTACK_DAMAGE);
        if (attribute != null) attribute.removeModifier(KOI_ATTACK);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (event.isCanceled() || !(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (!RoleSeals.isKoi(player)) {
            return;
        }
        // tell总是排队，不用execute的同线程立即执行；待整次死亡回调（含同优先级取消）结束。
        // 这是一次性死亡任务，不安装tick轮询；图腾/取消/恢复生命均保留卡上层数。
        var server = player.getServer();
        if (server == null) return;
        server.tell(new TickTask(server.getTickCount(), () -> {
            if (event.isCanceled() || player.isAlive() || player.getHealth() > 0.0F) return;
            RoleSeals.clear(player, RoleSeals.KEY_KOI);
            RoleSeals.clearLegacyKoiCounter(player);
            com.besson.dice_game.chip.layer.ChipLayerSync.push(player);
            DiceGameMod.LOGGER.info("[技能] 锦鲤 {} 真实死亡：醉意已归零（反击走 Counters）",
                    player.getName().getString());
        }));
    }
}
