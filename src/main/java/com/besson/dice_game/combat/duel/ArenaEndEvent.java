package com.besson.dice_game.combat.duel;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.Event;

/**
 * 「退出决斗」事件（E8）。
 *
 * <p>冲突裁定（用户 m15771-⑩）：会话结束、决斗标签已摘、属性与药水已还原之后发布。
 * 监听者在这里做收尾：清临时 buff、返还材料、写统计。</p>
 *
 * <p>这是**不可取消**的收尾通知——此时状态已经落地，取消没有意义。</p>
 */
public class ArenaEndEvent extends Event {

    /** 结束原因，与 {@code ArenaBattle.End} 同义，便于监听者区分胜/负/超时/退出 */
    private final String reason;
    private final ServerPlayer player;
    private final LivingEntity target;
    private final int sessionId;
    private final com.besson.dice_game.combat.ArenaBattle.FinalPresentationSnapshot presentation;
    public com.besson.dice_game.combat.ArenaBattle.FinalPresentationSnapshot presentation() { return presentation; }

    public ArenaEndEvent(ServerPlayer player, LivingEntity target, int sessionId, String reason) {
        this(player, target, sessionId, reason, null);
    }

    public ArenaEndEvent(ServerPlayer player, LivingEntity target, int sessionId, String reason,
            com.besson.dice_game.combat.ArenaBattle.FinalPresentationSnapshot presentation) {
        this.presentation = presentation;
        this.player = player;
        this.target = target;
        this.sessionId = sessionId;
        this.reason = reason;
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

    public String reason() {
        return reason;
    }
}
