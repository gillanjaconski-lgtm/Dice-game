package com.besson.dice_game.mobeffect;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.core.Holder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.level.GameType;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * 「给飞行」的两个效果处理：紧急救场/天降救兵（{@code divine}，飞行 + 伤害免疫）与方向抉择（{@code flight}，只飞行）。
 *
 * <ol>
 *   <li><b>持久化记账</b>：飞行授予标记与原始能力（{@code granted}, {@code orig_mayfly}, {@code orig_flying},
 *       {@code orig_invul}）统一写入 {@code player.getPersistentData()}，彻底根治下线重登/服务器重启后内存丢失
 *       导致永久飞行或永久无敌的问题；</li>
 *   <li><b>决斗冻结兼容与次 tick 复核</b>：{@code onExpired} 与 {@code onRemoved} 均采用 {@link EventPriority#LOWEST}
 *       并严格尊重 {@code event.isCanceled()}（绝不在 {@code ArenaFreeze} 冻结取消过期时提前收回），
 *       通过 {@link #PENDING_CHECK} + {@link ServerTickEvent.Post} 在 {@code activeEffects} 真正更新后做统一对账，
 *       避开事件当帧 {@code hasEffect} 仍为 {@code true} 的边界坑；</li>
 *   <li><b>重叠/模式/生命周期全路径校准</b>：
 *       <ul>
 *         <li>{@code DIVINE} 与 {@code FLIGHT} 重叠在场时，先结束其中一个不收回飞行（但 {@code DIVINE} 结束立刻收回 {@code invulnerable}），
 *             两者均结束时立即精确还原 {@code mayfly}/{@code flying}/{@code invulnerable} 并 {@code onUpdateAbilities()}；</li>
 *         <li>创造/旁观模式全程受保护（不剥夺原版模式飞行，切入时先清状态与持久化标记再移除效果）；</li>
 *         <li>登录、重生、跨维、非死亡克隆、死亡与每 20 tick 兜底均执行一致性校准。</li>
 *       </ul>
 *   </li>
 * </ol>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class DivineHandler {

    /** 持久化键：是否由本模组授予过飞行能力（存在 player.getPersistentData()）。 */
    private static final String KEY_GRANTED = "dice_game_flight_granted";
    /** 持久化键：授予前的原版 mayfly。 */
    private static final String KEY_ORIG_MAYFLY = "dice_game_flight_orig_mayfly";
    /** 持久化键：授予前的原版 flying。 */
    private static final String KEY_ORIG_FLYING = "dice_game_flight_orig_flying";
    /** 持久化键：授予前的原版 invulnerable。 */
    private static final String KEY_ORIG_INVUL = "dice_game_flight_orig_invul";

    /** 在线且处于飞行授予态的玩家快速索引（与持久化键同步，用于低开销兜底检查）。 */
    private static final Set<UUID> GRANTED = ConcurrentHashMap.newKeySet();

    /**
     * 待在当前 tick 末尾（{@link ServerTickEvent.Post}）统一复核对账的玩家 UUID 集合。
     *
     * <p>参考 {@code FuzeTracker} / {@code CoinBombTracker}：{@code MobEffectEvent.Expired / Remove}
     * 触发当帧效果尚未从 {@code activeEffects} 摘除，延迟至 {@code ServerTickEvent.Post} 后再按真实
     * {@code hasEffect} 对账，可同时覆盖自然到期、喝牛奶、指令移除、重叠到期及决斗冻结续期。</p>
     */
    private static final Set<UUID> PENDING_CHECK = ConcurrentHashMap.newKeySet();

    private DivineHandler() {
    }

    /** 这个效果会不会给玩家飞行能力。 */
    private static boolean isFlightEffect(MobEffectInstance inst) {
        return inst != null && isFlightEffect(inst.getEffect());
    }

    private static boolean isFlightEffect(Holder<MobEffect> holder) {
        if (holder == null) {
            return false;
        }
        MobEffect effect = holder.value();
        return effect == DiceGameMod.DIVINE.get() || effect == DiceGameMod.FLIGHT.get();
    }

    private static boolean isDivine(MobEffectInstance inst) {
        return inst != null && inst.getEffect().value() == DiceGameMod.DIVINE.get();
    }

    private static boolean isFreeFlightMode(ServerPlayer player) {
        return player.isCreative() || player.isSpectator();
    }

    // ------------------------------------------------------------------
    // 持久化状态读写
    // ------------------------------------------------------------------

    private static boolean isGrantedPersistent(ServerPlayer player) {
        return player != null && player.getPersistentData().getBoolean(KEY_GRANTED);
    }

    private static boolean[] readOriginal(ServerPlayer player) {
        if (player == null) {
            return null;
        }
        CompoundTag tag = player.getPersistentData();
        if (!tag.getBoolean(KEY_GRANTED)) {
            return null;
        }
        return new boolean[]{
                tag.getBoolean(KEY_ORIG_MAYFLY),
                tag.getBoolean(KEY_ORIG_FLYING),
                tag.getBoolean(KEY_ORIG_INVUL)
        };
    }

    /** 仅在尚未持久化记录时写入原始能力，防止重叠施加/续时长覆盖初始值。 */
    private static void saveOriginalIfAbsent(ServerPlayer player, boolean mayfly, boolean flying, boolean invul) {
        if (player == null) {
            return;
        }
        CompoundTag tag = player.getPersistentData();
        if (!tag.getBoolean(KEY_GRANTED)) {
            tag.putBoolean(KEY_GRANTED, true);
            tag.putBoolean(KEY_ORIG_MAYFLY, mayfly);
            tag.putBoolean(KEY_ORIG_FLYING, flying);
            tag.putBoolean(KEY_ORIG_INVUL, invul);
        }
        GRANTED.add(player.getUUID());
    }

    private static void clearPersistent(ServerPlayer player) {
        if (player == null) {
            return;
        }
        CompoundTag tag = player.getPersistentData();
        tag.remove(KEY_GRANTED);
        tag.remove(KEY_ORIG_MAYFLY);
        tag.remove(KEY_ORIG_FLYING);
        tag.remove(KEY_ORIG_INVUL);
        GRANTED.remove(player.getUUID());
    }

    private static void copyPersistent(CompoundTag from, CompoundTag to) {
        if (from == null || to == null || !from.getBoolean(KEY_GRANTED)) {
            return;
        }
        to.putBoolean(KEY_GRANTED, true);
        to.putBoolean(KEY_ORIG_MAYFLY, from.getBoolean(KEY_ORIG_MAYFLY));
        to.putBoolean(KEY_ORIG_FLYING, from.getBoolean(KEY_ORIG_FLYING));
        to.putBoolean(KEY_ORIG_INVUL, from.getBoolean(KEY_ORIG_INVUL));
    }

    // ------------------------------------------------------------------
    // 统一状态对账（单一真源）
    // ------------------------------------------------------------------

    /**
     * 按玩家当前真实药水状态（{@code hasEffect(DIVINE)} / {@code hasEffect(FLIGHT)}）与持久化标记
     * 校准飞行与无敌能力。
     */
    private static void reconcile(ServerPlayer player) {
        if (player == null) {
            return;
        }
        // 创造/旁观：原版模式自带飞行与无敌，绝不剥夺；仅清理我方残留标记
        if (isFreeFlightMode(player)) {
            if (isGrantedPersistent(player) || GRANTED.contains(player.getUUID())) {
                clearPersistent(player);
            }
            PENDING_CHECK.remove(player.getUUID());
            return;
        }

        boolean hasDivine = player.hasEffect(DiceGameMod.DIVINE);
        boolean hasFlight = player.hasEffect(DiceGameMod.FLIGHT);
        boolean hasAny = hasDivine || hasFlight;
        boolean persisted = isGrantedPersistent(player);
        boolean tracked = persisted || GRANTED.contains(player.getUUID());

        if (!hasAny && !tracked) {
            return;
        }

        var ab = player.getAbilities();

        if (hasAny) {
            // 仍有效果在身：确保非创造/旁观下能力有效，并维护持久化与内存索引
            if (!persisted) {
                // 兼容历史旧存档或绕过 onAdded 施加的效果：非创造/旁观默认原能力为 false，
                // 避免把已处于飞行中的残留状态错误记录为原始能力。
                saveOriginalIfAbsent(player, false, false, false);
            } else {
                GRANTED.add(player.getUUID());
            }
            boolean[] orig = readOriginal(player);
            boolean origInvul = orig != null && orig[2];

            boolean changed = false;
            if (!ab.mayfly) {
                ab.mayfly = true;
                changed = true;
            }
            boolean wantInvul = hasDivine || origInvul;
            if (ab.invulnerable != wantInvul) {
                // DIVINE 与 FLIGHT 重叠时，DIVINE 先结束会立刻在此收回 invulnerable，同时保留 mayfly
                ab.invulnerable = wantInvul;
                changed = true;
            }
            if (changed) {
                player.onUpdateAbilities();
            }
            return;
        }

        // hasAny == false && tracked == true：两个效果都已结束，立刻强制回收并清标记
        boolean[] orig = readOriginal(player);
        boolean origMayfly = orig != null && orig[0];
        boolean origFlying = orig != null && orig[0] && orig[1];
        boolean origInvul = orig != null && orig[2];

        clearPersistent(player);
        PENDING_CHECK.remove(player.getUUID());

        ab.mayfly = origMayfly;
        ab.flying = origFlying;
        ab.invulnerable = origInvul;
        player.onUpdateAbilities();
    }

    // ------------------------------------------------------------------
    // 获得
    // ------------------------------------------------------------------

    @SubscribeEvent
    public static void onAdded(MobEffectEvent.Added event) {
        MobEffectInstance inst = event.getEffectInstance();
        if (!isFlightEffect(inst)) {
            return;
        }
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        var effect = inst.getEffect();
        // 创造/旁观：本来就能飞，不记录也不改能力，下一 tick 移除该 buff
        if (isFreeFlightMode(player)) {
            clearPersistent(player);
            PENDING_CHECK.remove(player.getUUID());
            if (player.server != null) {
                // A12b：一次性延迟（绝对 tick = 当前 tick + 1），回调不重排，无 TickTask 递归风险
                player.server.tell(new net.minecraft.server.TickTask(
                        player.server.getTickCount() + 1, () -> {
                            if (!player.hasDisconnected() && !player.isRemoved()) {
                                player.removeEffect(effect);
                            }
                        }));
            }
            return;
        }
        PENDING_CHECK.remove(player.getUUID());
        var ab = player.getAbilities();
        // 另一个飞行效果已在场或同效果续时长时，原有能力已持久化记录，这里不覆盖
        saveOriginalIfAbsent(player, ab.mayfly, ab.flying, ab.invulnerable);
        ab.mayfly = true;
        ab.flying = true;
        if (isDivine(inst)) {
            ab.invulnerable = true;
        }
        player.onUpdateAbilities();
    }

    // ------------------------------------------------------------------
    // 切换游戏模式
    // ------------------------------------------------------------------

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onGameModeChange(PlayerEvent.PlayerChangeGameModeEvent event) {
        if (event.isCanceled()) {
            return;
        }
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        GameType mode = event.getNewGameMode();
        if (mode == null) {
            return;
        }
        if (mode == GameType.CREATIVE || mode == GameType.SPECTATOR) {
            // 先清除我方状态与持久化标记，再移除效果，绝不覆盖新模式的原生飞行能力
            clearPersistent(player);
            PENDING_CHECK.remove(player.getUUID());
            if (player.hasEffect(DiceGameMod.DIVINE)) {
                player.removeEffect(DiceGameMod.DIVINE);
            }
            if (player.hasEffect(DiceGameMod.FLIGHT)) {
                player.removeEffect(DiceGameMod.FLIGHT);
            }
            return;
        }
        // 切到生存/冒险：若身上仍有效果（例如生存↔冒险互切），在 tick 末由 reconcile 补回被原版模式重置的能力；
        // 若无效果但有残留标记，也会在 tick 末顺手清干净。
        if (isGrantedPersistent(player) || GRANTED.contains(player.getUUID())
                || player.hasEffect(DiceGameMod.DIVINE) || player.hasEffect(DiceGameMod.FLIGHT)) {
            PENDING_CHECK.add(player.getUUID());
        }
    }

    // ------------------------------------------------------------------
    // 到期 / 移除 / Tick 末复核
    // ------------------------------------------------------------------

    /**
     * 自然到期（LOWEST 且尊重取消）：决斗期间 {@code ArenaFreeze#onEffectExpired} 会 cancel 本事件并续期，
     * 此处必须跳过，绝不提前收回飞行；真正到期时入队等待 {@link ServerTickEvent.Post} 复核。
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onExpired(MobEffectEvent.Expired event) {
        if (event.isCanceled()) {
            return;
        }
        if (isFlightEffect(event.getEffectInstance()) && event.getEntity() instanceof ServerPlayer player) {
            PENDING_CHECK.add(player.getUUID());
        }
    }

    /** 主动移除（喝牛奶 / /effect clear / 脚本移除等）：尊重取消并入队等待 tick 末复核。 */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onRemoved(MobEffectEvent.Remove event) {
        if (event.isCanceled()) {
            return;
        }
        if ((isFlightEffect(event.getEffectInstance()) || isFlightEffect(event.getEffect()))
                && event.getEntity() instanceof ServerPlayer player) {
            PENDING_CHECK.add(player.getUUID());
        }
    }

    /** 当前 tick 末尾复核：此时 {@code activeEffects} 已完成真正移除或续期，执行精确对账。 */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (PENDING_CHECK.isEmpty()) {
            return;
        }
        MinecraftServer server = event.getServer();
        if (server == null) {
            return;
        }
        List<UUID> pending = new ArrayList<>(PENDING_CHECK);
        PENDING_CHECK.clear();
        var playerList = server.getPlayerList();
        for (UUID id : pending) {
            ServerPlayer player = playerList.getPlayer(id);
            if (player != null) {
                reconcile(player);
            } else {
                // 玩家已离线：仅清内存集合，持久化标记保留待下次上线由 onLogin 校准
                GRANTED.remove(id);
            }
        }
    }

    // ------------------------------------------------------------------
    // 死亡 / 克隆 / 重生 / 跨维 / 登录 / 登出 / 停服
    // ------------------------------------------------------------------

    /** 真实死亡（LOWEST 避开不死图腾）：立刻回收能力并清除持久化标记，避免被 Clone 带入新实体。 */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (event.isCanceled()) {
            return;
        }
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        PENDING_CHECK.remove(player.getUUID());
        if (isFreeFlightMode(player)) {
            clearPersistent(player);
            return;
        }
        if (isGrantedPersistent(player) || GRANTED.contains(player.getUUID())) {
            boolean[] orig = readOriginal(player);
            clearPersistent(player);
            var ab = player.getAbilities();
            ab.mayfly = orig != null && orig[0];
            ab.flying = orig != null && orig[0] && orig[1];
            ab.invulnerable = orig != null && orig[2];
            player.onUpdateAbilities();
        }
    }

    /**
     * 实体克隆同步：
     * <ul>
     *   <li>死亡重生克隆：确保新实体不继承旧飞行标记；</li>
     *   <li>非死亡克隆（如末地传送门返回主世界）：将旧实体的飞行持久化标记同步到新实体，防止丢失回收凭据。</li>
     * </ul>
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onClone(PlayerEvent.Clone event) {
        if (!(event.getEntity() instanceof ServerPlayer newPlayer)) {
            return;
        }
        if (event.isWasDeath()) {
            clearPersistent(newPlayer);
            PENDING_CHECK.remove(newPlayer.getUUID());
            return;
        }
        if (event.getOriginal() != null) {
            copyPersistent(event.getOriginal().getPersistentData(), newPlayer.getPersistentData());
            if (isGrantedPersistent(newPlayer)) {
                GRANTED.add(newPlayer.getUUID());
                PENDING_CHECK.add(newPlayer.getUUID());
            }
        }
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            reconcile(player);
        }
    }

    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            reconcile(player);
        }
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            reconcile(player);
        }
    }

    /**
     * 登出处理：
     * <ul>
     *   <li>若此时已无飞行效果但仍有持久化标记（例如同 tick 刚移除未及 tick 末复核就断线），落盘前立即回收并清标记；</li>
     *   <li>若此时仍有 {@code DIVINE}/{@code FLIGHT}，仅清内存集合、<b>保留持久化标记随存档落盘</b>，
     *       待重登（即使历经服务器重启）后由 {@link #onLogin} 接管校准与到期回收。</li>
     * </ul>
     */
    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        PENDING_CHECK.remove(player.getUUID());
        boolean hasAny = player.hasEffect(DiceGameMod.DIVINE) || player.hasEffect(DiceGameMod.FLIGHT);
        if (!hasAny && (isGrantedPersistent(player) || GRANTED.contains(player.getUUID()))) {
            reconcile(player);
        } else {
            // 效果仍在：仅移出内存集合，保留 persistentData 随玩家存档落盘
            GRANTED.remove(player.getUUID());
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        GRANTED.clear();
        PENDING_CHECK.clear();
    }

    // ------------------------------------------------------------------
    // 每 20 tick 兜底校验
    // ------------------------------------------------------------------

    /**
     * 兜底：结合持久化标记与内存集合每 20 tick 校验一次；
     * 若有漏事件路径（外部模组改 NBT、效果被整段清空、重叠后无敌未及时回收等），自动对齐。
     */
    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (player.tickCount % 20 != 0) {
            return;
        }
        if (!GRANTED.contains(player.getUUID())
                && !isGrantedPersistent(player)
                && !player.hasEffect(DiceGameMod.DIVINE)
                && !player.hasEffect(DiceGameMod.FLIGHT)) {
            return;
        }
        reconcile(player);
    }
}
