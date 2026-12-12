package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.CardDefs;
import com.besson.dice_game.card.EffectCards;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.combat.TargetRule;
import com.besson.dice_game.combat.TargetScopes;
import com.besson.dice_game.combat.TargetSessions;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.BountyFormula;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.data.RoleState;
import com.besson.dice_game.mobeffect.Bounty;
import com.besson.dice_game.mobeffect.Marks;
import com.besson.dice_game.net.NoticePayload;

import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * role_12 占卜少女（{@code lang} 名「占卜少女」/「Fortune Teller」；文案写作「占卜师」——名字以
 * {@code lang} 的 {@code role.dice_game.role_12.name} 为准，本实装不改名，差异见开发日志）。
 * 三层技能全实装（2026-11-17）。
 *
 * <h2>文案（{@code 角色升级文案.txt:67-71}）</h2>
 *
 * <pre>
 * 占卜师：
 * 主动：选择一个目标，对其施加90s的"悬赏"和一层标记。
 * 被动：骰子点数为6时，获得6金币（受赏金加成）。
 * 潜能突破：主动技能变为选择一个目标，对其施加90s的"命定的结局"。
 * "命定的结局"：在星斗场受到的最终伤害+10%，死亡后给予击杀者一张效果牌"星愿之力"。
 * </pre>
 *
 * <h2>三层拆解</h2>
 * <ul>
 *   <li><b>主动</b>：选一个目标 → 施加 90s「悬赏」（{@link Bounty#apply}）+ 1 层「标记」（{@link Marks#add}）。</li>
 *   <li><b>被动</b>：骰点 = 6 时 → +6 金币（走 {@link BountyFormula#apply} 吃赏金加成）。</li>
 *   <li><b>潜能</b>：把主动<b>替换</b>成「施加 90s『命定的结局』」（<b>不再</b>给悬赏 + 标记）。</li>
 * </ul>
 *
 * <h2>★ 「命定的结局」是替换主动技能，不是新增</h2>
 *
 * <p>文案「主动技能<b>变为</b>选择一个目标……施加『命定的结局』」，是<b>替换</b>语义。所以潜能后
 * {@link #onActive} 的分支只走「命定的结局」，<b>不再</b>调 {@link Bounty#apply} / {@link Marks#add}。</p>
 *
 * <h2>★ 「骰子点数为 6」是哪个骰子 —— 地块骰</h2>
 *
 * <p>文案没说哪个骰子，本实装判定为<b>地块骰（{@code DiceItem}，1~10）</b>，理由：</p>
 * <ol>
 *   <li>文案把「金币」和「骰点」放一起，处理金币/走格的是地块骰；战斗骰（1~6）只服务于决斗伤害，与金币无关。</li>
 *   <li>库里已有的同类被动——风水师（role_21）「骰点 6 发福、骰点 1 发祸」——就写在
 *       {@link EffectCards#onDicePoint}，且该钩子被 {@code DiceItem#performRoll} 调用，即地块骰。
 *       占卜少女的「骰点 6 得金币」与风水师口径完全一致，直接复用同一个钩子最自然。</li>
 *   <li>战斗骰（{@code ArenaBattle} 第一轮）也调了 {@code onDicePoint}（企划 L153「骰点包括星斗场第一轮骰点」），
 *       所以本被动同样会在星斗场第一轮骰出 6 时触发——这与风水师一致，属于「骰点」的通义。</li>
 * </ol>
 * <p>接线点：{@link EffectCards#onDicePoint}（本次扩展为同时服务 role_12 与 role_21）。</p>
 *
 * <h2>★ 「命定的结局」的实现方案 —— MobEffect（方案 A/C）</h2>
 *
 * <p>用一个自定义 MobEffect {@code DiceGameMod.DESTINED_ENDING}（{@code BuffEffect}，纯标记+计时器），
 * 与「吸血印记」{@code VAMPIRIC_BLOOD} 同构：事实判定只读效果在不在，时长交给原版 tick，
 * 星斗场内由 {@code ArenaFreeze} 续期（用户已确认接受）。不选 NBT + 到期时间，因为那要自己 tick 计时、
 * 还要在 {@code ArenaFreeze} 里单独续期，重复造轮子。</p>
 *
 * <h2>★ 受伤害 +10% 的接入点 —— {@code ArenaBattle.computeDamage}</h2>
 *
 * <p>守方（被施加者）是 {@code st.defEntity} 时，若其身上有「命定的结局」，把
 * {@link #DESTINED_ENDING_DAMAGE_BONUS 10%} 乘进独立乘数 {@code st.damageMultiplier}。
 * 与中华娘「运功」加攻（攻方）、锦鲤「龙鳞」减伤（守方）并联同一套乘数机制。
 * 接线点在 {@code ArenaBattle#computeDamage}（见该方法内 role_12 注释块）。</p>
 *
 * <h2>★ 死亡给击杀者「星愿之力」</h2>
 *
 * <p>监听 {@code LivingDeathEvent}（{@link com.besson.dice_game.event.FortuneTellerPassiveEvents}）：
 * 死者身上有「命定的结局」→ 取 {@code event.getSource().getEntity()} 为击杀者 →
 * 若击杀者是玩家，发一张 {@code CardDefs.NS + "wish"}（星愿之力）。
 * 选 LivingDeathEvent 而非 {@code ArenaKillReward} 的原因：前者也覆盖非星斗伤害造成的死亡，
 * 且能拿到 {@code getSource().getEntity()} 的击杀归因，与「死亡后给予击杀者」字面对齐。
 * 发牌走 {@link EffectCards#giveCard}（内部派发筹码 S2「获得新卡牌」，与其它发牌口径一致）。</p>
 *
 * <h2>冷却</h2>
 *
 * <p>文案 L47「技能卡主动技能默认冷却120s」，占卜少女不在例外名单 → {@code Skills.cooldownOf(12)} = 120s。</p>
 */
public final class FortuneTellerSkillAdapter implements RoleSkill {

    /** 占卜少女在 {@code RoleCards.NAMES} 里的编号（<b>1 起算</b>）= role_12 → index 11。 */
    public static final int ROLE_FORTUNE_TELLER = 12;

    /** 「命定的结局」持续秒数（文案 90s）。 */
    public static final int DESTINED_SECONDS = 90;

    /** 「命定的结局」期间星斗场最终伤害 +10%（文案 +10%）。 */
    public static final double DESTINED_ENDING_DAMAGE_BONUS = 0.10D;

    /** 被动：骰点 = 6 时获得的金币（文案 6 金币）。 */
    public static final int DICE_SIX_COINS = 6;

    /** 星愿之力效果牌的 id（文案「一张效果牌星愿之力」）。 */
    public static final String WISH_CARD = CardDefs.NS + "wish";

    @Override
    public boolean onActive(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        TargetRule rule = TargetRule.unlimited(TargetSessions.KIND_ANY, (sp, target) -> true);
        if (TargetScopes.collect(player, rule).isEmpty()) {
            PacketDistributor.sendToPlayer(player, NoticePayload.key(
                    "notice.dice_game.no_target_nearby", 0xFFFF7A7A));
            // 已实装但条件不满足 → 返回 true（不弹「尚未实装」），与仓鼠球/小狐狸一致。
            return true;
        }
        TargetSessions.request(player, com.besson.dice_game.data.Lang.t("text.dice_game.pick_target.fortune_teller"),
                rule, "role:" + ROLE_FORTUNE_TELLER, (caster, target) -> apply(caster, target));
        return true;
    }

    /**
     * 选完目标的结算（异步回调）。
     *
     * <p>潜能：施加「命定的结局」（替换主动，不再给悬赏/标记）；
     * 普通：施加 90s 悬赏 + 1 层标记。冷却只在真正结算后写。</p>
     */
    private static void apply(ServerPlayer owner, LivingEntity target) {
        if (owner == null || target == null || !target.isAlive()) {
            return;
        }
        boolean potential = RoleState.potential(owner);
        if (potential) {
            // 潜能：主动技能「变为」施加 90s 命定的结局（替换，不再给悬赏 + 标记）。
            applyDestinedEnding(target, DESTINED_SECONDS);
        } else {
            // 普通：90s 悬赏 + 1 层标记。
            Bounty.apply(target, DESTINED_SECONDS);
            Marks.add(owner, target, 1);
        }

        // 筹码「释放技能」阶段——排在 startCooldown 之前（潮涌引擎要减刚挂上的冷却）。
        ChipEngine.dispatchSkillCast(owner, null);

        // 效果已落地 → 写主动冷却（120s）。
        int cd = Math.max(1, Skills.cooldownOf(ROLE_FORTUNE_TELLER));
        RoleSkills.startCooldown(owner, cd * 20, cd * 20);

        DiceGameMod.LOGGER.info("[技能] 占卜少女 {} 对 {} 施加{}（潜能={}，冷却 {}s）",
                owner.getName().getString(), target.getName().getString(),
                potential ? "命定的结局" : "悬赏+1标记", potential, cd);
    }

    /**
     * 对目标施加「命定的结局」状态（{@code DESTINED_ENDING} MobEffect，{@code seconds} 秒）。
     *
     * <p>先移除再挂，避免 {@code addEffect} 的 merge 保留更短/更长的旧时长（与 {@link Bounty#apply} 同处理）。</p>
     */
    public static void applyDestinedEnding(LivingEntity target, int seconds) {
        if (target == null) {
            return;
        }
        int ticks = Math.max(1, seconds * 20);
        target.removeEffect(DiceGameMod.DESTINED_ENDING);
        target.addEffect(new MobEffectInstance(DiceGameMod.DESTINED_ENDING, ticks, 0, false, true, true));
    }

    /** 目标身上是否挂着「命定的结局」。 */
    public static boolean hasDestinedEnding(LivingEntity entity) {
        return entity != null && entity.hasEffect(DiceGameMod.DESTINED_ENDING);
    }

    /**
     * 守方受到的星斗场最终伤害乘数加成（伤害 +10%）。
     *
     * <p>读取点：{@code ArenaBattle#computeDamage}。返回 {@code damageMultiplier} 该乘的因子
     * （有命定的结局 = {@code 1.1}，没有 = {@code 1.0}）。只读效果在不在，不看剩余时长。</p>
     */
    public static double destinedEndingDamageMultiplier(LivingEntity defender) {
        return hasDestinedEnding(defender) ? (1.0D + DESTINED_ENDING_DAMAGE_BONUS) : 1.0D;
    }

    /** 这个玩家当前装备的是不是占卜少女（role_12）的技能卡（1 起算口径）。 */
    public static boolean isFortuneTeller(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_FORTUNE_TELLER;
    }

    /**
     * 被动：骰点点数为 6 时由玩家获得 6 金币（受赏金加成）。
     *
     * <p>调用点：{@code dice/DiceItem}（地块骰结算，点数为 6 时）。</p>
     *
     * <p><b>★ 2026-11-21 修复</b>：调用点是"所有玩家骰 6"，本方法<b>必须自己判角色</b>。
     * 之前只判 {@code player == null}，导致全服每个玩家骰 6 都白拿 6 金币（占卜少女的被动
     * 变成了公共被动）。用户口径：「只有自身地块骰为 6 时自己才获得，和其他人无关」。</p>
     */
    public static void onDiceSix(ServerPlayer player) {
        if (!isFortuneTeller(player)) {
            return;
        }
        int base = DICE_SIX_COINS;
        // 任务 B：技能产币入口——「技能获取的金币享受赏金加成」未解锁时原额发放。
        int coins = BountyFormula.skillCoinsEnabled(player)
                ? BountyFormula.apply(player, base) : base;
        Coins.add(player, coins);
        DiceGameMod.LOGGER.info("[占卜少女] {} 骰点 6 获得 {} 金币（赏金加成后）",
                player.getName().getString(), coins);
    }
}
