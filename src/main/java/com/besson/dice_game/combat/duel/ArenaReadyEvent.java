package com.besson.dice_game.combat.duel;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.Event;

/**
 * 准备事件（E3）：攻方 / 守方各一次。
 *
 * <p>冲突裁定（用户 m15771-⑥、m15808-Q2/Q12）：双方都「准备过一次」才继续，
 * 超时由服务端强制补发一次（{@link #auto()} 为 true）。</p>
 *
 * <p>分工：攻方的准备 = 确认出牌完成（点「确认」或 13 秒超时）；
 * 守方的准备 = 做出防御/闪避抉择（点按钮或 25 秒超时按防御兜底）。</p>
 */
public class ArenaReadyEvent extends Event {

    public enum Side {
        ATTACKER,
        DEFENDER
    }

    private final Side side;
    private final int sessionId;
    private final ServerPlayer actor;
    private final LivingEntity attacker;
    private final LivingEntity defender;
    private final boolean auto;

    public ArenaReadyEvent(Side side, int sessionId, ServerPlayer actor,
                           LivingEntity attacker, LivingEntity defender, boolean auto) {
        this.side = side;
        this.sessionId = sessionId;
        this.actor = actor;
        this.attacker = attacker;
        this.defender = defender;
        this.auto = auto;
    }

    public Side side() {
        return side;
    }

    public int sessionId() {
        return sessionId;
    }

    /** 点击准备的人（服务端兜底时为 null） */
    public ServerPlayer actor() {
        return actor;
    }

    public LivingEntity attacker() {
        return attacker;
    }

    public LivingEntity defender() {
        return defender;
    }

    /** 是否是超时/兜底补发，而不是真人点击 */
    public boolean auto() {
        return auto;
    }
}
