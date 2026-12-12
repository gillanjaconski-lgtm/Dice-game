package com.besson.dice_game.combat.duel;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.ICancellableEvent;

/**
 * 「发起决斗前」事件（E0）。
 *
 * <p>冲突裁定（用户 m15771-③）：仿 {@code DamageContainer} 的思路，在**申请通过之后、
 * 真正建立会话之前**发布一次，允许监听者取消，也允许挂载「标记 / 悬赏 / 决斗加成」这类
 * 状态——此时双方还没进冻结、界面还没弹，是最安全的介入点。</p>
 *
 * <p>取消的语义：拒绝本次决斗，不扣冷却、不发界面、不发提示。</p>
 */
public class ArenaEngageEvent extends Event implements ICancellableEvent {

    private final ServerPlayer player;
    private final LivingEntity target;

    public ArenaEngageEvent(ServerPlayer player, LivingEntity target) {
        this.player = player;
        this.target = target;
    }

    /** 发起方 */
    public ServerPlayer player() {
        return player;
    }

    /** 目标（可能是玩家，也可能是生物） */
    public LivingEntity target() {
        return target;
    }

    /** 是否 PvP（目标为玩家） */
    public boolean pvp() {
        return target instanceof ServerPlayer;
    }
}
