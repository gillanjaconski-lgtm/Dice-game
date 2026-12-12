package com.besson.dice_game.combat;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.net.ArenaOpenPayload;
import com.besson.dice_game.net.CombatEngagePayload;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** 服务端：收到进入/放过请求，做校验并建立星斗场会话。 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class CombatServerHandler {

    private CombatServerHandler() {
    }

    /** A17：玩家下线时清掉其节流记录，避免表无限增长。 */
    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            STATE_THROTTLE.remove(sp.getUUID());
        }
    }

    private static void reject(ServerPlayer player, Entity target, String reason) {
        DiceGameMod.LOGGER.info("[星斗场] 拒绝 {} → {}（#{}）：{}",
                player.getName().getString(),
                target == null ? "?" : target.getName().getString(),
                target == null ? -1 : target.getId(), reason);
    }

    public static void handle(ServerPlayer player, CombatEngagePayload payload) {
        Entity entity = player.serverLevel().getEntity(payload.targetId());
        // 末影龙的准星打到的是「部位实体」（EnderDragonPart），它本身不是 LivingEntity，
        // 直接按 id 取会判成「目标不存在」→ 表现为「无法和末影龙决斗」。这里归一到本体。
        if (entity instanceof net.minecraft.world.entity.boss.EnderDragonPart part) {
            entity = part.parentMob;
        }
        if (!(entity instanceof LivingEntity target) || !target.isAlive()) {
            reject(player, entity, "目标不存在或不存活");
            return;
        }
        if (player.distanceToSqr(target) > 36.0D) {   // 6 格内
            reject(player, target, "距离过远 distanceToSqr=" + player.distanceToSqr(target));
            return;
        }
        // 2026-10-31 裁定：能攻击到的目标都能拉进星斗场（含牛/羊/马/流浪商人）。
        // 只排除死亡、旁观、不可攻击（盔甲架等）。
        if (!ArenaTargets.isValidTarget(target)) {
            reject(player, target, "不可攻击目标 type=" + target.getType());
            return;
        }
        // ★ 2026-12-04 模组联动：正常交战**一律**不能拉「车万女仆」进星斗场。
        //   三条入口一起拦：客户端 HUD 灰态（CombatHud 读 ArenaTargets#isEngageBlocked）、
        //   本方法兜底拒绝（手改包 / 第三方客户端发 CombatEngagePayload 也过不去）、
        //   状态回包带灰态标志（ArenaStateSync 把 ineligible 一起发下去）。
        //   技能豁免：网络骇客（role_18）主动不经过这里，直接 ArenaBattles#start
        //   （见 NetHackerSkillAdapter#startMobDuelNow），因此对女仆依然可用。
        if (ArenaTargets.isEngageBlocked(target)) {
            reject(player, target, "车万女仆不可作为星斗场对手（仅网络骇客主动技能可拉入）");
            PacketDistributor.sendToPlayer(player, com.besson.dice_game.net.NoticePayload.key(
                    "notice.dice_game.maid_not_engageable", 0xFFFF7A7A,
                    target.getName().getString()));
            ArenaStateSync.send(player, target);   // 让 HUD 立刻灰下来，别只靠客户端自己猜
            return;
        }
        // 不许拿自己开战：同一个 UUID 会同时进 BY_PLAYER / BY_TARGET，解冻与结算都会错乱
        if (target == player) {
            reject(player, target, "目标是自己");
            return;
        }
        // PvP 必须服务端允许且双方没互相拉黑。星斗伤害走的是自定义 damage type
        // （dice_game:arena），不经过 isPvpAllowed / canHarmPlayer，只能在这里补。
        if (target instanceof ServerPlayer opponent
                && (!player.server.isPvpAllowed() || !player.canHarmPlayer(opponent))) {
            reject(player, target, "PvP 未允许或互相拉黑");
            return;
        }
        if (CombatCooldowns.isCooling(player.getUUID(), target.getUUID())) {
            // 冷却中：把真实剩余时间回给客户端（以前客户端自己灰 60 秒，服务端拒绝也不说原因）
            reject(player, target, "冷却中");
            ArenaStateSync.send(player, target);
            return;
        }

        // 放过：只记冷却，不建立会话
        if (!payload.enter()) {
            if (player.isRemoved() || !player.isAlive() || player.isSpectator()
                    || com.besson.dice_game.combat.duel.DuelTag.isDueling(player)) {
                reject(player, target, "玩家处于死亡/旁观/决斗状态，禁止放过");
                if (!player.isRemoved()) {
                    ArenaStateSync.send(player, target);
                }
                return;
            }
            CombatCooldowns.start(player.getUUID(), target.getUUID());
            // 筹码 S3：行侠面具 / 袭击面具（「放过」是两个面具唯一的触发点）
            com.besson.dice_game.chip.ability.ChipEngine.dispatch(
                    com.besson.dice_game.chip.ability.ChipPhase.S3_SPARE, player, target);
            // role_11 中华娘被动①：选择放过目标 → +1 层「休养生息」（与 S3_SPARE 同一时机）
            com.besson.dice_game.data.role.ChineseGirlSkillAdapter.onSpare(player);
            DiceGameMod.LOGGER.info("[星斗场] {} 放过 {}", player.getName().getString(),
                    target.getName().getString());
            ArenaStateSync.send(player, target);
            return;
        }

        // 进入：先建会话（服务端权威地冻结双方）。
        // 打开包由 ArenaBattle.start 统一发给双方 —— PvP 时守方也要拉起界面。
        ArenaBattle battle = ArenaBattles.start(player, target);
        if (battle == null) {
            ArenaStateSync.send(player, target);
            return;
        }
        CombatCooldowns.start(player.getUUID(), target.getUUID());
        DiceGameMod.LOGGER.info("[星斗场] {} 进入战斗，对手 {}（#{}）",
                player.getName().getString(), target.getName().getString(), target.getId());
        ArenaStateSync.sendBoth(player, target);
    }

    /** A17：每个目标每 1 秒最多回一次状态（键：玩家 UUID → (实体 id → 上次毫秒时间)）。 */
    private static final java.util.Map<java.util.UUID, java.util.Map<Integer, Long>> STATE_THROTTLE =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final long STATE_THROTTLE_MS = 1000L;
    /** 单玩家节流表最大缓存实体数，防止长连接扫过大量实体导致内存无限增长 */
    private static final int STATE_THROTTLE_MAX_ENTRIES = 64;
    /** 过期条目清理窗口 */
    private static final long STATE_THROTTLE_EXPIRE_MS = 5000L;

    /** 客户端问状态：准星换目标或 HUD 需要刷新时调用 */
    public static void handleStateRequest(ServerPlayer player, com.besson.dice_game.net.ArenaStateRequestPayload payload) {
        Entity entity = player.serverLevel().getEntity(payload.targetId());
        if (entity == null) {
            return;
        }
        // A17：距离判定（照 handle() 的 6 格 / distanceToSqr 36），避免把远处实体信息当探测工具
        if (player.distanceToSqr(entity) > 36.0D) {
            return;
        }
        // A17 + P2 修复：每目标 1 秒节流 + 定期清理过期条目与容量封顶
        long now = System.currentTimeMillis();
        java.util.Map<Integer, Long> perEntity =
                STATE_THROTTLE.computeIfAbsent(player.getUUID(), k -> new java.util.HashMap<>());
        synchronized (perEntity) {
            Long last = perEntity.get(entity.getId());
            if (last != null && now - last < STATE_THROTTLE_MS) {
                return;
            }
            if (perEntity.size() >= STATE_THROTTLE_MAX_ENTRIES) {
                perEntity.entrySet().removeIf(e -> now - e.getValue() > STATE_THROTTLE_EXPIRE_MS);
                if (perEntity.size() >= STATE_THROTTLE_MAX_ENTRIES) {
                    perEntity.clear();
                }
            }
            perEntity.put(entity.getId(), now);
        }
        // 只回「能打的目标」，避免把远处实体信息当探测工具。
        // ★ 车万女仆照旧回包：它不是「不可攻击」，而是「正常交战被拒」——
        //   回包里的 ineligible 标志就是 HUD 的灰态来源（ArenaStateSync 负责带上）。
        if (entity instanceof LivingEntity living && !ArenaTargets.isValidTarget(living)) {
            return;
        }
        ArenaStateSync.send(player, entity);
    }
}
