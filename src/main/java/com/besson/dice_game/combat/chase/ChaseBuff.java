package com.besson.dice_game.combat.chase;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.duel.ArenaEndEvent;
import com.besson.dice_game.combat.duel.ArenaStartEvent;
import com.besson.dice_game.data.RoleState;
import com.besson.dice_game.util.GameClock;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * 小狐狸主动技能的「自身获得目标攻击/护甲 50%」临时加成（§160）。
 *
 * <p>用户 m16348-Q2/Q3：施加瞬间<b>快照</b>目标的面板攻击与护甲，挂 90 秒；
 * 目标此后变强、死亡、退出都不影响我方加成，只有计时结束（或角色被换掉）才消失。</p>
 *
 * <p>实现走「玩家持久 NBT + 固定 id 属性修正器 + {@code nextDue} 门闩」：
 * 不挂 MobEffect（会占 buff 栏、且死亡清除），也不每 tick 遍历。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class ChaseBuff {

    private static final String KEY = "dice_game_chase_buff";
    private static final ResourceLocation ATK_ID =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "chase_attack");
    private static final ResourceLocation DEF_ID =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "chase_armor");

    /** 到期 gameTime；-1 = 没有 */
    private static final Map<UUID, Long> DUE = new HashMap<>();
    private static long nextDue = Long.MAX_VALUE;

    private ChaseBuff() {
    }

    /**
     * 施加加成：快照目标当前的攻击/护甲。
     *
     * <p>普通 50%；若 {@code owner} 已突破潜能（{@link RoleState#potential}），取 100%。
     * （用户裁定：role_22 小狐狸潜能突破后追击加成 50% → 100%。）</p>
     *
     * @param owner   获得加成的人（小狐狸本人）
     * @param target  被施加追击的人（提供数值）
     * @param seconds 持续时间（秒）
     */
    public static void apply(ServerPlayer owner, LivingEntity target, int seconds) {
        double atk = target.getAttributeValue(Attributes.ATTACK_DAMAGE);
        double armor = target.getAttributeValue(Attributes.ARMOR);
        double mult = (owner != null && RoleState.potential(owner)) ? 1.0D : 0.5D;
        applyRaw(owner, atk * mult, armor * mult, seconds);
    }

    /** 直接给数值（调试/其它来源用）。 */
    public static void applyRaw(ServerPlayer owner, double bonusAtk, double bonusArmor, int seconds) {
        remove(owner);
        AttributeInstance atkAttr = owner.getAttribute(Attributes.ATTACK_DAMAGE);
        AttributeInstance defAttr = owner.getAttribute(Attributes.ARMOR);
        if (atkAttr != null && bonusAtk > 0.0D) {
            atkAttr.addTransientModifier(new AttributeModifier(ATK_ID, bonusAtk,
                    AttributeModifier.Operation.ADD_VALUE));
        }
        if (defAttr != null && bonusArmor > 0.0D) {
            defAttr.addTransientModifier(new AttributeModifier(DEF_ID, bonusArmor,
                    AttributeModifier.Operation.ADD_VALUE));
        }
        long now = GameClock.now();
        long due = now + Math.max(1, seconds) * 20L;
        DUE.put(owner.getUUID(), due);
        nextDue = Math.min(nextDue, due);
        owner.getPersistentData().putLong(KEY, due);
    }

    /** 摘掉加成。 */
    public static void remove(ServerPlayer owner) {
        AttributeInstance atkAttr = owner.getAttribute(Attributes.ATTACK_DAMAGE);
        if (atkAttr != null) {
            atkAttr.removeModifier(ATK_ID);
        }
        AttributeInstance defAttr = owner.getAttribute(Attributes.ARMOR);
        if (defAttr != null) {
            defAttr.removeModifier(DEF_ID);
        }
        DUE.remove(owner.getUUID());
        owner.getPersistentData().remove(KEY);
    }

    public static boolean active(ServerPlayer owner) {
        Long due = DUE.get(owner.getUUID());
        return due != null && due > GameClock.now();
    }

    /** 追击加成的剩余 tick（0 = 没有/已过期）。供技能环黄圆读取。 */
    public static int remainingTicks(ServerPlayer owner) {
        Long due = DUE.get(owner.getUUID());
        if (due == null) {
            return 0;
        }
        return (int) Math.max(0L, due - GameClock.now());
    }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post event) {
        if (DUE.isEmpty()) {
            return;
        }
        long now = GameClock.now();
        if (now < nextDue) {
            return;
        }
        long next = Long.MAX_VALUE;
        var it = DUE.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            if (e.getValue() <= now) {
                it.remove();
                ServerPlayer p = event.getServer().getPlayerList().getPlayer(e.getKey());
                if (p != null) {
                    remove(p);
                }
            } else {
                next = Math.min(next, e.getValue());
            }
        }
        nextDue = next;
    }

    /* ---------------- 决斗期间冻结（与追击同口径） ---------------- */

    private static final Map<UUID, Long> PAUSED = new HashMap<>();

    @SubscribeEvent
    public static void onDuelStart(ArenaStartEvent event) {
        pause(event.player());
        pause(event.target());
    }

    @SubscribeEvent
    public static void onDuelEnd(ArenaEndEvent event) {
        resume(event.player());
        resume(event.target());
    }

    private static void pause(Object actor) {
        if (!(actor instanceof ServerPlayer sp)) {
            return;
        }
        Long due = DUE.get(sp.getUUID());
        if (due == null) {
            return;
        }
        long now = GameClock.now();
        PAUSED.put(sp.getUUID(), Math.max(0L, due - now));
        DUE.remove(sp.getUUID());
    }

    private static void resume(Object actor) {
        if (!(actor instanceof ServerPlayer sp)) {
            return;
        }
        Long remain = PAUSED.remove(sp.getUUID());
        if (remain == null) {
            return;
        }
        long due = GameClock.now() + remain;
        DUE.put(sp.getUUID(), due);
        nextDue = Math.min(nextDue, due);
        sp.getPersistentData().putLong(KEY, due);
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            remove(sp);
        }
        PAUSED.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        MinecraftServer server = event.getServer();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            remove(p);
        }
        DUE.clear();
        PAUSED.clear();
        nextDue = Long.MAX_VALUE;
    }
}
