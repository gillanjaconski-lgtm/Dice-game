package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.CardDefs;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.card.EffectCards;
import com.besson.dice_game.chip.ChipCooldowns;
import com.besson.dice_game.chip.ChipHooks;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.RoleSeals;
import com.besson.dice_game.data.RoleState;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/**
 * role_19 调查员：三层技能实装（2026-11-19）。
 *
 * <h2>文案与实际实现（用户已确认，按实现为准）</h2>
 *
 * <p>原文件 {@code 角色升级文案.txt:96-99}（<b>已按实际效果更新</b>）：</p>
 *
 * <pre>
 * 调查员：
 * 主动：获得一张"标记书页"，背包内所有效果牌射程+16，持续60s；期间再次开启刷新持续时间。
 * 被动：有玩家触发事件时使自身获得一张"标记书页"。
 * 潜能突破：使用伤害类效果牌命中带"标记"的目标时，清除该效果牌冷却并积累1层印记；
 *           印记满9层时清空并进入90秒冷却。
 * </pre>
 *
 * <h2>★ 复用已有底座，不重造</h2>
 *
 * <table border="1">
 *   <caption>已有基础 → 本类怎么用</caption>
 *   <tr><th>已有</th><th>位置</th><th>本类用法</th></tr>
 *   <tr><td>「标记书页」= 效果牌 {@code tome}（活体书页）</td>
 *       <td>{@code CardEffects} register("tome",...)</td>
 *       <td>{@link EffectCards#giveCard} 发 {@code CardDefs.NS + "tome"}</td></tr>
 *   <tr><td>调查员层数（印记）</td>
 *       <td>{@link RoleSeals#investigatorLayers} / {@link RoleSeals#setInvestigatorLayers}</td>
 *       <td>潜能命中时读写</td></tr>
 *   <tr><td>射程加成入口</td>
 *       <td>{@link ChipHooks#cardRangeBonus}</td>
 *       <td>主动射程 +16 由 {@link InvestigatorRangeState} 挂在那一处</td></tr>
 *   <tr><td>自适应弹匣参照</td>
 *       <td>{@code ChipAbilities} register("mark_magazine", S4E_POST, ...)</td>
 *       <td>潜能照抄「命中带标记目标」的判据，但层数用调查员层数、冷却 90s</td></tr>
 * </table>
 *
 * <h2>★ 潜能为什么不注册进 {@code ChipAbilities} 的 S4E_POST</h2>
 *
 * <p><b>核实结论</b>：{@code ChipEngine#run} 遍历 {@code ChipAbilities.of(phase)} 时，
 * 会先判 {@code if (!ctx.has(binding.chipId())) continue;} —— 而 {@code ChipContext#has}
 * 的实现是 {@code ChipLoadout.equippedIds(player).contains(chipId)}，即
 * <b>「玩家有没有装这条筹码」</b>。所以往 {@code ChipAbilities} 注册一个
 * {@code "investigator_potential"} 的 S4E_POST 绑定，只要玩家没装同名筹码
 * （它不是筹码，永远装不上）就<b>永远不会被派发</b>。</p>
 *
 * <p>因此潜能改接在<b>效果牌伤害的唯一出口</b> {@link ChipHooks#cardDamage}
 * （{@code EffectCards#hit} → 这里）。那里已经握有 {@code cardId / dealt / preMark}
 * 三个潜能需要的量，且只对「效果牌造成的伤害」触发 —— 正好是文案「使用伤害类效果牌命中」。
 * 接线见 {@link #onCardDamage}。</p>
 *
 * <h2>★ 潜能冷却语义（对照 mark_magazine 的旧 bug）</h2>
 *
 * <p>文案「9 层前无冷却，满 9 层清空并进 90s 冷却」。</p>
 *
 * <ul>
 *   <li><b>冷却门</b>：{@link ChipCooldowns#ready} 在这套代码里是<b>只查不写</b>
 *       （{@code remain(...) <= 0}），不会像旧 {@code ready(player, id, ticks)} 那样当场进冷却。
 *       所以把它当最外层门是安全的：「90s 冷却中 → 整个潜能不触发（连 +1 都不加）」，
 *       冷却结束后恢复「每次命中 +1」。</li>
 *   <li><b>9 层前</b>：每次命中 → 清牌冷却 + 调查员层数 +1，<b>不进冷却</b>。</li>
 *   <li><b>满 9 层</b>：清空层数（写 0）+ {@link ChipCooldowns#start} 90s。</li>
 * </ul>
 *
 * <p>冷却键用 {@code "investigator_potential"}（只是 {@link ChipCooldowns} 的 NBT 键，
 * 不是筹码 id，不参与筹码装备判定）。</p>
 */
