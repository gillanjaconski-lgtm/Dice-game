package com.besson.dice_game.affix;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;
import com.besson.dice_game.combat.duel.ArenaPreStartEvent;
import com.besson.dice_game.mobeffect.Bounty;
import com.besson.dice_game.mobeffect.Marks;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

/**
 * 词条生命周期与战斗事件监听：
 * <ul>
 *   <li>登录 / 重生 / 换维度：重建 {@link AffixSnapshot} 并幂等重挂属性修饰符；</li>
 *   <li>登出 / 停服：清理内存缓存；</li>
 *   <li>{@link ArenaPreStartEvent}：进入星斗场时结算「进场施加标记 / 5s 悬赏」词条；</li>
 *   <li>{@link LivingDamageEvent.Pre}：结算筹码百分比减伤与固定减伤（排除 /kill 与虚空）；</li>
 *   <li>{@link LivingDamageEvent.Post}（LOW 优先级）：在基础疗愈扣层之后结算 15s CD 受击加疗愈层数。</li>
 * </ul>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class AffixEvents {

    private AffixEvents() {
    }

    @SubscribeEvent
    public static void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            AffixSnapshot.rebuild(sp);
        }
    }

    @SubscribeEvent
    public static void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            AffixSnapshot.rebuild(sp);
        }
    }

    @SubscribeEvent
    public static void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            AffixSnapshot.rebuild(sp);
        }
    }

    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            AffixSnapshot.clearPlayer(sp.getUUID());
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        AffixSnapshot.clearAll();
    }

    /** 进入星斗场时：结算双方筹码词条中的「进场施加标记」与「进场施加悬赏（5s）」。 */
    @SubscribeEvent
    public static void onArenaPreStart(ArenaPreStartEvent event) {
        ServerPlayer attacker = event.player();
        LivingEntity target = event.target();
        if (attacker != null && target != null && target.isAlive()) {
            applyArenaStartDebuffs(attacker, target);
            if (target instanceof ServerPlayer defender && attacker.isAlive()) {
                applyArenaStartDebuffs(defender, attacker);
            }
        }
    }

    private static void applyArenaStartDebuffs(ServerPlayer source, LivingEntity opponent) {
        int markLayers = AffixSnapshot.arenaStartMarkLayers(source);
        if (markLayers > 0) {
            Marks.add(source, opponent, markLayers);
        }
        int bountyTicks = AffixSnapshot.arenaStartBountyTicks(source);
        if (bountyTicks > 0) {
            int seconds = Math.max(1, bountyTicks / 20);
            Bounty.apply(opponent, seconds);
        }
    }

    /**
     * 五行·木：全类型伤害减免（含 /kill、虚空、无视无敌均生效），
     * 以独立乘区在 {@link EventPriority#HIGHEST} 最先结算，不设硬上限，归零直接置 0。
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onDamagePreWood(LivingDamageEvent.Pre event) {
        if (!(event.getEntity() instanceof ServerPlayer sp)) {
            return;
        }
        float dmg = event.getNewDamage();
        if (dmg <= 0.0F) {
            return;
        }
        double reduction = WuxingRules.woodDamageReduction(sp);
        if (reduction <= 0.0D) {
            return;
        }
        float after = (float) Math.max(0.0D, dmg * (1.0D - Math.min(1.0D, reduction)));
        event.setNewDamage(after);
    }

    /** 受伤前结算筹码词条百分比/固定减伤与五行·水生木方块值抵消（避让 /kill 与虚空）。 */
    @SubscribeEvent
    public static void onDamagePre(LivingDamageEvent.Pre event) {
        if (!(event.getEntity() instanceof ServerPlayer sp)) {
            return;
        }
        DamageSource source = event.getSource();
        if (source != null) {
            var type = source.typeHolder();
            if (type.is(DamageTypes.GENERIC_KILL) || type.is(DamageTypes.FELL_OUT_OF_WORLD)) {
                return;
            }
        }
        float remaining = event.getNewDamage();
        if (remaining <= 0.0F) {
            return;
        }
        double pct = AffixSnapshot.pctDamageReduction(sp);
        int flat = AffixSnapshot.flatDamageReduction(sp);
        if (pct > 0.0D || flat > 0) {
            double after = remaining * (1.0D - pct) - flat;
            remaining = (float) Math.max(0.0D, after);
            event.setNewDamage(remaining);
        }
        // 水生木：优先消耗方块值 1:1 抵消伤害（通过 LayerStore.spend 自动兼容金生水充能代付）
        if (remaining > 0.0F && WuxingRules.hasWaterToWood(sp)) {
            int want = (int) Math.ceil(remaining);
            if (want > 0) {
                int spent = LayerStore.spend(sp, LayerKind.BLOCK, want);
                if (spent > 0) {
                    remaining = Math.max(0.0F, remaining - spent);
                    event.setNewDamage(remaining);
                }
            }
        }
    }

    /**
     * 受伤后结算「受伤时 +1~3 层疗愈（15s 冷却）」。
     *
     * <p>使用 {@link EventPriority#LOW} 排在 {@code LayerMechanics#onHurtPost}（默认 NORMAL）之后，
     * 保证先按受伤前层数触发基础疗愈回血，再加本次词条新获得的疗愈层数。</p>
     */
    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onDamagePost(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer sp) || !sp.isAlive()) {
            return;
        }
        if (event.getNewDamage() <= 0.0F) {
            return;
        }
        int layers = AffixSnapshot.tryTriggerHitHeal(sp);
        if (layers > 0) {
            LayerStore.add(sp, LayerKind.HEAL, layers);
        }
    }
}
