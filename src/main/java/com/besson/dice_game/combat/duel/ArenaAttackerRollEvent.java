package com.besson.dice_game.combat.duel;

import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.Event;

/**
 * 攻方骰点事件（E4）：6 点骰已经掷出、还没参与任何计算时发布。
 *
 * <p>冲突裁定（用户 m15771-⑦、m15808）：监听者可以**改骰**（{@link #setDice(int)}），
 * 枪匠被动「目标骰点必为 0」就是第一个用例。改过的值会进入伤害公式与客户端演出。</p>
 */
public class ArenaAttackerRollEvent extends Event {

    private final int sessionId;
    private final LivingEntity attacker;
    private final LivingEntity defender;
    private int dice;

    public ArenaAttackerRollEvent(int sessionId, LivingEntity attacker, LivingEntity defender, int dice) {
        this.sessionId = sessionId;
        this.attacker = attacker;
        this.defender = defender;
        this.dice = dice;
    }

    public int sessionId() {
        return sessionId;
    }

    public LivingEntity attacker() {
        return attacker;
    }

    public LivingEntity defender() {
        return defender;
    }

    public int dice() {
        return dice;
    }

    /** 改骰；允许 0（枪匠被动），上限不做限制（由筹码/技能自己保证合理） */
    public void setDice(int value) {
        this.dice = Math.max(0, value);
    }
}
