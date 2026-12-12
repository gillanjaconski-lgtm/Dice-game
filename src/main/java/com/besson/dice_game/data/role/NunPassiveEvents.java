package com.besson.dice_game.data.role;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingEvent;
import net.neoforged.neoforge.event.entity.living.LivingHealEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

import com.besson.dice_game.DiceGameMod;

/**
 * 修女被动（{@code 生命为满时 ATTACK_DAMAGE +4}）的事件接线。
 *
 * <p>属性本身的幂等重算在 {@link NunPassiveAttribute#refresh}；本类只负责「什么时候算一次」。
 * 状态机与「为什么不需要 tick 兜底」的完整论证见 {@link NunPassiveAttribute} 的类注释。</p>
 *
 * <h2>为什么零轮询（2026-11-17 用户裁定）</h2>
 *
 * <p>用户原话：「重登时立刻监测一次呢，是不是更省？60tick 兜底会因为下线时满血不触发，
 * 上线时立刻检测一次刷新状态不就好了吗」——判断正确。</p>
 *
 * <p>早先的设计里有一个「每 60 tick 遍历在线玩家」的兜底，理由是「回满可能没有事件」。
 * 但实际核对下来，{@code LivingEntity.heal()} <b>本身就带事件钩子</b>
 * （{@code EventHooks.onLivingHeal} 在改血量之前触发），而 {@code FoodData}
 * 回血走的正是 {@code heal()} —— 所以食物、饱和度、药水、再生、治疗牌
 * 全部会进 {@link LivingHealEvent}。剩下真正绕过事件的只有几处直接
 * {@code setHealth(满血)}，它们在调用点各自补一次 {@code refresh} 即可，
 * 比「每 3 秒把所有在线玩家轮询一遍」便宜得多。</p>
 *
 * <p><b>⚠ 这个方案唯一的维护成本</b>：以后新增任何「直接 {@code setHealth}
 * 把不满血写成满血」的代码，必须同样补一次
 * {@link NunPassiveAttribute#refresh}。目前需要补的只有两处，已在调用点标注：
 * {@code ChipLethalGuard#afterTotemUse}（不死图腾回满，已改用 {@code heal()} 走事件，
 * 末尾仍补一次兜底）与 {@code ArenaStats#release}（离场时直接 {@code setHealth} 写回血量）。
 * 「钳到上限以下」和「设 0」不属于此类，不需要补。</p>
 *
 * <h2>事件清单</h2>
 *
 * <table border="1">
 *   <caption>事件 → 状态变化</caption>
 *   <tr><th>事件</th><th>为什么需要</th></tr>
 *   <tr><td>{@link LivingDamageEvent.Post}</td>
 *       <td>满血 → 不满血。{@code Post} 里血量已经扣完，读到的是新状态（{@code Pre} 还是旧血量）。</td></tr>
 *   <tr><td>{@link LivingHealEvent}</td>
 *       <td>不满血 → 回满（食物、药水、治疗牌、自然恢复都经由 {@code heal()}）。</td></tr>
 *   <tr><td>{@link PlayerEvent.PlayerLoggedInEvent}</td>
 *       <td><b>用户指出的关键</b>：下线时是满血则不会有任何事件，
 *           上线时立刻重算一次就能把 NBT 里可能过期的修饰符纠正回来。</td></tr>
 *   <tr><td>{@link PlayerEvent.PlayerRespawnEvent}</td>
 *       <td>重生：血量重置为满血，重算一次。</td></tr>
 *   <tr><td>{@link PlayerEvent.PlayerChangedDimensionEvent}</td>
 *       <td>换维度时玩家实体被重建，与 {@code LayerMechanics} 对筹码的处理一致。</td></tr>
 * </table>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class NunPassiveEvents {

    private NunPassiveEvents() {
    }

    /**
     * 受伤后 → 血量可能不再是满血 → 重算。
     *
     * <p>用 {@code Post} 而不是 {@code Pre}：{@code Pre} 阶段血量还没扣，
     * 那时 {@link NunSkillAdapter#isFullHp} 仍会读到满血，+4 摘不掉。</p>
     *
     * <p>本方法不取消、不修改伤害，只读血量。</p>
     */
    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            NunPassiveAttribute.refresh(sp);
        }
    }

    /**
     * 治疗后 → 可能回满 → 重算。
     *
     * <p>{@code LivingEntity.heal()} 在改血量<b>之前</b>触发本事件，所以这里读到的
     * 还是「治疗前」的血量。不能直接用它判断「是否已经回满」—— 因此推到
     * 当前 tick 结束后再算（{@code server.execute}），那时血量已经是治疗后的值。</p>
     *
     * <p>决斗中被 {@code ArenaFreeze} 拦掉的回血不会走到这里，无需特殊处理。</p>
     */
    @SubscribeEvent
    public static void onHealed(LivingHealEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            deferRefresh(sp);
        }
    }

    /**
     * 登录 → <b>立刻</b>重算。
     *
     * <p>用户 2026-11-17 指定的关键时机：修饰符写在 NBT 里，
     * 「满血存档 → 不满血读档」会残留 +4；登录时立刻算一次就把它纠正掉。
     * 这是替代 60 tick 轮询的那一步，所以<b>不延迟</b>。</p>
     */
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            NunPassiveAttribute.refresh(sp);
            NunSkillAdapter.syncActiveFlagOnLogin(sp);
        }
    }

    /** 重生 → 血量重置为满血，立刻重算。 */
    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            NunPassiveAttribute.refresh(sp);
        }
    }

    /** 换维度 → 玩家实体被重建，重挂一次。 */
    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            NunPassiveAttribute.refresh(sp);
        }
    }

    // ------------------------------------------------------------------
    // 主动：60s 敌对生物（含被激怒中立生物）不再锁定修女
    //   参考原版/机械动力纸板套健壮设计（全独立使用 NeoForge 标准事件，零第三方依赖）：
    //   1. LivingVisibilityEvent 降可见度为 0，阻断视距/感官发现；
    //   2. LivingChangeTargetEvent 拦截 Mob 的 MOB_TARGET / BEHAVIOR_TARGET 锁定（不影响 PvP）；
    //   3. EntityTickEvent.Pre 空闲零开销短路，有活跃修女时每 16t 清理 Mob 的残余仇恨/怒气/Brain 记忆；
    //   4. LivingDeathEvent (LOWEST) / Logout / ServerStopping 清理状态。
    // ------------------------------------------------------------------

    @SubscribeEvent
    public static void onVisibility(LivingEvent.LivingVisibilityEvent event) {
        if (!NunSkillAdapter.hasAnyActiveUntarget()) {
            return;
        }
        if (NunSkillAdapter.isUntargetable(event.getEntity())) {
            event.modifyVisibility(0.0D);
        }
    }

    @SubscribeEvent
    public static void onChangeTarget(LivingChangeTargetEvent event) {
        if (!NunSkillAdapter.hasAnyActiveUntarget()) {
            return;
        }
        if (!(event.getEntity() instanceof Mob)) {
            return;   // 只拦截生物仇恨，绝不影响玩家 PvP
        }
        LivingEntity next = event.getNewAboutToBeSetTarget();
        if (next != null && NunSkillAdapter.isUntargetable(next)) {
            event.setNewAboutToBeSetTarget(null);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onEntityTick(EntityTickEvent.Pre event) {
        if (!NunSkillAdapter.hasAnyActiveUntarget()) {
            return;   // 空闲零开销
        }
        if (!(event.getEntity() instanceof Mob mob) || mob.level().isClientSide()) {
            return;
        }
        if ((mob.tickCount & 15) != 0) {
            return;   // 每 16 tick 复核一次，覆盖反击怒气与 Brain 攻击记忆
        }
        NunSkillAdapter.clearMobAggroIfTargeting(mob, null);
    }

    /** 玩家死亡（LOWEST 避开不死图腾取消死亡）：清空修女主动隐匿状态并同步客户端黄圆。 */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (event.isCanceled()) {
            return;
        }
        if (event.getEntity() instanceof ServerPlayer sp) {
            NunSkillAdapter.clearActiveState(sp);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            NunSkillAdapter.onPlayerLogout(sp.getUUID());
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        NunSkillAdapter.clearAllActiveMemory();
    }

    /** 把重算推到当前 tick 结束后（用于「事件里读到的血量还不是最终值」的场合）。 */
    private static void deferRefresh(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            NunPassiveAttribute.refresh(player);
            return;
        }
        server.execute(() -> NunPassiveAttribute.refresh(player));
    }
}
