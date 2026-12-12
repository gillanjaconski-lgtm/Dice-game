package com.besson.dice_game.data.role;

import com.besson.dice_game.util.Notify;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.combat.TargetRule;
import com.besson.dice_game.combat.TargetScopes;
import com.besson.dice_game.combat.TargetSessions;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.mobeffect.Bounty;
import com.besson.dice_game.net.NoticePayload;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * role_23 枪匠：主动 = 施加无限时长悬赏（§135 / §162 / §163 / §164）。
 *
 * <p>从 {@code RoleSkills.castGunsmith} 原样搬迁（A10 接口化，方案 A：彻底解耦），
 * 行为逐行保持：<b>选中目标确认后</b>才落地悬赏、派发筹码 S2_SKILL_CAST、写冷却。</p>
 *
 * <p><b>返回值口径</b>：这里恒返回 {@code true}。{@code false} 在 {@link RoleSkills} 里
 * 只有一个含义——「本卡主动技能尚未实装」，会额外弹一条「尚未实装」提示。
 * 而「附近没有可选目标」是<b>已实装但条件不满足</b>，原代码此处只弹自己的提示、
 * 不扣冷却、不弹「尚未实装」；返回 {@code false} 会凭空多一条文案，属于行为变更。</p>
 */
public final class GunsmithSkillAdapter implements RoleSkill {

    /** 枪匠在 {@code RoleCards.NAMES} 里的编号（1 起），与 {@code RoleSkills.ROLE_GUNSMITH} 同源 */
    private static final int ROLE_GUNSMITH = RoleSkills.ROLE_GUNSMITH;

    @Override
    public boolean onActive(ServerPlayer player) {
        TargetRule rule = TargetRule.unlimited(TargetSessions.KIND_ANY, (sp, target) -> true);
        if (TargetScopes.collect(player, rule).isEmpty()) {
            Notify.to(player, "notice.dice_game.no_target_nearby", 0xFFFF7A7A);
            return true;
        }
        TargetSessions.request(player, com.besson.dice_game.data.Lang.t("text.dice_game.pick_target.gunsmith"),
                rule, "role:" + ROLE_GUNSMITH,
                // Pick.accept(ServerPlayer player, LivingEntity target)：第一个参数是**发起者**，
                // 第二个才是选中的目标（§164 修：之前把第一个当目标，结果悬赏贴到了自己身上）
                (caster, target) -> {
                    // 确认之后才真的落地 + 进冷却
                    Bounty.apply(target, -1);
                    // 筹码「特斯拉线圈」等按「真的放出技能」触发
                    ChipEngine.dispatchSkillCast(caster, target);
                    DiceGameMod.LOGGER.info("[技能] 枪匠 {} 对 {} 施加无限悬赏",
                            caster.getName().getString(), target.getName().getString());
                    RoleSkills.startCooldown(caster, Math.max(1, Skills.cooldownOf(ROLE_GUNSMITH)) * 20,
                            Skills.cooldownOf(ROLE_GUNSMITH) * 20);
                });
        return true;
    }


}
