package com.besson.dice_game.combat.duel;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.Event;

/**
 * 「进入决斗」事件（E1）。
 *
 * <p>冲突裁定（用户 m15771-④）：会话建立完成、双方属性与筹码技能加成已经统计完毕时发布。
 * 监听者在这里读到的 {@code ArenaStats.Vitals} 就是本场**唯一有效**的数值快照。</p>
 *
 * <p>此时已经：虚拟数值 capture 完、黄心并入血量、药水时长快照、决斗标签已打。</p>
 */
public class ArenaStartEvent extends Event {

    private final ServerPlayer player;
    private final LivingEntity target;
    private final int sessionId;

    public ArenaStartEvent(ServerPlayer player, LivingEntity target, int sessionId) {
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
