package com.besson.dice_game.data.role;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingHealEvent;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * role_21 风水师「福泽」的状态中枢（{@link #apply} / {@link #hasFrom} / 溢出转攻击 / 到期清理）。
 *
 * <h2>福泽是什么</h2>
 *
 * <p>文案：「福泽：超出生命上限的治疗量转化为临时攻击力增益。」主动给目标挂 120s「福泽」
 * （{@link DiceGameMod#FUZE}），buff 期间每次<b>溢出治疗</b>（治疗量 &gt; 缺失生命的部分）
 * 都 1:1 累加为目标身上的攻击力（{@link net.minecraft.world.entity.ai.attributes.Attributes#ATTACK_DAMAGE} 的
 * {@code ADD_VALUE} 修饰符 —— 普通近战也吃这份攻击力）。buff 结束→摘掉修饰符 + 清累计。</p>
 *
 * <h2>为什么用内存 Map 记 owner 和累计值</h2>
 *
 * <p>{@code MobEffectInstance} 无法携带自定义字段（UUID），且 {@code AttributeModifier} 不可变
 * （1.21.1 要「remove 旧的 + add 新的」）。所以：</p>
 * <ul>
 *   <li>{@code OWNER: Map&lt;目标 UUID, 施加者 UUID&gt;} —— 谁给谁挂的福泽（潜能判定「福泽目标」用）；</li>
 *   <li>{@code ATK_BONUS: Map&lt;目标 UUID, Double&gt;} —— 该目标当前福泽转了多少攻击力（累加值）；</li>
 * </ul>
 * <p>两者都在 {@link #apply} 时写入、在 buff 到期/移除时清掉。服务器重启后这两个 Map 为空，
 * 会在 {@link #onExpired} / {@link #onRemoved} 的「效果真的没了」分支里顺手清（幂等），不会残留攻击力
 * （修饰符本身也是 transient，重启后玩家重新登录时属性重置、由 {@link #resync} 对账摘掉）。</p>
 *
 * <h2>决斗中治疗被禁的连锁</h2>
 *
 * <p>{@code DuelHealGate} 在决斗中把所有 {@code heal()} 压成 0（{@link LivingHealEvent#setAmount}），
 * 所以决斗里 overflow = 治疗量 - 缺失生命 ≤ 0 → 不涨攻击力。这正是设计意图：
 * <b>福泽攻击力主要在战斗外攒、战斗中用</b>（致敬吉星派对）。本监听<b>不改 amount</b>，只读溢出，
 * 因此与 {@code DuelHealGate} 无需特判顺序 —— 读到 0 就自然不累加。</p>
 *
 * <h2>潜能：福泽目标骰 1/6 → 给施加者发祸/福</h2>
 *
 * <p>见 {@link com.besson.dice_game.card.EffectCards#onDicePoint} —— 骰点者 B 若持有 A 施加的福泽，
 * 则 B 骰 6 → A 得「福」、B 骰 1 → A 得「祸」（A 须装风水师卡并已突破潜能，由调用方判定）。
 * 本类只提供 {@link #ownerOf(UUID)} 查询。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class FuzeTracker {

    /** 「福泽」修饰符的固定 id（同一目标只有一条福泽攻击修饰符，累加时 remove 旧的再加新的）。 */
    public static final ResourceLocation FUZE_ATK_ID =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "fuze_attack");

    /** 目标 UUID → 施加者 UUID（谁给挂的福泽）。 */
    private static final Map<UUID, UUID> OWNER = new HashMap<>();
    /** 目标 UUID → 当前福泽累计转化的攻击力（double，1:1 累加的原始治疗量）。 */
    private static final Map<UUID, Double> ATK_BONUS = new HashMap<>();
    /**
     * 待在当前 tick 末尾（{@link ServerTickEvent.Post}）核对清理的玩家 UUID 集合。
     *
     * <p>不能用 {@code server.execute(...)}：在服务端主线程正常 tick 期间
     * {@code ReentrantBlockableEventLoop#scheduleExecutables()} 为 {@code false}，
     * 会当场同步执行，而此时 {@code MobEffectEvent.Expired / Remove} 尚未把效果从
     * {@code activeEffects} 移除，导致 {@code hasEffect} 恒为 {@code true} 而跳过清理。</p>
     */
    private static final Set<UUID> PENDING_CHECK = new HashSet<>();

    private FuzeTracker() {
    }

    // ------------------------------------------------------------------ 施加

    /**
     * 给目标挂福泽，并记 owner。
     *
     * @param target 目标玩家
     * @param owner  施加者（风水师）
     * @param ticks  持续 tick（60s * 20）
     */
    public static void apply(ServerPlayer target, ServerPlayer owner, int ticks) {
        if (target == null || owner == null) {
            return;
        }
        // 先移除旧的福泽与攻击力修饰符（换施加者 / 续时长都按「后一次覆盖」），
        // 避免重复施加福泽时旧攻击力修饰符残留在属性实例上。
        strip(target.getUUID());
        removeAttackModifier(target);
        PENDING_CHECK.remove(target.getUUID());
        OWNER.put(target.getUUID(), owner.getUUID());
        ATK_BONUS.put(target.getUUID(), 0.0D);
        target.removeEffect(DiceGameMod.FUZE);
        target.addEffect(new MobEffectInstance(DiceGameMod.FUZE,
                Math.max(1, ticks), 0, false, true, true));
        DiceGameMod.LOGGER.info("[风水师] {} 给 {} 施加福泽（{}s）",
                owner.getName().getString(), target.getName().getString(), ticks / 20);
    }

    /** 目标是否有福泽。 */
    public static boolean has(ServerPlayer target) {
        return target != null && target.hasEffect(DiceGameMod.FUZE);
    }

    /**
     * 目标身上福泽的施加者 UUID；没有福泽 / 无记录返回 {@code null}。
     *
     * <p>只返回「当前确实还挂着福泽」的 owner：buff 已没（被牛奶清掉/到期）时视为无，避免潜能误发。</p>
     */
    public static UUID ownerOf(UUID target) {
        if (target == null) {
            return null;
        }
        return OWNER.get(target);
    }

    /** 目标当前福泽累计转了多少攻击力（供调试/日志，不参与判定）。 */
    public static double attackBonusOf(UUID target) {
        Double d = ATK_BONUS.get(target);
        return d == null ? 0.0D : d;
    }

    // ------------------------------------------------------------------ 溢出转攻击

    /**
     * 监听治疗：受害者有福泽 → 把「治疗量 - 缺失生命」的溢出 1:1 加到攻击力修饰符。
     *
     * <p><b>不改 amount</b>（正常回血照常；溢出部分本会浪费，现在转攻击）。
     * 决斗中 {@code DuelHealGate} 已把 amount 压成 0 → overflow ≤ 0 → 不累加，无需特判。</p>
     *
     * <p>优先级：跑在 {@code DuelHealGate} 之后没有意义差别（读不到负溢出），这里用默认优先级即可。</p>
     */
    @SubscribeEvent
    public static void onHeal(LivingHealEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer sp)) {
            return;
        }
        if (!sp.hasEffect(DiceGameMod.FUZE)) {
            return;
        }
        float amount = event.getAmount();
        if (amount <= 0.0F) {
            return;
        }
        float missing = sp.getMaxHealth() - sp.getHealth();
        float overflow = amount - missing;
        if (overflow <= 0.0F) {
            return;
        }
        addAttack(sp, overflow);
    }

    /**
     * 给目标的福泽攻击力累加 {@code delta}（double）。
     *
     * <p>{@code AttributeModifier} 不可变（1.21.1），所以累加 = 「先 remove 旧的 FUZE_ATK，再 add 新的」，
     * 新值 = 旧累计 + delta。</p>
     */
    public static void addAttack(ServerPlayer sp, double delta) {
        if (sp == null || delta <= 0.0D) {
            return;
        }
        AttributeInstance atk = sp.getAttribute(Attributes.ATTACK_DAMAGE);
        if (atk == null) {
            return;
        }
        double total = attackBonusOf(sp.getUUID()) + delta;
        ATK_BONUS.put(sp.getUUID(), total);
        atk.removeModifier(FUZE_ATK_ID);
        atk.addTransientModifier(new AttributeModifier(
                FUZE_ATK_ID, total, AttributeModifier.Operation.ADD_VALUE));
        DiceGameMod.LOGGER.debug("[风水师] {} 福泽溢出 +{} → 累计攻击力 +{}",
                sp.getName().getString(), String.format("%.2f", delta), String.format("%.2f", total));
    }

    // ------------------------------------------------------------------ 到期 / 移除

    /** 福泽到期（时长走完）：登记到 tick 末尾的 ServerTickEvent.Post 复核，避免同步误判 hasEffect。 */
    @SubscribeEvent
    public static void onExpired(MobEffectEvent.Expired event) {
        if (!isFuze(event.getEffectInstance())) {
            return;
        }
        if (event.getEntity() instanceof ServerPlayer sp) {
            PENDING_CHECK.add(sp.getUUID());
        }
    }

    /** 福泽被主动移除（牛奶 / /effect clear / 死亡 / 换维度）：登记到 tick 末尾复核。 */
    @SubscribeEvent
    public static void onRemoved(MobEffectEvent.Remove event) {
        if (!isFuze(event.getEffectInstance())) {
            return;
        }
        if (event.getEntity() instanceof ServerPlayer sp) {
            PENDING_CHECK.add(sp.getUUID());
        }
    }

    /**
     * 当前 tick 末尾统一复核与对账：
     * 1. 处理所有 {@link #PENDING_CHECK} 登记（此时 {@code activeEffects} 已完成实际移除，
     *    若星斗场 {@code ArenaFreeze#onEffectExpired} 取消了过期并续期，{@code hasEffect} 仍为 true 不会误清）；
     * 2. 当 {@link #OWNER} / {@link #ATK_BONUS} 非空时，顺手对在线玩家做 {@code !hasEffect(FUZE)} 对账兜底，
     *    彻底杜绝任何绕过事件的路径残留临时攻击力（无人持有福泽时零开销短路）。
     */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (PENDING_CHECK.isEmpty() && ATK_BONUS.isEmpty() && OWNER.isEmpty()) {
            return;
        }
        MinecraftServer server = event.getServer();
        if (server == null) {
            return;
        }
        var playerList = server.getPlayerList();
        if (!PENDING_CHECK.isEmpty()) {
            List<UUID> pending = new ArrayList<>(PENDING_CHECK);
            PENDING_CHECK.clear();
            for (UUID id : pending) {
                ServerPlayer sp = playerList.getPlayer(id);
                if (sp == null) {
                    strip(id);
                } else {
                    clearIfGone(sp);
                }
            }
        }
        if (!ATK_BONUS.isEmpty() || !OWNER.isEmpty()) {
            Set<UUID> tracked = new HashSet<>(OWNER.keySet());
            tracked.addAll(ATK_BONUS.keySet());
            for (UUID id : tracked) {
                ServerPlayer sp = playerList.getPlayer(id);
                if (sp != null && !sp.hasEffect(DiceGameMod.FUZE)) {
                    clearIfGone(sp);
                }
            }
        }
    }

    /** 效果确实不在了 → 摘 ATTACK_DAMAGE 修饰符 + 清 owner / 累计。星斗场续期（效果还在）时保持。 */
    private static void clearIfGone(ServerPlayer sp) {
        if (sp == null || sp.hasEffect(DiceGameMod.FUZE)) {
            return;   // 被续期 / 被 cancel 掉移除：保持
        }
        boolean hadModifier = removeAttackModifier(sp);
        boolean hadState = OWNER.containsKey(sp.getUUID()) || ATK_BONUS.containsKey(sp.getUUID());
        strip(sp.getUUID());
        if (hadModifier || hadState) {
            DiceGameMod.LOGGER.info("[风水师] {} 的福泽已结束，攻击力修饰符摘除", sp.getName().getString());
        }
    }

    /** 玩家死亡（LOWEST 避开不死图腾）：立即清理记录并摘除修饰符。 */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (event.isCanceled()) {
            return;
        }
        if (event.getEntity() instanceof ServerPlayer sp) {
            PENDING_CHECK.remove(sp.getUUID());
            strip(sp.getUUID());
            removeAttackModifier(sp);
        }
    }

    /** 玩家登出：清理内存状态与瞬态修饰符，防止残留。 */
    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            PENDING_CHECK.remove(sp.getUUID());
            strip(sp.getUUID());
            removeAttackModifier(sp);
        }
    }

    /** 停服：清空所有内存表。 */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        OWNER.clear();
        ATK_BONUS.clear();
        PENDING_CHECK.clear();
    }

    /**
     * 登录 / 重生 / 换维度 / clone：对账 —— 效果不在但修饰符还在（异常退出残留）就摘掉。
     * 效果还在则无需动（修饰符可能因重生丢失，这里按累计值重挂）。
     */
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            resync(sp);
        }
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            resync(sp);
        }
    }

    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            resync(sp);
        }
    }

    private static void resync(ServerPlayer sp) {
        AttributeInstance atk = sp.getAttribute(Attributes.ATTACK_DAMAGE);
        if (atk == null) {
            return;
        }
        if (!sp.hasEffect(DiceGameMod.FUZE)) {
            // 没福泽：清残留
            atk.removeModifier(FUZE_ATK_ID);
            OWNER.remove(sp.getUUID());
            ATK_BONUS.remove(sp.getUUID());
            return;
        }
        // 有福泽：按累计值重挂（重生后 transient 修饰符会丢）
        double total = attackBonusOf(sp.getUUID());
        atk.removeModifier(FUZE_ATK_ID);
        if (total > 0.0D) {
            atk.addTransientModifier(new AttributeModifier(
                    FUZE_ATK_ID, total, AttributeModifier.Operation.ADD_VALUE));
        }
    }

    // ------------------------------------------------------------------ 内部

    /** 摘掉玩家身上的福泽攻击修饰符（返回此前是否存在）。 */
    private static boolean removeAttackModifier(ServerPlayer sp) {
        if (sp == null) {
            return false;
        }
        AttributeInstance atk = sp.getAttribute(Attributes.ATTACK_DAMAGE);
        if (atk == null || atk.getModifier(FUZE_ATK_ID) == null) {
            return false;
        }
        atk.removeModifier(FUZE_ATK_ID);
        return true;
    }

    /** 清 owner/累计记录（不碰 MobEffect 本身）。 */
    private static void strip(UUID target) {
        if (target == null) {
            return;
        }
        OWNER.remove(target);
        ATK_BONUS.remove(target);
    }

    /**
     * 这条效果实例是不是「福泽」。
     *
     * <p>{@code getEffect().value()} 取 {@code MobEffect} 本体，与 {@code DiceGameMod.FUZE.get()}
     * 比较；不能拿 {@code DeferredHolder} 直接比（那是 {@code Holder}）。</p>
     */
    private static boolean isFuze(MobEffectInstance inst) {
        return inst != null && inst.getEffect().value() == DiceGameMod.FUZE.get();
    }
}
