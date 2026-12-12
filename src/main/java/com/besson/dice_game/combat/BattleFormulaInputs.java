package com.besson.dice_game.combat;

import java.math.BigDecimal;

import com.besson.dice_game.battle.BattleRules;
import com.besson.dice_game.data.RoleSeals;
import com.besson.dice_game.data.role.AnonymousDetectiveAdapter;
import com.besson.dice_game.data.role.ChineseGirlSkillAdapter;
import com.besson.dice_game.data.role.ContainmentPassiveEvents;
import com.besson.dice_game.data.role.FortuneTellerSkillAdapter;
import com.besson.dice_game.data.role.QueenPassiveEvents;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/** 实体到值的只读边界。既不派发筹码事件，也不扣层/改属性/重新采集flat。 */
public final class BattleFormulaInputs {
    private BattleFormulaInputs() {}

    public record RoleExtras(int attack, int armor) {}

    /** 只取原applyChipBuffs的角色固定extra；常驻属性（包括醉意）已经在raw里。 */
    public static RoleExtras roleExtras(LivingEntity entity) {
        if (!(entity instanceof ServerPlayer player)) return new RoleExtras(0, 0);
        long attack = (long) player.getPersistentData().getInt("dice_game_salesman_atk")
                + player.getPersistentData().getInt(QueenPassiveEvents.KEY_QUEEN_ATK)
                + AnonymousDetectiveAdapter.passiveAtkBonus(player)
                + ChineseGirlSkillAdapter.restAtkBonus(player)
                + ContainmentPassiveEvents.randomAtkOffset(player);
        long armor = (long) ChineseGirlSkillAdapter.restArmorBonus(player)
                + ContainmentPassiveEvents.randomArmorOffset(player);
        return new RoleExtras(saturated(attack), saturated(armor));
    }

    /** 命定属③，锦鲤属独立乘数。flatReduce由调用者从S4值转符号并且仅传一次。 */
    public static BattleRules.NormalModifiers normalModifiers(LivingEntity victim,
            int flatReduce, double chipIndependentMultiplier, double extraTakenPercent) {
        BattleRules.NormalModifiers result = new BattleRules.NormalModifiers(
                flatReduce, extraTakenPercent, chipIndependentMultiplier);
        if (FortuneTellerSkillAdapter.hasDestinedEnding(victim)) {
            result = result.withExtraTakenPercent(FortuneTellerSkillAdapter.DESTINED_ENDING_DAMAGE_BONUS);
        }
        double koiMultiplier = victim instanceof ServerPlayer player
                ? 1.0D - RoleSeals.koiReduction(player) : 1.0D;
        return new BattleRules.NormalModifiers(result.flatReduce(), result.takenPercent(),
                BigDecimal.valueOf(result.independentMultiplier())
                        .multiply(BigDecimal.valueOf(koiMultiplier)).doubleValue());
    }

    private static int saturated(long value) {
        return (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, value));
    }
}
