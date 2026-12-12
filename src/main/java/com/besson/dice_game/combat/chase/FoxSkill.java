package com.besson.dice_game.combat.chase;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.TargetRule;
import com.besson.dice_game.combat.TargetScopes;
import com.besson.dice_game.combat.TargetSessions;
import com.besson.dice_game.config.Economy;
import com.besson.dice_game.net.NoticePayload;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 小狐狸主动技能「追击」（§160）。
 *
 * <p>用户 m16348-Q1：目标可以是玩家也可以是怪，<b>无距离、无维度限制</b>
 * （统一选取本维模拟距离活体、跨维已加载悬赏目标与全部在线玩家）。</p>
 *
 * <p>效果：给目标挂 90 秒「追击」，同时小狐狸自己按<b>施加瞬间</b>目标面板攻击/护甲的 50%
 * 获得 90 秒加成（{@link ChaseBuff}）。狐火由 {@link ChaseEngine#onEnergySpent} 累积。</p>
 */
public final class FoxSkill {

    /** 小狐狸在 {@code RoleCards.NAMES} 里的编号（1 起） */
    public static final int ROLE_FOX = 22;

    private FoxSkill() {
    }

    /** T 键入口（由 {@code RoleSkills} 分发过来）。 */
    public static void cast(ServerPlayer player) {
        TargetRule rule = TargetRule.unlimited(TargetSessions.KIND_ANY, (sp, target) -> true);
        if (TargetScopes.collect(player, rule).isEmpty()) {
            com.besson.dice_game.util.Notify.to(player, "notice.dice_game.no_target_nearby", 0xFFFF7A7A);
            return;
        }
        TargetSessions.request(player, com.besson.dice_game.data.Lang.t("text.dice_game.pick_target.chase"),
                rule, "role:" + ROLE_FOX,
                // Pick.accept(ServerPlayer player, LivingEntity target)：第二个参数才是选中的目标（§164 修）
                (caster, target) -> apply(caster, target));
    }

    private static void apply(ServerPlayer owner, LivingEntity target) {
        if (owner == null || target == null || !target.isAlive()) {
            return;
        }
        int seconds = Math.max(1, Economy.chaseSeconds);
        int ticks = (int) Math.min(Integer.MAX_VALUE, (long) seconds * 20);
        int count = PursuitLifecycle.apply(target, owner, ticks);
        if (count == 0) return; // 普通药水被拒绝时不领取自身加成或进入技能冷却。
        ChaseBuff.apply(owner, target, seconds);
        DiceGameMod.LOGGER.info("[追击] {} 对 {} 施加追击 {}s（条目 {}）",
                owner.getName().getString(), target.getName().getString(), seconds, count);
        // §162：确认目标、效果真的落地后才进冷却
        int cd = Math.max(1, com.besson.dice_game.config.Skills.cooldownOf(ROLE_FOX));
        com.besson.dice_game.combat.RoleSkills.startCooldown(owner, cd * 20, cd * 20);
    }
}