public final class InvestigatorSkillAdapter implements RoleSkill {

    /** 调查员在 {@code RoleCards.NAMES} 里的编号（<b>1 起算</b>），与 {@code Skills} 的配置键同源。 */
    public static final int ROLE_INVESTIGATOR = 19;   // 1 起算文案编号

    /** 主动射程加成（格）。 */
    public static final int ACTIVE_RANGE_BONUS = 16;
    /** 主动射程持续 tick（60s）。 */
    public static final int ACTIVE_RANGE_TICKS = 60 * 20;

    /** 潜能：印记满 9 层清空进冷却，冷却 90s。 */
    public static final int POTENTIAL_MAX_LAYERS = 9;
    public static final int POTENTIAL_COOLDOWN_TICKS = 90 * 20;

    /** 潜能自身冷却的 {@link ChipCooldowns} 键（非筹码 id，仅作 NBT 冷却键）。 */
    private static final String POTENTIAL_CD_KEY = "investigator_potential";

    // ==================================================================
    // 主动：获得一张「标记书页」(tome) + 射程 +16 持续 60s（可刷新）
    // ==================================================================

    @Override
    public boolean onActive(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        // ① 获得一张「标记书页」（就是效果牌 tome / 活体书页）。
        EffectCards.giveCard(player, CardDefs.NS + "tome");

        // ② 射程 +16 持续 60s（不叠加、再开刷新）。
        //    状态存玩家 NBT 到期 tick，实际加成在 ChipHooks#cardRangeBonus 读取。
        InvestigatorRangeState.grant(player, ACTIVE_RANGE_TICKS);

        // 筹码「释放技能」阶段——排在 startCooldown 之前（潮涌引擎要减刚挂上的冷却）。
        // 主动无单体目标（发牌 + 自身射程），target 传 null。
        ChipEngine.dispatchSkillCast(player, null);

        // ③ 写主动冷却（120s，与其他技能卡一致走 RoleSkills.startCooldown）。
        //    文案 L47：技能卡主动默认 120s；调查员不在例外名单 → Skills.cooldownOf(19) = 120。
        int cd = Math.max(1, Skills.cooldownOf(ROLE_INVESTIGATOR));
        RoleSkills.startCooldown(player, cd * 20, cd * 20);

        DiceGameMod.LOGGER.info("[技能] 调查员 {} 主动：获得「标记书页」+ 射程 +{}（{}s，可刷新，冷却 {}s）",
                player.getName().getString(), ACTIVE_RANGE_BONUS, ACTIVE_RANGE_TICKS / 20, cd);
        return true;
    }

    // ==================================================================
    // 被动：任何玩家触发事件 → 装调查员卡的玩家得一张「标记书页」
    //   接线点：event/TileEvents#trigger / #triggerType（有实际触发时）
    // ==================================================================

    /**
     * 事件真正触发后，给<b>所有在线、装调查员卡</b>的玩家各发一张「标记书页」。
     *
     * <p>由 {@code TileEvents#trigger} / {@code #triggerType} 在「已实装事件被 apply 之后」
     * 调用，<b>无频率限制</b>（用户确认：每次触发都发）。</p>
     *
     * @param players 服务端在线玩家列表（调用方传入 {@code getPlayerList().getPlayers()}）
     */
    public static void onTileEventTriggered(java.util.List<ServerPlayer> players) {
        if (players == null || players.isEmpty()) {
            return;
        }
        for (ServerPlayer p : players) {
            if (isInvestigator(p)) {
                EffectCards.giveCard(p, CardDefs.NS + "tome");
            }
        }
    }

