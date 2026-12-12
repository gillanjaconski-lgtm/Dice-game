package com.besson.dice_game.mobeffect;

import java.util.List;

import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.gossip.GossipType;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.affix.WuxingRules;
import com.besson.dice_game.card.CardItem;
import net.minecraft.server.level.ServerPlayer;

/**
 * 效果牌 buff 的补充逻辑（属性加成本身挂在 {@code DiceGameMod} 注册处）。
 *
 * <ul>
 *   <li>狂暴：受到的伤害额外 +1 点 —— 原版属性里没有「受伤加成」，只能在事件里加。</li>
 *   <li>标记：有层数时受伤固定 +1（层数只影响持续时间与筹码效果），红光与掉层由 {@link Marks} 负责。</li>
 *   <li>是他干的（buff）：铁傀儡索敌时优先锁定带这个 buff 的目标；被铁傀儡打到一次就清除。</li>
 *   <li>是他干的（卡牌）：持有这张牌的玩家与村民交易时，声望按最低算。</li>
 * </ul>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class BuffHandlers {

    /** 「是他干的」单次施加的负面传闻点数：原版 MAJOR_NEGATIVE 每点 -25，40 点即 -1000。 */
    public static final int FRAMED_GOSSIP = 40;

    /** 铁傀儡被「罪证指认」吸引的索敌半径（格）——与该效果牌的选择范围一致，统一 64 米。 */
    private static final double GOLEM_AGGRO_RANGE = 64.0;

    private BuffHandlers() {
    }

    /**
     * 狂暴：受伤 +1；标记：**有层数就固定受伤 +1**（与层数无关，层数只影响持续时间与筹码效果）；
     * 「是他干的」被铁傀儡打中后清除。
     */
    @SubscribeEvent
    public static void onIncomingDamage(LivingIncomingDamageEvent event) {
        if (event.getEntity().level().isClientSide()) {
            return;
        }
        if (event.getAmount() <= 0.0F) {
            return;
        }
        var damageType = event.getSource().typeHolder();
        if (damageType.is(DamageTypes.GENERIC_KILL) || damageType.is(DamageTypes.FELL_OUT_OF_WORLD)) {
            return;
        }
        if (event.getEntity() instanceof net.minecraft.world.entity.player.Player p) {
            int rage = BuffStacks.count(p, BuffStacks.KEY_RAGE);
            if (rage > 0) {
                event.setAmount(event.getAmount() + rage);   // 每份 +1，可叠加（§66）
            }
        }
        int markLayers = Marks.layers(event.getEntity());
        if (markLayers > 0) {
            event.setAmount(event.getAmount() + 1.0f);
            // 五行·火：对带标记目标造成全伤害时，按目标标记层数额外叠加 floor(markLayers * 0.5/0.6/1.0)
            if (event.getSource() != null
                    && event.getSource().getEntity() instanceof ServerPlayer attacker) {
                double fireRatio = WuxingRules.fireExtraMarkRatio(attacker);
                if (fireRatio > 0.0D) {
                    int extra = (int) Math.floor(markLayers * fireRatio);
                    if (extra > 0) {
                        event.setAmount(event.getAmount() + extra);
                    }
                }
            }
        }
        if (event.getEntity().hasEffect(DiceGameMod.FRAMED)
                && event.getSource().getEntity() instanceof IronGolem) {
            event.getEntity().removeEffect(DiceGameMod.FRAMED);
        }
    }

    /**
     * 是他干的：铁傀儡「索敌」时优先找带这个 buff 的目标。
     *
     * <p>挂 {@link LivingChangeTargetEvent} 而不是自己扫：原版铁傀儡每 10 tick 由
     * {@code NearestAttackableTargetGoal} 重新挑一次目标，挑完必然走这个事件，
     * 在这里改写等价于「索敌逻辑本身就把 buff 目标当第一仇恨」，且不会覆盖
     * 玩家手动 / 其他模组设置的仇恨以外的行为（事件只在目标实际变化时触发）。</p>
     */
    @SubscribeEvent
    public static void onGolemRetarget(LivingChangeTargetEvent event) {
        if (!(event.getEntity() instanceof IronGolem golem) || !golem.isAlive()) {
            return;
        }
        LivingEntity framed = nearestFramed(golem, GOLEM_AGGRO_RANGE);
        if (framed != null && event.getNewAboutToBeSetTarget() != framed) {
            event.setNewAboutToBeSetTarget(framed);
        }
    }

    /**
     * 标记：时间窗走完时拦截。
     *
     * <p>NeoForge 的 {@code MobEffectEvent.Expired} 是「即将过期、尚未移除」的可取消事件，
     * 取消后效果会留在实体身上。这里只取消事件，真正的「掉一层 + 重开时间窗」延时到
     * tick 末尾做（{@code MinecraftServer#execute}），避免在 {@code tickEffects} 的迭代里改表。</p>
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onMarkExpired(MobEffectEvent.Expired event) {
        if (event.isCanceled()) {
            return;
        }
        MobEffectInstance inst = event.getEffectInstance();
        if (inst == null || !(inst.getEffect().value() instanceof MobEffect mark)
                || !isMark(mark)) {
            return;
        }
        LivingEntity entity = event.getEntity();
        if (Marks.interceptExpiry(entity)) {
            event.setCanceled(true);
        }
    }

    /** 玩家死亡：叠加的修饰符与显示一起清掉，避免复活后残留加成 */
    @SubscribeEvent
    public static void onPlayerDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            BuffStacks.clearAll(player);
        }
    }

    /** 标记被别的途径移除（死亡、牛奶、净化等）时同步清掉红光。 */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onMarkRemoved(MobEffectEvent.Remove event) {
        if (event.isCanceled()) {
            return;
        }
        MobEffectInstance inst = event.getEffectInstance();
        if (inst != null && isMark(inst.getEffect().value())) {
            Marks.untrack(event.getEntity());
        }
    }

    /** 带标记的目标死亡时清掉红光与追踪条目（死亡路径不一定走 Remove 事件）。 */
    @SubscribeEvent
    public static void onMarkedDeath(LivingDeathEvent event) {
        if (event.getEntity().hasEffect(DiceGameMod.MARK) || Marks.isTracked(event.getEntity())) {
            Marks.untrack(event.getEntity());
        }
        // 企划 165 行：击杀村民的玩家立刻获得一张「是他干的」
        if (event.getEntity() instanceof Villager
                && event.getSource().getEntity() instanceof net.minecraft.server.level.ServerPlayer killer) {
            com.besson.dice_game.card.EffectCards.giveCard(killer, DiceGameMod.CARDS_KEY_FRAMED);
        }
    }

    /** 实体离场（区块卸载 / 换维 / 移除 / 下线）：清理过期 TRACK 条目并摘红光，防长跑服内存泄漏。 */
    @SubscribeEvent
    public static void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
        if (event.getLevel() == null || event.getLevel().isClientSide()) {
            return;
        }
        if (event.getEntity() instanceof LivingEntity living && Marks.isTracked(living)) {
            Marks.untrack(living);
        }
    }

    /** 实体重新进入世界（换维 / 区块重载）且仍带标记：补回红光追踪。 */
    @SubscribeEvent
    public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (event.getLevel() == null || event.getLevel().isClientSide()) {
            return;
        }
        if (event.getEntity() instanceof LivingEntity living && Marks.layers(living) > 0) {
            Marks.track(living);
        }
    }

    /** 停服：清空 Marks 红光追踪表，防止跨存档残留。 */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        Marks.reset();
    }

    private static boolean isMark(MobEffect effect) {
        return effect == DiceGameMod.MARK.get();
    }

    /** 半径内最近的、带「是他干的」buff 的生物（玩家优先；没有玩家时取最近的生物）。 */
    private static LivingEntity nearestFramed(IronGolem golem, double range) {
        List<LivingEntity> found = golem.level().getEntitiesOfClass(LivingEntity.class,
                golem.getBoundingBox().inflate(range),
                e -> e.isAlive() && e != golem && e.hasEffect(DiceGameMod.FRAMED));
        LivingEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (LivingEntity candidate : found) {
            // 玩家优先：同距离下选玩家；玩家之间/生物之间按距离
            boolean candidatePlayer = candidate instanceof Player;
            boolean bestPlayer = best instanceof Player;
            double dist = golem.distanceToSqr(candidate);
            if (best == null || (candidatePlayer && !bestPlayer) || (candidatePlayer == bestPlayer && dist < bestDist)) {
                best = candidate;
                bestDist = dist;
            }
        }
        return best;
    }

    /** 是他干的（卡牌）：持有这张牌的玩家，与村民交互时把该村民对自己的声望压到最低。 */
    @SubscribeEvent
    public static void onInteract(PlayerInteractEvent.EntityInteract event) {
        Player player = event.getEntity();
        if (player.level().isClientSide()) {
            return;
        }
        if (!(event.getTarget() instanceof Villager villager)) {
            return;
        }
        if (!holdsFramedCard(player)) {
            return;
        }
        villager.getGossips().add(player.getUUID(), GossipType.MAJOR_NEGATIVE, FRAMED_GOSSIP);
    }

    /** 背包里有没有「是他干的」这张效果牌。 */
    private static boolean holdsFramedCard(Player player) {
        for (ItemStack stack : player.getInventory().items) {
            if (isFramed(stack)) {
                return true;
            }
        }
        return isFramed(player.getOffhandItem());
    }

    private static boolean isFramed(ItemStack stack) {
        return stack.getItem() instanceof CardItem card && card.def().isBuiltin("framed");
    }

    /** 供别处查询：某个实体是否正在被「是他干的」追踪。 */
    public static boolean isFramed(Entity entity) {
        return entity instanceof LivingEntity living && living.hasEffect(DiceGameMod.FRAMED);
    }
}
