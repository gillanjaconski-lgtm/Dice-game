package com.besson.dice_game.data.role;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.EffectCards;
import com.besson.dice_game.data.RoleState;
import com.besson.dice_game.util.GameClock;

/**
 * role_20 机械师被动（2026-11-19）。
 *
 * <h2>文案 {@code 角色升级文案.txt:108}</h2>
 * <pre>
 * 被动：自身受到的爆炸伤害-50%，若自身快捷栏内有空位，则获得1张随机卡牌，冷却60s。
 * </pre>
 *
 * <h2>被动① 爆炸伤害 -50%</h2>
 * <p>用 {@link LivingDamageEvent.Pre} + {@code setNewDamage}（本工程护盾 {@code ShieldSealHandler}、
 * 不死图腾 {@code ChipLethalGuard}、坐骑减伤 {@code MountSpeedDamageShield} 都用这个已验证的拦截点，
 * 它能改最终数值）。判定两件事：</p>
 * <ol>
 *   <li>受害者是装了机械师卡的玩家（{@link RoleState#roleIndex} == {@link MechanicSkillAdapter#ROLE_MECHANIC}）；</li>
 *   <li>伤害来源带 {@link DamageTypeTags#IS_EXPLOSION}（原版爆炸标签：TNT / 苦力怕 / 床爆等）。</li>
 * </ol>
 * <p>两者都满足 → {@code after = incoming × 0.5}。<b>只减爆炸</b>，其它伤害不动（与文案精确对应）。</p>
 *
 * <h2>被动② 快捷栏有空位 → 得 1 张随机卡（60s 冷却）</h2>
 *
 * <h3>★ 计时骨架：照抄 {@link NetHackerPassive}（用户已确认）</h3>
 * <p>没有通用 per-player「到期触发 + 重挂」计时器（{@code Sessions.ofTicks} 是「到期即删」语义，
 * 不适合周期性触发），所以完全沿用 {@link NetHackerPassive} 的自建骨架：</p>
 * <ul>
 *   <li>{@code Map<UUID, Long>}（{@link #ARMED_UNTIL}：玩家 → 下次触发 tick）+ 每 tick 巡检；</li>
 *   <li>{@code arm(player)} 挂 {@link #COOLDOWN_TICKS}（1200 tick = 60s），{@code disarm(uuid)} 清除；</li>
 *   <li>arm 时机与 {@link NetHackerPassive} 完全一致：<b>{@code RoleBonuses.refresh}（登录 / 装备 / 升级 /
 *       突破）调 {@code arm}，{@code RoleBonuses.clear}（卸卡）调 {@code disarm}，下线 {@code disarm}，
 *       重生 {@code arm}</b>。</li>
 * </ul>
 *
 * <h3>⚠ 与 NetHacker 的两处关键差异</h3>
 * <ol>
 *   <li><b>不受伤害影响、不因受伤重置</b>：机械师被动是「纯周期」——每 60s 到点触发一次，
 *       挨打不重置计时（删掉 NetHacker 的 {@code LivingDamageEvent.Post → 重置计时} 那段）。</li>
 *   <li><b>A 方案（用户确认）</b>：到点后检查快捷栏 0..8 是否有空位——
 *       <ul>
 *         <li><b>有空位</b> → {@link EffectCards#giveRandomCard} 给 1 张随机卡；</li>
 *         <li><b>没空位</b> → 跳过（不给），<b>不补发</b>；</li>
 *       </ul>
 *       <b>无论给没给，都把 {@link #ARMED_UNTIL} 重置为 now + 1200（重新计 60s，下次再说，不攒、不等）。</b></li>
 * </ol>
 *
 * <p>到点后若玩家已不装机械师卡 / 已死 / 下线 → 清计时（{@code ARMED_UNTIL.remove}），不再重挂。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class MechanicPassiveEvents {

    /** 爆炸减伤比例：50% */
    public static final double EXPLOSION_REDUCTION = 0.5D;

    /** 快捷栏（0..8）9 格 */
    private static final int HOTBAR_SIZE = 9;

    /** 被动②冷却 60s = 1200 tick（用户 2026-11-19 由 90s 改为 60s）。 */
    public static final long COOLDOWN_TICKS = MechanicSkillAdapter.PASSIVE_CARD_CD_TICKS;

    /** 下次触发的 tick（UUID → tick）。空表即无人在计时（零开销）。照抄 NetHackerPassive。 */
    private static final Map<UUID, Long> ARMED_UNTIL = new HashMap<>();

    private MechanicPassiveEvents() {
    }

    // ------------------------------------------------------------------
    // 被动①：爆炸伤害 -50%
    // ------------------------------------------------------------------

    @SubscribeEvent
    public static void onDamagePre(LivingDamageEvent.Pre event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (!isMechanic(player)) {
            return;
        }
        var source = event.getSource();
        if (source == null || !source.is(DamageTypeTags.IS_EXPLOSION)) {
            return;   // 只减爆炸伤害
        }
        float incoming = event.getNewDamage();
        if (incoming <= 0.0F) {
            return;
        }
        float after = (float) (incoming * (1.0D - EXPLOSION_REDUCTION));
        event.setNewDamage(after);
        DiceGameMod.LOGGER.debug("[机械师] 爆炸减伤 50%：{}→{}",
                incoming, after);
    }

    // ------------------------------------------------------------------
    // 被动②：快捷栏有空位 → 每 60s 得 1 张随机卡（NetHackerPassive 计时骨架 + A 方案）
    // ------------------------------------------------------------------

    /** 给某玩家挂 60s 倒计时（仅当它装的是 role_20）。幂等：重复调用无副作用（重挂满 60s）。 */
    public static void arm(ServerPlayer player) {
        if (player == null || !isMechanic(player)) {
            return;
        }
        ARMED_UNTIL.put(player.getUUID(), GameClock.now() + COOLDOWN_TICKS);
    }

    /** 清掉某玩家的倒计时（下线 / 卸卡）。 */
    public static void disarm(UUID uuid) {
        if (uuid != null) {
            ARMED_UNTIL.remove(uuid);
        }
    }

    /** 登录：装了 role_20 就挂上倒计时。 */
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            arm(sp);
        }
    }

    /** 重生：重新挂（重生相当于一次「重启」）。 */
    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            arm(sp);
        }
    }

    /** 下线：清掉计时，避免 UUID 残留在表里。 */
    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            disarm(sp.getUUID());
        }
    }

    /** 每 tick 检查：到点即触发（纯周期，不因受伤重置 —— 与本被动「每 60s」语义一致）。 */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (ARMED_UNTIL.isEmpty()) {
            return;
        }
        long now = GameClock.now();
        var server = event.getServer();
        if (server == null) {
            return;
        }
        var it = ARMED_UNTIL.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            if (now < e.getValue()) {
                continue;
            }
            ServerPlayer sp = server.getPlayerList().getPlayer(e.getKey());
            if (sp == null || !sp.isAlive() || sp.isRemoved() || !isMechanic(sp)) {
                // 下线 / 已死 / 已卸卡：清掉计时
                it.remove();
                continue;
            }
            // 到点（A 方案）：有空位给 1 张随机卡；没空位跳过、不补发。
            if (hasHotbarEmptySlot(sp)) {
                EffectCards.giveRandomCard(sp);
                DiceGameMod.LOGGER.info("[机械师] {} 快捷栏有空位，被动给 1 张随机卡（重新计 60s）",
                        sp.getName().getString());
            } else {
                DiceGameMod.LOGGER.debug("[机械师] {} 快捷栏已满，本次跳过随机卡（重新计 60s）",
                        sp.getName().getString());
            }
            // 无论给没给，都重新计 60s（不攒、不等）。
            e.setValue(now + COOLDOWN_TICKS);
        }
    }

    /** 快捷栏（0..8）是否有空格 */
    private static boolean hasHotbarEmptySlot(ServerPlayer player) {
        var inv = player.getInventory();
        for (int i = 0; i < HOTBAR_SIZE && i < inv.items.size(); i++) {
            if (inv.items.get(i).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isMechanic(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == MechanicSkillAdapter.ROLE_MECHANIC;
    }

    // ------------------------------------------------------------------
    // 清理
    // ------------------------------------------------------------------

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        ARMED_UNTIL.clear();
    }
}
