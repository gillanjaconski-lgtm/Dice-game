package com.besson.dice_game.combat.chase;

import java.util.UUID;
import com.besson.dice_game.battle.BattleRules;
import com.besson.dice_game.net.ArenaActorSnapshot;
import com.besson.dice_game.net.ArenaChasePayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/** ArenaBattle owns this port and the exact DamageSource authorization scope. */
public interface PursuitHost {
    MinecraftServer server();
    boolean isCurrent(PursuitRound round);
    LivingEntity resolveParticipant(UUID id);
    ArenaActorSnapshot captureOwner(ServerPlayer owner);
    Impact apply(PursuitRound round, long entryId, ChaseState.SourceRef source,
            ServerPlayer owner, BattleRules.DamageResult damage);
    void send(ArenaChasePayload payload);
    void complete(PursuitRound round, long lastPresentationEndTick);

    record Impact(int actualDamage, int targetPanelHp, int targetPanelMax,
            float targetHealth, float targetAbsorption, boolean dead) {}
}
