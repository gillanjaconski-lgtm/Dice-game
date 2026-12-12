package com.besson.dice_game.combat.duel;

import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.Event;

/**
 * 守方骰点事件（E5）：守方的 6 点骰已经掷出、还没判闪避时发布。
 *
 * <p>冲突裁定（用户 m15771-⑦）：与 E4 一样可以改骰。注意闪避判定用的是**改后**的值，
 * 所以「守方骰点必为 0」同时意味着守方不可能闪避成功——这是枪匠被动的预期效果。</p>
 */
public class ArenaDefenderRollEvent extends Event {

    private final int sessionId;
    private final LivingEntity attacker;
    private final LivingEntity defender;
    private final boolean defense;
    private final int attackerDice;
    private int dice;

    public ArenaDefenderRollEvent(int sessionId, LivingEntity attacker, LivingEntity defender,
                                  boolean defense, int attackerDice, int dice) {
        this.sessionId = sessionId;
        this.attacker = attacker;
        this.defender = defender;
        this.defense = defense;
        this.attackerDice = attackerDice;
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

    /** 守方选的是防御（true）还是闪避（false） */
    public boolean defense() {
        return defense;
    }

    /** 已经定型、不可改的攻方骰点（给监听者做条件判断） */
    public int attackerDice() {
        return attackerDice;
    }

    public int dice() {
        return dice;
    }

    public void setDice(int value) {
        this.dice = Math.max(0, value);
    }
}
