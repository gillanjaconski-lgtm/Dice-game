package com.besson.dice_game.combat.duel;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.Event;

/**
 * 「进入星斗场 · 进场额外攻击定格」事件（紧随 {@code ArenaStats.capture} 与 {@code S0_ENGAGE} 之后、
 * {@code panelStats(true)} 与 {@code ArenaOpenPayload} 下发之前）。
 *
 * <p>供需要在「① 进入星斗场时」统一参与开场 0.3s 额外攻击跳变的角色被动/技能快照订阅
 * （女王、匿行侦探、收容生物随机±2、中华娘运功等），保证开战面板与伤害结算口径 100% 一致。</p>
 */
public class ArenaPreStartEvent extends Event {

    private final ServerPlayer player;
    private final LivingEntity target;
    private final int sessionId;

    public ArenaPreStartEvent(ServerPlayer player, LivingEntity target, int sessionId) {
        this.player = player;
        this.target = target;
        this.sessionId = sessionId;
    }

    public ServerPlayer player() {
        return player;
    }

    public LivingEntity target() {
        return target;
    }

    public int sessionId() {
        return sessionId;
    }

    public boolean pvp() {
        return target instanceof ServerPlayer;
    }
}
