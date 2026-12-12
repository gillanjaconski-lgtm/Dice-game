package com.besson.dice_game.combat;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingHealEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import com.besson.dice_game.DiceGameMod;

/**
 * 半血类攻击力加成（护齿 +4 / 肾上腺素 +8 / 吸血鬼 ×1.3）的<b>事件接线</b>。
 *
 * <p>属性本身的幂等重算在 {@link HalfHpAttribute#refresh}；本类只负责「什么时候算一次」。</p>
 *
 * <h2>为什么是独立类，而不是并进 {@code NunPassiveEvents}</h2>
 *
 * <p>两个候选方案：</p>
 *
 * <table border="1">
 *   <caption>方案对比</caption>
 *   <tr><th>方案</th><th>做法</th><th>取舍</th></tr>
 *   <tr><td>A（<b>本实装</b>）</td><td>新建 {@code HalfHpEvents}</td>
 *       <td>事件清单不同（本类多一个 {@code ServerTickEvent} 的到期兜底）、
 *           触发语义不同（修女是「满血 ⇄ 不满血」两点，本类是「跨 50% 线」一点）、
 *           维护者不同（修女 = 角色被动，本类 = 筹码 + 角色被动混合）。
 *           合并会把两套不相干的状态机塞进一个类，且要让修女那套跟着改名，
 *           改动面大于收益。</td></tr>
 *   <tr><td>B</td><td>并进 {@code NunPassiveEvents} 并改名 {@code RolePassiveEvents}</td>
 *       <td>少一个订阅类，但要把 {@code NunPassiveAttribute}/{@code NunPassiveEvents}
 *           两个类与全部 {@code @link} 引用一起改名，且两类的事件集合并不相同。
 *           「监听器越多注册开销越大」不成立 —— {@code @EventBusSubscriber} 的注册是
 *           一次性静态扫描，与监听器数量无关，热路径开销只跟<b>事件被派发时</b>的
 *           监听器个数有关，而这两类各自处理的都是同一个事件类型（本来就会各扫一遍）。</td></tr>
 * </table>
 *
 * <p>所以选 A。两个类各管一件事，互不干扰，将来任何一方要改都不会波及另一方。</p>
 *
 * <h2>事件清单</h2>
 *
 * <table border="1">
 *   <caption>事件 → 状态变化</caption>
 *   <tr><th>事件</th><th>为什么需要</th></tr>
 *   <tr><td>{@link LivingDamageEvent.Post}</td>
 *       <td><b>用户指定的时机①</b>：受伤后血量可能跌破 50%。{@code Post} 里血量已经扣完
 *           （{@code Pre} 还是旧血量），且 {@code LivingEntity#actuallyHurt} 在
 *           {@code setHealth} 之后才 {@code CommonHooks.onLivingDamagePost}。</td></tr>
 *   <tr><td>{@link LivingHealEvent}</td>
 *       <td><b>用户指定的时机②</b>：回血后血量可能回到 ≥ 50%。{@code LivingEntity#heal()}
 *           在改血量<b>之前</b>触发本事件，所以读到的是治疗前的血量 —— 必须推到
 *           tick 末尾再算（{@code server.execute}），与 {@code NunPassiveEvents} 同款。</td></tr>
 *   <tr><td>{@link PlayerEvent.PlayerLoggedInEvent}</td>
 *       <td>修饰符写在 NBT 里，「半血存档 → 满血读档」会残留；登录立刻纠正。</td></tr>
 *   <tr><td>{@link PlayerEvent.PlayerRespawnEvent}</td><td>重生：血量重置为满血。</td></tr>
 *   <tr><td>{@link PlayerEvent.PlayerChangedDimensionEvent}</td>
 *       <td>换维度时玩家实体被重建，修饰符要重挂。</td></tr>
 *   <tr><td>{@link ServerTickEvent.Post}</td>
 *       <td><b>「视为半血」静默到期的兜底</b>：{@code CombatConditions#forceBelowHalf}
 *           只写一个 NBT 到期时刻，<b>到期时没有任何事件</b>。玩家满血挂机时若不检查，
 *           护齿/肾上腺素/吸血鬼会一直挂到下一次受伤。空闲时只有一次 {@code long} 比较。</td></tr>
 * </table>
 *
 * <h2>本类不碰的东西</h2>
 *
 * <ul>
 *   <li><b>不取消、不修改</b>任何事件 —— 纯观察者；</li>
 *   <li><b>不碰 {@code ArenaFreeze}</b>（用户约束）；</li>
 *   <li><b>不碰护齿的「受到伤害 -1」</b>：那是 {@code S4C_DEFEND} 的 {@code ctx.addFlat(-1)}，
 *       属防御效果，仍在 {@code ChipAbilities} 原样保留。</li>
 * </ul>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class HalfHpEvents {

    /**
     * 上次已知的「是否半血（含视为半血）」状态：UUID → 状态。
     *
     * <p>每一下 {@code LivingDamageEvent.Post} 都无条件 {@code refresh} 会反复摘/挂三条属性
     * modifier（还每次写进 NBT）。半血判定只在「跨越 50% 线」或「视为半血到期/开启」时才变，
     * 所以这里缓存上次结果，状态没翻转就跳过重算。装备变化由 {@code ChipEngine#onLoadoutChanged}
     * 另行调用 {@link HalfHpAttribute#refresh}，不依赖本缓存。</p>
     */
    private static final Map<UUID, Boolean> LAST_BELOW_HALF = new HashMap<>();

    private HalfHpEvents() {
    }

    /** 只有「是否半血」翻转时才真正重算属性修饰符。 */
    private static void refreshIfChanged(ServerPlayer player) {
        boolean below = CombatConditions.belowHalfHpOrForced(player);
        Boolean prev = LAST_BELOW_HALF.get(player.getUUID());
        if (prev != null && prev == below) {
            return;   // 状态没变：跳过反复摘挂 modifier
        }
        LAST_BELOW_HALF.put(player.getUUID(), below);
        HalfHpAttribute.refresh(player);
    }

    /** 无条件下重算并同步缓存（登录 / 重生 / 换维度这类必须纠正的场景）。 */
    private static void refreshAndCache(ServerPlayer player) {
        LAST_BELOW_HALF.put(player.getUUID(), CombatConditions.belowHalfHpOrForced(player));
        HalfHpAttribute.refresh(player);
    }

    /** 把「状态翻转检测 + 重算」推到当前 tick 结束后（回血事件里血量还没改）。 */
    private static void deferRefreshIfChanged(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            refreshIfChanged(player);
            return;
        }
        server.execute(() -> refreshIfChanged(player));
    }

    /**
     * 受伤后 → 血量可能跌破 50% → 重算。
     *
     * <p>用 {@code Post} 不用 {@code Pre}：{@code Pre} 阶段血量还没扣，
     * {@link CombatConditions#belowHalfHp} 读到的仍是旧值，加成一辈子挂不上。</p>
     */
    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            refreshIfChanged(sp);
        }
    }

    /**
     * 治疗后 → 血量可能回到 ≥ 50% → 重算。
     *
     * <p>推到 tick 末尾：{@code LivingEntity#heal()} 在改血量<b>之前</b>触发本事件，
     * 直接在这里算会读到「治疗前」的血量，该摘的 +4 摘不掉。</p>
     *
     * <p>决斗中被 {@code ArenaFreeze#onHeal} / {@code DuelHealGate} 拦掉的回血走不到这里，
     * 无需特殊处理（那种情况下血量本来就没变）。</p>
     */
    @SubscribeEvent
    public static void onHealed(LivingHealEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            deferRefreshIfChanged(sp);
        }
    }

    /** 登录 → 立刻重算（纠正 NBT 里可能过期的修饰符）。 */
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            refreshAndCache(sp);
        }
    }

    /** 重生 → 血量重置为满血，立刻重算。 */
    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            refreshAndCache(sp);
        }
    }

    /** 换维度 → 玩家实体被重建，重挂一次。 */
    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            refreshAndCache(sp);
        }
    }

    /** 下线 → 清理半血状态缓存与「视为半血」内存到期表，防长跑服残留。 */
    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        LAST_BELOW_HALF.remove(id);
        HalfHpAttribute.removeForcedExpiry(id);
    }

    /** 停服 → 全清静态状态缓存与到期表，防止跨存档残留。 */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        LAST_BELOW_HALF.clear();
        HalfHpAttribute.clearAllTracking();
    }

    /** 「视为半血」到期检查（空闲时零开销，见类注释的事件清单）。 */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server == null) {
            return;
        }
        HalfHpAttribute.tickForcedExpiry(server, server.overworld().getGameTime());
    }
}
