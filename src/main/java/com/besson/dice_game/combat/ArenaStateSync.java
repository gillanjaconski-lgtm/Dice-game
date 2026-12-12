package com.besson.dice_game.combat;

import com.besson.dice_game.combat.duel.DuelTag;
import com.besson.dice_game.net.ArenaTargetStatePayload;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 服务端：把「这个目标现在能不能打」算准了发给客户端。
 *
 * <p>以前客户端右键就自己写 60 秒本地冷却，服务端拒绝也照灰，玩家看不到原因。
 * 现在所有判据都在这里算一次：冷却剩余、目标是否决斗中、自己是否决斗中。</p>
 */
public final class ArenaStateSync {

    private ArenaStateSync() {
    }

    /** 给一个玩家同步某个目标的权威状态 */
    public static void send(ServerPlayer player, Entity target) {
        if (player == null || target == null || player.hasDisconnected() || player.connection == null) {
            return;
        }
        int pairRemain = CombatCooldowns.remainingTicks(player.getUUID(), target.getUUID());
        int selfReentry = ArenaBattles.reentryCooldownRemainingTicks(player.getUUID());
        int targetReentry = target instanceof ServerPlayer targetSp
                ? ArenaBattles.reentryCooldownRemainingTicks(targetSp.getUUID()) : 0;
        int remain = Math.max(pairRemain, Math.max(selfReentry, targetReentry));
        boolean dueling = target instanceof net.minecraft.world.entity.LivingEntity living
                && DuelTag.isDueling(living);
        boolean selfBusy = DuelTag.isDueling(player);
        // PvP 规则：只在目标是玩家时可能拦住
        boolean pvpBlocked = target instanceof ServerPlayer opponent
                && (!player.server.isPvpAllowed() || !player.canHarmPlayer(opponent));
        // ★ 2026-12-04 模组联动（车万女仆）：被「正常交战」永久排除的目标一并下发灰态。
        //   与 remain 无关——即使冷却被突袭格/骇客清掉，这类目标也必须保持灰色。
        boolean ineligible = target instanceof net.minecraft.world.entity.LivingEntity livingTarget
                && ArenaTargets.isEngageBlocked(livingTarget);
        PacketDistributor.sendToPlayer(player,
                new ArenaTargetStatePayload(target.getId(), remain, dueling, selfBusy, pvpBlocked,
                        ineligible));
    }

    /** 开打之后：自己和对手都刷新一遍（对手界面不显示 HUD，但状态要准） */
    public static void sendBoth(ServerPlayer player, Entity target) {
        send(player, target);
        if (target instanceof ServerPlayer opponent) {
            send(opponent, player);
        }
    }
}
