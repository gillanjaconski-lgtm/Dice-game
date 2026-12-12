package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageTypes;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * role_13 太刀侍卫的伤害/每 tick 接线。
 *
 * <h2>静止窗口受击拦截为什么用 {@link LivingDamageEvent.Pre}</h2>
 *
 * <p>与 {@code ChipLethalGuard#onDamagePre} 同一口径：{@code Pre} 阶段能改最终伤害
 * （{@code setNewDamage(0)} = 抵消），且能拿到 {@code DamageSource}（判「有来源」）。
 * 用 {@code Pre} 而不是 {@code LivingIncomingDamageEvent} 是因为后者更早、拿不到最终伤害值；
 * 而这里只需要「是否有来源 + 伤害是否 &gt; 0」即可，用 {@code Pre} 与参考实现一致。</p>
 *
 * <h2>每 tick</h2>
 *
 * <p>{@link PlayerTickEvent.Post} 驱动静止窗口的软定身与超时转冷却。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class TachiGuardEvents {

    private TachiGuardEvents() {
    }

    /** 静止窗口内的受击：抵消本次伤害 + 触发反击链。 */
    @SubscribeEvent
    public static void onDamagePre(LivingDamageEvent.Pre event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (!TachiGuardSkillAdapter.isTachiGuard(player)) {
            return;
        }
        float incoming = event.getNewDamage();
        if (incoming <= 0.0F) {
            return;
        }
        var src = event.getSource();
        if (src.is(DamageTypeTags.BYPASSES_INVULNERABILITY)
                || src.is(DamageTypes.GENERIC_KILL)
                || src.is(DamageTypes.FELL_OUT_OF_WORLD)) {
            return;
        }
        if (TachiGuardSkillAdapter.onIncomingDamage(player, event.getSource(), incoming)) {
            // 抵消此次伤害。
            event.setNewDamage(0.0F);
        }
    }

    /** 每 tick：静止窗口软定身 + 超时转冷却。 */
    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            TachiGuardSkillAdapter.tick(player);
        }
    }

    /** 下线：强制复位 noPhysics 并移除冲刺状态，防永久穿墙与状态残留。 */
    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            TachiGuardSkillAdapter.cancelDash(player);
        }
    }

    /** 换维：终止冲刺并复位 noPhysics。 */
    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            TachiGuardSkillAdapter.cancelDash(player);
        }
    }

    /** 死亡：终止冲刺并复位 noPhysics。 */
    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            TachiGuardSkillAdapter.cancelDash(player);
        }
    }

    /** 停服：复位在线冲刺玩家物理状态并清空静态冲刺表。 */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        TachiGuardSkillAdapter.onServerStopping(event.getServer());
    }
}
