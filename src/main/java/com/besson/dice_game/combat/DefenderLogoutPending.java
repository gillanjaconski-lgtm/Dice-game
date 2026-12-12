package com.besson.dice_game.combat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.data.CoinDeathPenalty;
import com.besson.dice_game.util.GameClock;

/**
 * ★ 2026-11-18 骇客决斗「守方掉线 → 伤害挂起到上线结算」的挂起表。
 *
 * <p><b>用户需求</b>：骇客决斗中守方下线 → 立刻按预测值算好本次伤害（{@code pendingDamage}），
 * 但<b>不落地</b>；等守方重新上线、过了原版无敌保护，再用这份预测值 {@code ArenaDamage.apply}，
 * 该判死判死、该存活存活。击飞只是客户端演出，守方上线结算时补。</p>
 *
 * <p><b>只对骇客决斗生效</b>：进本表的唯一入口是 {@code ArenaBattles.onLogout} 里
 * {@code NetHackerSkillAdapter.isHackerDuel(sid)} 为真的分支；其它决斗守方下线仍走原路
 * 立刻结算（现状不变）。</p>
 *
 * <p><b>金币</b>：正常 PvP 死亡掠夺由 {@link CoinDeathPenalty#onDeath} 在
 * {@code LivingDeathEvent} 上完成。攻方在线时 {@code ArenaDamage.apply} 传真实攻方实体 →
 * 掠夺自动发生；攻方不在线时 source 只能传 null（{@code CoinDeathPenalty} 拿不到 killer，
 * 不会转钱），故本类手动完成「守方被扣 + 攻方挂待发」，攻方上线补发。纯内存，重启丢（用户已接受）。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class DefenderLogoutPending {

    /** 守方 UUID → 挂起记录 */
    private static final Map<UUID, Pending> PENDING = new HashMap<>();

    /** 攻方 UUID → 待发放金币（纯内存，服务器重启丢失，用户已接受）。 */
    private static final Map<UUID, Long> PENDING_COIN = new HashMap<>();

    /** 一场挂起记录：攻方 UUID / 预测伤害 / 攻方显示名 / 挂起时刻（防同 tick 自删）。 */
    private record Pending(UUID casterUuid, com.besson.dice_game.battle.BattleRules.DamageResult formula,
                           String casterName, long armedTick) {
    }

    /**
     * 登录后等待原版「重生/登录无敌」结束的 tick 数。
     *
     * <p>{@code ServerPlayer.spawnInvulnerableTime} 初始化为 60（{@code ServerPlayer.tick()} 每 tick -1），
     * 且它是 <b>private</b>、无 getter、无 AT —— 外部无法直接清零。它在
     * {@code ServerPlayer.hurt()} 里会把所有非 {@code BYPASSES_INVULNERABILITY} 伤害挡掉，
     * 星斗伤害类型不在 bypass 之列。故只能等它自然衰减：60 tick(3s) + 5 tick 缓冲。</p>
     */
    private static final int SPAWN_INVULN_WAIT_TICKS = 65;

    /** 待结算（登录后延迟到无敌帧结束）：守方 UUID → 倒计时记录 */
    private static final List<PendingSettle> TO_SETTLE = new ArrayList<>();

    /** 一条「等无敌帧结束再结算」的记录。 */
    private static final class PendingSettle {
        final UUID defenderUuid;
        final Pending pending;
        int ticksLeft;

        PendingSettle(UUID defenderUuid, Pending pending, int ticksLeft) {
            this.defenderUuid = defenderUuid;
            this.pending = pending;
            this.ticksLeft = ticksLeft;
        }
    }

    private DefenderLogoutPending() {
    }

    /**
     * 守方掉线入口：先算 pendingDamage（不落地）、登记挂起，再<b>不 settle</b> 地收尾会话。
     *
     * <p>由 {@code ArenaBattles.onLogout} 在确认「骇客决斗 + 守方下线」后调用。
     * 此时 {@code battle.sid()} 仍在 {@code HACKER_DUELS} 里（尚未 end、未发 ArenaEndEvent）。</p>
     */
    static void armAndEndWithoutSettle(ArenaBattle battle, ServerPlayer defender) {
        // 先把所选与预测伤害定死（forceDefense 内部 judge 只算不 apply）。
        battle.preparePendingWithoutSettle();
        int dmg = battle.pendingDamage();
        Entity casterEntity = battle.pendingSource();
        UUID casterUuid = casterEntity != null ? casterEntity.getUUID() : null;
        String casterName = casterEntity != null ? casterEntity.getName().getString() : "（已下线攻方）";
        // 伤害 > 0 才有挂起的意义；0（闪避成功）或 -1（无）则只收尾、不挂起。
        if (dmg > 0 && casterUuid != null && battle.pendingFormula() != null) {
            PENDING.put(defender.getUUID(), new Pending(casterUuid, battle.pendingFormula(), casterName, GameClock.now()));
            DiceGameMod.LOGGER.info(
                    "[骇客挂起] 守方 {} 掉线，本次预测伤害 {} 挂起（攻方 {}），待上线结算",
                    defender.getName().getString(), dmg, casterName);
        } else {
            DiceGameMod.LOGGER.info(
                    "[骇客挂起] 守方 {} 掉线，预测伤害 {} ≤ 0（闪避/无伤害），不挂起，直接收尾",
                    defender.getName().getString(), dmg);
        }
        // 收尾会话但绝不 settle（伤害不落地）。end() 幂等，会摘表 / 解冻 / 清标签 / 发 ArenaEndEvent。
        battle.clearSettleSuspension();   // 已摘出会话表，挂起标志不再需要，清掉保持干净
        ArenaBattles.endWithoutSettle(battle, ArenaBattle.End.PLAYER_LEFT);
    }

    /**
     * 守方上线：把挂起的预测伤害排入「延迟到无敌帧结束」的结算队列，并处理金币补发。
     *
     * <p><b>无敌帧</b>：登录瞬间 {@code ServerPlayer.spawnInvulnerableTime = 60}（3 秒）会挡掉
     * 所有伤害（{@code ServerPlayer.hurt} 里 {@code spawnInvulnerableTime > 0 &&
     * !BYPASSES_INVULNERABILITY → return false}），星斗伤害类型不在 bypass 之列。该字段 private
     * 且无 getter/AT，无法直接清零，故本类用 {@link #SPAWN_INVULN_WAIT_TICKS} 等待其自然衰减后再结算；
     * 结算前再把可写的 {@code invulnerableTime / hurtTime} 清零兜底。</p>
     */
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer sp)) {
            return;
        }
        UUID uuid = sp.getUUID();
        // 攻方上线补发金币（独立于守方挂起，两者可能先后到达）
        Long owed = PENDING_COIN.remove(uuid);
        if (owed != null && owed > 0) {
            Coins.add(sp, owed.intValue());
            sp.displayClientMessage(Component
                    .literal("+" + owed + " 星币（骇客决斗延迟发放）")
                    .withStyle(ChatFormatting.GOLD), false);
            DiceGameMod.LOGGER.info("[骇客挂起] 攻方 {} 上线，补发金币 {}",
                    sp.getName().getString(), owed);
        }
        // 守方上线：补结算挂起的伤害（延迟到原版无敌帧结束，见 SPAWN_INVULN_WAIT_TICKS）
        Pending pending = PENDING.remove(uuid);
        if (pending == null) {
            return;
        }
        TO_SETTLE.add(new PendingSettle(uuid, pending, SPAWN_INVULN_WAIT_TICKS));
        DiceGameMod.LOGGER.info(
                "[骇客挂起] 守方 {} 上线，预测伤害 {} 排入延迟结算（等 {} tick 无敌帧结束）",
                sp.getName().getString(), pending.formula().formulaDamage(), SPAWN_INVULN_WAIT_TICKS);
    }

    /** 每 tick 推进延迟结算队列：无敌帧结束后真正 apply。 */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (TO_SETTLE.isEmpty()) {
            return;
        }
        MinecraftServer server = event.getServer();
        Iterator<PendingSettle> it = TO_SETTLE.iterator();
        while (it.hasNext()) {
            PendingSettle ps = it.next();
            ServerPlayer defender = server.getPlayerList().getPlayer(ps.defenderUuid);
            if (defender == null) {
                // 结算前又下线：丢弃（onLogout 已尽力；这里兜底防队列卡死）
                it.remove();
                DiceGameMod.LOGGER.warn(
                        "[骇客挂起] 延迟结算时守方不在线（{}），丢弃 {} 伤害",
                        ps.defenderUuid, ps.pending.formula().formulaDamage());
                continue;
            }
            if (--ps.ticksLeft > 0) {
                continue;
            }
            it.remove();
            settleNow(defender, ps.pending);
        }
    }

    private static void settleNow(ServerPlayer defender, Pending pending) {
        MinecraftServer server = defender.getServer();
        // 攻方可能不在线：能取到实体就传，取不到传 null（ArenaDamage.apply 容忍 null，退化为通用来源）
        ServerPlayer caster = server != null
                ? server.getPlayerList().getPlayer(pending.casterUuid())
                : null;
        // ---- 无敌帧处理：spawnInvulnerableTime 已自然衰减；这里再清 invulnerableTime / hurtTime 兜底 ----
        defender.invulnerableTime = 0;
        defender.hurtTime = 0;
        DiceGameMod.LOGGER.info(
                "[骇客挂起] 守方 {} 结算预测伤害 {}（攻方在线={}），已清无敌帧",
                defender.getName().getString(), pending.formula().formulaDamage(), caster != null);
        boolean aliveBefore = defender.isAlive();
        int applied = ArenaDamage.applyResolved(defender, caster, pending.formula());
        boolean killed = aliveBefore && !defender.isAlive();
        DiceGameMod.LOGGER.info(
                "[骇客挂起] 守方 {} 结算完成：预测 {} 实际扣血 {} 击杀={}",
                defender.getName().getString(), pending.formula().formulaDamage(), applied, killed);
        // ---- 金币 ----
        // 攻方在线：ArenaDamage.apply 走 hurt()→die()→LivingDeathEvent→CoinDeathPenalty.onDeath，
        //   掠夺已自动完成（source 是真实攻方实体），无需再处理。
        // 攻方不在线：source 传了 null，CoinDeathPenalty 拿不到 killer，不会转钱。
        //   这里手动完成「守方被扣 50%（含 100 保险线）」+「攻方挂待发」，等攻方上线补。
        if (killed && !(caster instanceof ServerPlayer)) {
            manualLootOfflineCaster(defender, pending);
        }
    }

    /**
     * 攻方不在线时的金币掠夺（复制 {@link CoinDeathPenalty} 的扣钱公式，但收款方挂待发）。
     *
     * <p>只在「守方确实被这次挂起伤害打死」时调用。逻辑：
     * 守方按 {@code lossFor} 扣钱 → 攻方 {@link #PENDING_COIN} 挂等量待发。</p>
     */
    private static void manualLootOfflineCaster(ServerPlayer defender, Pending pending) {
        int coins = Coins.get(defender);
        int loss = CoinDeathPenalty.lossFor(coins);
        if (loss <= 0) {
            return;
        }
        // 老板娘「人身保险」：与 CoinDeathPenalty 口径一致，有保险则免扣且击杀者不拿。
        if (com.besson.dice_game.data.role.LandladyPotential
                .tryConsumeLifeInsurance(defender)) {
            DiceGameMod.LOGGER.info("[骇客挂起] 守方 {} 触发人身保险，本次不扣金币、攻方不拿",
                    defender.getName().getString());
            return;
        }
        int taken = Coins.take(defender, loss);
        if (taken <= 0) {
            return;
        }
        PENDING_COIN.merge(pending.casterUuid(), (long) taken, Long::sum);
        DiceGameMod.LOGGER.info("[骇客挂起] 攻方 {} 不在线，金币 {} 记待发（守方被扣 {}）",
                pending.casterName(), taken, taken);
    }

    /**
     * 守方又下线（挂着没结算又掉线）：清掉挂起，避免下次登录拿旧数据结算。
     * 攻方待发金币不清（那是攻方的事，等攻方上线照常补）。
     *
     * <p>H9：优先级高于 {@code ArenaBattles.onLogout}（NORMAL），且叠加 {@code armedTick} 校验，
     * 彻底杜绝同 tick 刚由骇客决斗挂起就被本监听自删导致守方白嫖逃生。</p>
     */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            UUID uuid = sp.getUUID();
            Pending existing = PENDING.get(uuid);
            if (existing != null) {
                if (existing.armedTick() == GameClock.now()) {
                    return;
                }
                PENDING.remove(uuid, existing);
                DiceGameMod.LOGGER.warn(
                        "[骇客挂起] 守方 {} 在结算前又下线，丢弃挂起的 {} 伤害",
                        sp.getName().getString(), existing.formula().formulaDamage());
            }
            // 延迟结算队列里也摘掉（否则下次上线前它会被丢弃；这里主动清更干净）
            TO_SETTLE.removeIf(ps -> ps.defenderUuid.equals(uuid));
        }
    }

    /**
     * 服务器停机：清空三张静态表，防止换存档 / 重启后残留上一局的挂起数据。
     *
     * <p>这三张表都是纯内存、跟随本服务器实例的：停机后旧记录没有任何意义，
     * 若不清，单人反复换存档时会把上一局的挂起伤害带到新存档（UUID 复用时更糟）。</p>
     */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        PENDING.clear();
        PENDING_COIN.clear();
        TO_SETTLE.clear();
    }
}
