package com.besson.dice_game.chip.ability;

import java.util.List;

import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.combat.CombatConditions;
import com.besson.dice_game.mobeffect.Bounty;
import com.besson.dice_game.mobeffect.Marks;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/** S4内置纯数值的唯一规则源。预览只读已存在状态，不调用能力、事件或资源入口。 */
public final class ChipFormulaValues {
    private ChipFormulaValues() {}

    /** flat保持ChipContext符号（护齿=-1）；转换为flatReduce只在组装输入时做一次。 */
    public record Values(int attack, int flat, double percent, double multiplier) {
        public Values {
            if (!Double.isFinite(percent) || !Double.isFinite(multiplier)) {
                throw new IllegalArgumentException("formula values must be finite");
            }
        }
    }

    private static final Values NONE = new Values(0, 0, 0.0D, 1.0D);

    public static Values preview(ChipPhase phase, ServerPlayer self, LivingEntity other) {
        if (phase != ChipPhase.S4B_ATTACK && phase != ChipPhase.S4C_DEFEND) {
            throw new IllegalArgumentException("only S4B_ATTACK/S4C_DEFEND have a pure preview");
        }
        if (self == null) return NONE;
        List<String> equipped = ChipLoadout.equippedIds(self);
        if (phase == ChipPhase.S4C_DEFEND) {
            return new Values(0, equipped.contains("gen_mouthguard") ? mouthguardFlat(self) : 0, 0.0D, 1.0D);
        }
        long attack = 0;
        if (equipped.contains("heal_tonic_nine")) attack += tonicNineAttack(self);
        if (equipped.contains("bounty_wanted")) attack += wantedAttack(self, other);
        if (equipped.contains("mark_blade")) attack += markBladeAttack(other);
        if (equipped.contains("bounty_coin_bag")) attack += coinBagAttack(self);
        return new Values((int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, attack)),
                0, 0.0D, 1.0D);
    }

    // 正式S4 handler与preview调用相同函数；不复制一份事件表，更不回调任意扩展能力。
    static int tonicNineAttack(ServerPlayer self) {
        return self == null ? 0 : Math.max(0, self.getPersistentData().getInt("dice_game_tonic_nine_atk"));
    }

    static int wantedAttack(ServerPlayer self, LivingEntity other) {
        return self != null && other != null && Bounty.has(other)
                ? self.getPersistentData().getInt("dice_game_wanted_atk") : 0;
    }

    static int markBladeAttack(LivingEntity other) {
        return other == null ? 0 : Marks.layers(other) * 2;
    }

    static int coinBagAttack(ServerPlayer self) {
        return self == null ? 0 : self.getPersistentData().getInt("dice_game_coinbag_atk");
    }

    static int mouthguardFlat(ServerPlayer self) {
        return self != null && CombatConditions.belowHalfHpOrForced(self) ? -1 : 0;
    }
}
