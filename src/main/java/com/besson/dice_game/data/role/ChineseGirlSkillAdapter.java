package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.chip.layer.ChipLayerSync;
import com.besson.dice_game.combat.CombatCooldowns;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.RoleSeals;
import com.besson.dice_game.data.RoleState;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * role_11 中华娘：三层技能 + 双印记（休养生息 / 运功）全实装（2026-11-17）。
 *
 * <h2>文案</h2>
 *
 * <p>{@code 用户素材文件\星光竞技场材质记录\角色卡\角色升级文案.txt:147-151}：</p>
 *
 * <pre>
 * 中华娘：
 * 主动：恢复最大生命的30%，将当前"休养生息"层数等量转化为"运功"。
 * 被动：选择放过目标时获得一层"休养生息"，上限5层。发起的决斗结束时减少1层。
 *      若此时层数为满，则战斗结束时减少的层数改为3层，对自身6米内生物造成相当于此次星斗场伤害80%的星斗伤害。
 * 潜能突破：被处于决斗冷却的目标攻击时，立刻重置该目标的决斗冷却。
 * "运功"：决斗结束后减少一层，决斗造成的最终伤害额外增加10%*（休养生息层数）的数值。
 * </pre>
 *
 * <p><b>冷却</b>：文案 L47「技能卡主动技能默认冷却120s」，中华娘不在例外名单
 * （枪匠 / 老板娘 90s、清扫机器人 150s）→ {@code Skills.cooldownOf(11)} = <b>120s</b>。</p>
 *
 * <h2>两个印记</h2>
 *
 * <ul>
 *   <li><b>「休养生息」</b>{@link RoleSeals#KEY_REST}——上限 {@value RoleSeals#REST_CAP}，
 *       <b>放过</b>目标 +1 层（{@link #onSpare} 由 {@code CombatServerHandler} 派发）、
 *       <b>发起的决斗结束</b>时结算（{@link #onDuelEnd}）。</li>
 *   <li><b>「运功」</b>{@link RoleSeals#KEY_YUNGONG}——主动把「休养生息」等量转化而来；
 *       决斗结束 -1 层；决斗最终伤害额外 +10% × 层数。</li>
 * </ul>
 *
 * <h2>★ 主动：恢复 30% 最大生命 + 休养生息 → 运功</h2>
 *
 * <p><b>恢复为什么用 {@code setHealth} 不用 {@code heal()}</b>：决斗中
 * {@code DuelHealGate#onHeal} 把 {@code LivingHealEvent} 压成 0、{@code ArenaFreeze#onHeal}
 * 直接 cancel，{@code heal()} 在决斗里等于无效。而主动技能随时可能在决斗里点。
 * 故直接 {@code setHealth(min(max, current + max*0.3))}（与吸血鬼吸血 / 不死图腾同一处理），
 * 恢复量 {@code ceil(maxHealth * 0.30)}，不超上限，不回溢成疗愈层数。</p>
 *
 * <p><b>转化</b>：把当前「休养生息」层数 <b>等量</b>加到「运功」上，然后「休养生息」清零。
 * 例如：休养生息 3 层 → 运功 +3，休养生息 = 0。</p>
 *
 * <h2>★ 被动②③：发起的决斗结束时的结算（关键）</h2>
 *
 * <p>在 {@link #onDuelEnd}（由 {@code ArenaBattle.end()} 直接调用，{@code dealtTotal} 传入）里做，
 * <b>只算发起方</b>（文案「发起的决斗结束时」= {@code ArenaBattle.player}）：</p>
 *
 * <ol>
 *   <li>读<b>决斗结束时</b>的休养生息层数 {@code rest}（= 进决斗时定格的那一份，因为决斗中它不会变）。</li>
 *   <li><b>满层</b>（{@code rest == REST_CAP}）：<b>减 3 层</b>（5 → 2），并对自身 6 米内生物造成
 *       <b>本场决斗总伤害 {@code dealtTotal} 的 80%</b> 的星斗伤害（AOE，排除自己 / 已死 / 已移除）。</li>
 *   <li><b>不满</b>：<b>减 1 层</b>（不低于 0），不触发 AOE。</li>
 *   <li>无论满不满，「运功」都 <b>减 1 层</b>（不低于 0）。</li>
 * </ol>
 *
 * <h2>★ 运功加成：+10% × 运功层数（决斗开始定格）</h2>
 *
 * <p>文案写「10%×（休养生息层数）」，但主动把休养生息转成运功后休养生息必然归零，
 * 若按字面读「休养生息层数」则运功永远 0 加成 —— 与「运功：最终伤害额外增加 10%」自相矛盾。
 * 故实际语义是 <b>10% × 运功层数</b>（用户 2026-11-17 裁定采纳）。</p>
 *
 * <p><b>运功层数在 {@code ArenaStartEvent} 时定格</b>（用户 2026-11-17 裁定「所有技能卡都不能在决斗中开启」，
 * 故决斗中运功层数不会再变，定格即可，与「休养生息」同口径）。{@link #yungongBonus} 读定格值；
 * 快照缺失时回退实时读。读取点：{@code ArenaBattle.computeDamage}，乘进 {@code st.damageMultiplier}。</p>
 *
 * <h2>★ 潜能：被处于决斗冷却的目标攻击 → 重置该目标对我的冷却</h2>
 *
 * <p>触发点 {@code LivingDamageEvent.Pre}：A（中华娘，已突破）被 B 攻击，若
 * {@code CombatCooldowns.isCooling(B, A)}（B 对我 A 的冷却）为真 → {@code skip(B, A)} 重置。
 * 方向即「攻击者 B 对受害者 A 的冷却」。触发口在 {@link ChineseGirlPassiveEvents#onDamagePre}。</p>
 *
 * <p><b>「被攻击」判据</b>：只要 {@code LivingDamageEvent.Pre} 触发（伤害事件已发生）就算被攻击，
 * 即便随后被 {@code ArenaFreeze} / {@code ChipLethalGuard} cancel。潜能的语义是「被攻击」这一事件，
 * 不是「实际扣血」，所以不判伤害是否为 0 / 是否被 cancel。</p>
 */
public final class ChineseGirlSkillAdapter implements RoleSkill {

    /** 中华娘在 {@code RoleCards.NAMES} 里的编号（<b>1 起算</b>）。 */
    public static final int ROLE_CHINESE_GIRL = RoleSeals.ROLE_CHINESE_GIRL;

    /** 主动：恢复最大生命的比例（文案「30%」）。 */
    public static final double HEAL_RATIO = 0.30D;

    /** AOE 半径（文案「自身 6 米内」）。 */
    public static final double AOE_RADIUS = 6.0D;

    /** AOE 伤害比例（文案「此次星斗场伤害 80%」）。 */
    public static final double AOE_RATIO = 0.80D;

    @Override
    public boolean onActive(ServerPlayer player) {
        // ① 恢复最大生命的 30%（决斗中 heal() 被拦，用 setHealth）
        float max = player.getMaxHealth();
        float before = player.getHealth();
        int heal = (int) Math.ceil(max * HEAL_RATIO);
        float after = Math.min(max, before + heal);
        if (after > before) {
            player.setHealth(after);
            com.besson.dice_game.combat.ArenaStats.refreshHp(player);
            // 绕过 LivingHealEvent（用 setHealth）→ 补刷半血类属性加成
            com.besson.dice_game.combat.HalfHpAttribute.refresh(player);
        }

        // ② 休养生息 → 运功（等量转化，休养生息清零）
        int rest = RoleSeals.get(player, RoleSeals.KEY_REST);
        if (rest > 0) {
            RoleSeals.add(player, RoleSeals.KEY_YUNGONG, rest, RoleSeals.YUNGONG_CAP);
            RoleSeals.set(player, RoleSeals.KEY_REST, 0);
        }
        ChipLayerSync.push(player);

        // ③ 筹码 S2「释放技能」阶段（须在 startCooldown 之前）
        ChipEngine.dispatchSkillCast(player, null);

        // ④ 生效 → 写冷却
        int cd = Math.max(1, Skills.cooldownOf(ROLE_CHINESE_GIRL));
        RoleSkills.startCooldown(player, cd * 20, cd * 20);

        int yg = RoleSeals.get(player, RoleSeals.KEY_YUNGONG);
        DiceGameMod.LOGGER.info("[技能] 中华娘 {} 主动：恢复 {}（{} -> {}），休养生息 {}→运功，运功={}（冷却 {}s）",
                player.getName().getString(), (int) (after - before), before, after, rest, yg, cd);
        return true;
    }

    // ------------------------------------------------------------------
    // 被动①：选择放过目标 → +1 层「休养生息」（上限 5）
    //   接线点：CombatServerHandler 放过分支（S3_SPARE 同一时机）
    // ------------------------------------------------------------------

    /**
     * 玩家「放过」一个目标时调用（{@code CombatServerHandler} 放过分支）。
     *
     * <p>+1 层「休养生息」（上限 {@value RoleSeals#REST_CAP}），并推送 HUD。</p>
     */
    public static void onSpare(ServerPlayer player) {
        if (player == null || !isChineseGirl(player)) {
            return;
        }
        int now = RoleSeals.add(player, RoleSeals.KEY_REST, 1, RoleSeals.REST_CAP);
        ChipLayerSync.push(player);
        DiceGameMod.LOGGER.info("[中华娘] {} 放过目标，「休养生息」→ {} 层",
                player.getName().getString(), now);
    }

    // ------------------------------------------------------------------
    // 被动②③：发起的决斗结束时的结算（减层 + 满层 AOE）
    //   接线点：ArenaBattle.end()（dealtTotal 直接传入，复用致死轮延迟机制）
    // ------------------------------------------------------------------

    /**
     * 由 {@code ArenaBattle.end()} 调用。token 是本场决斗的唯一稳定标识。
     */
    public static void onDuelEnd(ServerPlayer player, int dealtTotal, java.util.UUID duelToken) {
        if (!isChineseGirl(player) || !ChineseGirlBurstScheduler.claimDuelEnd(player, duelToken)) {
            return;
        }
        int rest = RoleSeals.get(player, RoleSeals.KEY_REST);
        boolean full = rest >= RoleSeals.REST_CAP;
        int burstDamage = 0;

        if (full) {
            RoleSeals.add(player, RoleSeals.KEY_REST, -3, RoleSeals.REST_CAP);
            if (dealtTotal > 0) {
                burstDamage = Math.max(1, (int) Math.round(dealtTotal * AOE_RATIO));
            }
        } else if (rest > 0) {
            RoleSeals.add(player, RoleSeals.KEY_REST, -1, RoleSeals.REST_CAP);
        }

        if (RoleSeals.get(player, RoleSeals.KEY_YUNGONG) > 0) {
            RoleSeals.add(player, RoleSeals.KEY_YUNGONG, -1, Integer.MAX_VALUE);
        }
        player.getPersistentData().remove(ChineseGirlPassiveEvents.KEY_YUNGONG_SNAPSHOT);
        ChipLayerSync.push(player);
        if (burstDamage > 0) {
            ChineseGirlBurstScheduler.schedule(player, duelToken, burstDamage);
        }
        DiceGameMod.LOGGER.info("[中华娘] {} 决斗结束：休养生息 {}→{}（{}），运功 {} 层，本场伤害={}，延迟AOE={}",
                player.getName().getString(), rest, RoleSeals.get(player, RoleSeals.KEY_REST),
                full ? "满层-3" : "减1", RoleSeals.get(player, RoleSeals.KEY_YUNGONG),
                dealtTotal, burstDamage);
    }

    // ------------------------------------------------------------------
    // 「运功」加成：决斗最终伤害额外 +10% × 运功层数（实时读）
    // ------------------------------------------------------------------

    /**
     * 决斗最终伤害的独立乘数加成（{@code 10% × 运功层数}）。
     *
     * <p>读取点：{@code ArenaBattle.computeDamage}。<b>运功层数用「决斗开始定格」的值</b>
     * （{@link ChineseGirlPassiveEvents#KEY_YUNGONG_SNAPSHOT}）——用户 2026-11-17 裁定
     * 「所有技能卡都不能在决斗中开启」，故决斗中运功层数不会再变，定格即可。
     * 若快照缺失（非经 ArenaStartEvent 的路径 / 老存档）回退到实时读。</p>
     *
     * <p>返回 {@code 0.10 * 层数}（可叠加，无上限），调用方按 {@code st.damageMultiplier *= (1 + this)}
     * 使用（独立乘数，与锦鲤减伤并联）。非中华娘一律返回 0。</p>
     */
    public static double yungongBonus(ServerPlayer player) {
        if (!isChineseGirl(player)) {
            return 0.0D;
        }
        int layers = player.getPersistentData().getInt(ChineseGirlPassiveEvents.KEY_YUNGONG_SNAPSHOT);
        if (layers <= 0) {
            // 快照缺失时的回退：实时读卡上的运功层数（正常情况下决斗中二者相等）
            layers = RoleSeals.get(player, RoleSeals.KEY_YUNGONG);
        }
        return layers * RoleSeals.YUNGONG_PER_LAYER;
    }

    // ------------------------------------------------------------------
    // 被动①补充：休养生息层数 > 0 时，攻击力 +2、护甲值 +2
    //   读取点：ArenaBattle#applyChipBuffs（实战结算）与 ArenaBattle#panelStats（星斗场面板预览），
    //   两处共用本方法，保证实战与面板预览口径一致。
    // ------------------------------------------------------------------

    /** 「休养生息」层数 > 0 时提供的固定攻击力加成。 */
    public static final int REST_ATK_BONUS = 2;

    /** 「休养生息」层数 > 0 时提供的固定护甲值加成。 */
    public static final int REST_ARMOR_BONUS = 2;

    /**
     * 「休养生息」层数是否 > 0（决定 +2 攻 / +2 甲是否生效）。
     *
     * <p>非中华娘一律 false。</p>
     */
    public static boolean hasRestLayers(ServerPlayer player) {
        return isChineseGirl(player) && RoleSeals.get(player, RoleSeals.KEY_REST) > 0;
    }

    /**
     * 「休养生息」层数 > 0 时的攻击力加成（层数 1~5 都是固定 +2，不随层数叠加）。
     *
     * <p>文案：「休养生息层数＞0时，攻击力+2，护甲值+2。」</p>
     */
    public static int restAtkBonus(ServerPlayer player) {
        return hasRestLayers(player) ? REST_ATK_BONUS : 0;
    }

    /** 「休养生息」层数 > 0 时的护甲值加成（固定 +2）。 */
    public static int restArmorBonus(ServerPlayer player) {
        return hasRestLayers(player) ? REST_ARMOR_BONUS : 0;
    }

    /** 这个玩家当前装备的是不是中华娘（role_11）的技能卡。 */
    public static boolean isChineseGirl(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_CHINESE_GIRL;
    }
}