    // ==================================================================
    // 潜能：伤害类效果牌命中带标记目标 → 清牌冷却 + 调查员层数 +1；
    //       满 9 层清空并进 90s 冷却
    //   接线点：ChipHooks#cardDamage（效果牌伤害唯一出口）
    // ==================================================================

    /**
     * 一张效果牌命中并结算完伤害之后，结算调查员潜能（由 {@link ChipHooks#cardDamage} 调用）。
     *
     * <p>前置条件（全部满足才触发，对应文案「使用伤害类效果牌命中带标记的目标」）：</p>
     *
     * <ol>
     *   <li>伤害 &gt; 0 且 {@code cardId != null}（是「伤害类效果牌」而不是技能/决斗伤害）；</li>
     *   <li>目标原本就带标记 {@code preMarkLayers > 0}（读「本次施加标记之前」的快照，
     *       与 {@code mark_magazine} 同口径 —— 否则会被本张牌自己施加的标记骗过）；</li>
     *   <li>玩家装调查员卡（{@link #isInvestigator}）；</li>
     *   <li>潜能未突破则不触发（文案把这条归入「潜能突破」）。</li>
     * </ol>
     *
     * <p>冷却门 {@link ChipCooldowns#ready}（只查不写）放在最外层：90s 冷却中整个潜能不触发
     * （连 +1 都不加）；不冷却时每次命中 +1、清牌冷却，攒到 9 就清空进冷却。</p>
     *
     * @param player        造成伤害的玩家
     * @param target        被打的目标（仅用于日志，判据已由调用方取好 preMark）
     * @param cardId        造成伤害的效果牌 id（null = 非效果牌路径，直接跳过）
     * @param postDamage    本次实际扣血量
     * @param preMarkLayers 伤害落地<b>之前</b>目标的标记层数
     */
    public static void onCardDamage(ServerPlayer player, LivingEntity target, String cardId,
                                    int postDamage, int preMarkLayers) {
        if (player == null || cardId == null || postDamage <= 0) {
            return;
        }
        if (preMarkLayers <= 0) {
            return;               // 目标原本没标记 → 不触发
        }
        if (!isInvestigator(player)) {
            return;
        }
        if (!RoleState.potential(player)) {
            return;               // 潜能未突破
        }
        // 冷却门（只查不写）：90s 冷却中整个潜能不触发。
        if (!ChipCooldowns.ready(player, POTENTIAL_CD_KEY)) {
            return;
        }
        // 闸门（只查不写）：本 tick 已被更高/同优先级占 → 潜能不触发（不加层、不清冷却）。
        if (!ChipHooks.canTakeReset(player, POTENTIAL_CD_KEY)) {
            return;
        }
        int cur = RoleSeals.investigatorPotentialLayers(player);
        int next = cur + 1;
        // 清牌冷却（= 自适应弹匣的「清牌冷却」效果）。
        ChipHooks.clearCardCooldown(player, POTENTIAL_CD_KEY);
        if (next >= POTENTIAL_MAX_LAYERS) {
            // 满 9 层：清空 + 进 90s 冷却。
            RoleSeals.setInvestigatorPotentialLayers(player, 0);
            ChipCooldowns.start(player, POTENTIAL_CD_KEY, POTENTIAL_COOLDOWN_TICKS);
            DiceGameMod.LOGGER.info("[技能] 调查员 {} 潜能：印记满 {} 层 → 清空并进入 {}s 冷却",
                    player.getName().getString(), POTENTIAL_MAX_LAYERS, POTENTIAL_COOLDOWN_TICKS / 20);
        } else {
            RoleSeals.setInvestigatorPotentialLayers(player, next);
            DiceGameMod.LOGGER.info("[技能] 调查员 {} 潜能：命中带标记目标（{}），清牌冷却 + 印记 {}→{}",
                    player.getName().getString(),
                    target == null ? "?" : target.getName().getString(), cur, next);
        }
    }

    // ==================================================================
    // 判定
    // ==================================================================

    /** 这个玩家当前装备的是不是调查员（role_19）的技能卡。 */
    public static boolean isInvestigator(ServerPlayer player) {
        return player != null && EffectCards.holdsInvestigator(player);
    }
}
