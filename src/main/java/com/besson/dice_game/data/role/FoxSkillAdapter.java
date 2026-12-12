package com.besson.dice_game.data.role;

import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.combat.chase.FoxSkill;

import net.minecraft.server.level.ServerPlayer;

/**
 * role_22 小狐狸：主动 = 追击目标。行为与原 {@code RoleSkills} 的 if 分支完全一致。
 *
 * <p><b>返回值口径</b>：恒返回 {@code true}。原分支无条件调用 {@code FoxSkill.cast} +
 * {@code ChipEngine.dispatchSkillCast}，「附近没有可选目标」是已实装但条件不满足——
 * 那种情况原代码只弹 {@code FoxSkill} 自己的提示、<b>不</b>弹「尚未实装」。
 * 返回 {@code false} 会凭空多一条文案，属于行为变更，故不这么做。</p>
 *
 * <p>注意 {@code dispatchSkillCast} 必须<b>无条件</b>跟在 {@code cast} 后面：
 * 原代码两行平铺、没有早退判断，选目标被取消时也照样派发筹码阶段。</p>
 */
public final class FoxSkillAdapter implements RoleSkill {

    @Override
    public boolean onActive(ServerPlayer player) {
        FoxSkill.cast(player);
        ChipEngine.dispatchSkillCast(player, null);
        return true;
    }
}
