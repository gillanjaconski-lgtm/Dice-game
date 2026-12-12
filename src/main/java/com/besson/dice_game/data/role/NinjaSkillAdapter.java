package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.affix.AffixComponent;
import com.besson.dice_game.card.EffectCards;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.RoleSeals;
import com.besson.dice_game.data.RoleState;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * role_03 忍者：三层技能全实装（2026-11-17）。
 *
 * <h2>文案</h2>
 *
 * <p>{@code 用户素材文件\星光竞技场材质记录\角色卡\角色升级文案.txt:158-161}：</p>
 *
 * <pre>
 * 忍者：
 * 主动：重置效果牌冷却。
 * 被动：每使用3次效果牌，返还最后使用的效果牌。
 * 潜能突破：触发被动技能时重置主动技能冷却并使自身效果牌造成的伤害永久+1（数据记入技能卡）
 * </pre>
 *
 * <p><b>冷却</b>：文案 L47「技能卡主动技能默认冷却120s」，忍者不在例外名单
 * （枪匠 / 老板娘 90s、清扫机器人 150s）→ {@code Skills.cooldownOf(3)} = <b>120s</b>。</p>
 *
 * <h2>主动：重置效果牌冷却</h2>
 *
 * <p>效果牌冷却走原版 {@code ItemCooldowns}（{@code card/EffectCards.java:160}
 * {@code startCooldown} 给<b>所有</b>效果牌一起挂），所以「重置」= 对每个效果牌物品
 * 各调一次 {@code removeCooldown}，这正是 {@link EffectCards#clearCooldown} 的实现
 * （{@code card/EffectCards.java:225}，吉星高照 / 支援口香糖 / 命运的指引共用同一个出口）。
 * 语义完全对得上，直接复用，不另写一份。</p>
 *
 * <p><b>顺序</b>：先清牌冷却、再派发筹码 S2、最后写技能冷却 —— 与
 * {@code NunSkillAdapter} / {@code LandladySkillAdapter} 一致（筹码
 * 「潮涌引擎」的 S2 分支会再清一次牌冷却、并给「刚挂上的技能冷却」打折，
 * 派发必须在 {@code startCooldown} <b>之前</b>，见 {@code ChipAbilities} 565 行注释）。</p>
 *
 * <h2>被动：每使用 3 次效果牌，返还最后使用的效果牌</h2>
 *
 * <h3>接线点</h3>
 *
 * <p>接在 {@code card/EffectCards.java} 的 {@code commitUse(player, stack)} <b>末尾</b>。
 * 这是全项目唯一的「效果牌真的被用掉」汇合点：</p>
 *
 * <ul>
 *   <li>被冷却挡住（{@code EffectCards.java:100} 早退）→ 不进 {@code commitUse}，不计数；</li>
 *   <li>牌表里没这张牌 / 没瞄准目标（{@code apply} 返回 false）→ 不进 {@code commitUse}，不计数；</li>
 *   <li>需要选目标的牌，玩家取消或超时 → 回调不触发，不进 {@code commitUse}，不计数；</li>
 *   <li>只有「选完确认、牌真的被扣掉」才进 {@code commitUse} → 计数 +1。</li>
 * </ul>
 *
 * <p>换句话说 {@code commitUse} 的语义就是「这张牌真的用掉了」，与文案的
 * 「每使用 3 次」同口径，不需要再自己判一次「是否被拦截」。</p>
 *
 * <h3>★ 「最后使用的效果牌 id」为什么<b>不需要</b>存字符串</h3>
 *
 * <p>本批要解决的唯一结构性问题：{@link RoleSeals} 只存 {@code Map<String, Integer>}
 * （只能存 int），而「卡牌 id」是字符串（{@code "dice_game:feast"}）。四个候选方案：</p>
 *
 * <table border="1">
 *   <caption>候选方案对比</caption>
 *   <tr><th>方案</th><th>做法</th><th>结论</th></tr>
 *   <tr><td>A</td><td>给印记组件加一条 {@code Map<String,String>} 旁路</td>
 *       <td>通用，但要<b>新增一个 DataComponent</b>（协议面变大），为一个字符串付这个代价不划算</td></tr>
 *   <tr><td>B</td><td>卡牌 id 取 hash 存 int</td><td>hash 会碰撞 → 返还错的牌，不可接受</td></tr>
 *   <tr><td>C</td><td>存 {@code CardDefs.ALL} 里的下标</td><td>卡表顺序一变（加/删/附属卡注册顺序）就错，脆弱</td></tr>
 *   <tr><td>D</td><td>内存 {@code Map<UUID,String>}，不持久化</td><td>玩家下线丢 id，可接受但多一份无主状态</td></tr>
 *   <tr><td><b>E（本实装）</b></td><td><b>不存 id：触发被动的那一次使用，其「最后使用的牌」恒等于当前这张牌</b></td>
 *       <td><b>零存储、零碰撞、零顺序依赖、跨会话天然正确</b></td></tr>
 * </table>
 *
 * <p><b>为什么 E 成立</b>：被动在「第 3 次使用」的那一刻触发，而「最后使用的效果牌」
 * 在第 3 次使用发生的<b>这一刻</b>就是这张正在结算的牌本身 —— 所以返还对象可以直接取
 * 调用方传进来的 {@code cardId}，不需要任何持久化，也不需要内存 Map。
 * 玩家用了 2 次就下线、重登后再用 1 次：计数（0..2）存在技能卡上不会丢，
 * 第 3 次照样返还<b>那一次用的牌</b>，语义与文案一致。</p>
 *
 * <p>⚠ 唯一需要「存字符串」的语义是「返还<b>上一次</b>用的牌（不是这一次）」——
 * 那才需要方案 A。文案写的是「返还最后使用的效果牌」，在触发瞬间就是当前这张，
 * 所以本实装按 E 落地。<b>若用户要改成「返还第 2 张」，需要新增
 * {@code ROLE_SEALS_TEXT} 组件，届时只改本类一个方法即可。</b></p>
 *
 * <h3>计数存哪儿</h3>
 *
 * <p>存<b>技能卡</b>的印记组件（{@link RoleSeals#KEY_NINJA_CARD_USES}，值域 0..2），
 * 与文案对潜能的明确要求「数据记入技能卡」保持同一套口径。于是：</p>
 *
 * <ul>
 *   <li>取下忍者卡 → 计数冻结在卡上，换上别的角色卡读不到（{@code RoleSeals.get} 读当前装备卡）；</li>
 *   <li>卡装回来 → 从原值继续，不丢进度；</li>
 *   <li>卡交易给别人 → 进度跟着卡走（印记系统的既定口径）。</li>
 * </ul>
 *
 * <h2>潜能：触发被动时 ① 重置主动冷却 ② 效果牌伤害永久 +1</h2>
 *
 * <p>① 重置主动冷却 = {@link RoleSkills#clearCooldown}（删 {@code dice_game_skill_cd} + 推包给客户端表盘）。
 * 主动没在冷却时调用也无副作用，所以不额外判「是否在冷却中」。</p>
 *
 * <p>② 伤害 +1 记在技能卡的 {@link RoleSeals#KEY_NINJA_DMG_BONUS} 上，上限
 * {@link #DMG_BONUS_CAP}（防脏数据；文案没说上限）。读取点在
 * {@code chip/ChipHooks#cardDamage} —— 那是<b>效果牌伤害的唯一出口</b>
 * （{@code EffectCards.hit} → {@code ChipHooks.cardDamage}），所以只加在效果牌上，
 * 战斗牌 / 技能伤害 / 星斗场决斗伤害都拿不到，与文案「自身效果牌造成的伤害」精确对应。</p>
 *
 * <p>⚠ 读取点<b>额外用 {@link #isNinja} 判一次角色</b>：印记是「卡上的键」，
 * 正常只有忍者卡会有这个键，但加一道角色判定可以防止「别的卡被复制带过来」时
 * 把 +N 泄露给非忍者角色。</p>
 */
public final class NinjaSkillAdapter implements RoleSkill {

    /** 忍者在 {@code RoleCards.NAMES} 里的编号（<b>1 起算</b>），与 {@code Skills} 的配置键同源 */
    public static final int ROLE_NINJA = 3;

    /** 文案：「每使用3次效果牌」→ 每 3 次触发一次返还 */
    public static final int USES_PER_RETURN = 3;

    /** 潜能：每次触发被动，效果牌伤害永久 +1 */
    public static final int DMG_BONUS_PER_TRIGGER = 1;

    /** 潜能伤害加成的上限（文案没写上限，这是防脏数据的硬闸，不是语义上限） */
    public static final int DMG_BONUS_CAP = 99;

    @Override
    public boolean onActive(ServerPlayer player) {
        // ① 重置效果牌冷却：所有效果牌共用一套原版 ItemCooldowns，
        //    所以这里要逐张 removeCooldown —— 直接复用既有出口，别另写一份。
        EffectCards.clearCooldown(player);

        // ② 筹码 S2「释放技能」阶段（特斯拉线圈 / 潮涌引擎等）。
        //    必须排在 startCooldown 之前：潮涌引擎要减「本次技能刚挂上的冷却」，
        //    顺序反了它就减不到（见 ChipAbilities 565 行注释与 GunsmithSkillAdapter 的写法）。
        ChipEngine.dispatchSkillCast(player, null);

        // ③ 技能已经落地 → 写主动冷却（§162：确认生效才扣冷却）
        int cd = Math.max(1, Skills.cooldownOf(ROLE_NINJA));
        RoleSkills.startCooldown(player, cd * 20, cd * 20);

        DiceGameMod.LOGGER.info("[技能] 忍者 {} 主动：重置效果牌冷却（技能冷却 {}s）",
                player.getName().getString(), cd);
        return true;
    }

    // ------------------------------------------------------------------
    // 被动：每使用 3 次效果牌，返还最后使用的效果牌
    //   接线点：card/EffectCards.commitUse 末尾（唯一的「牌真的被用掉」汇合点）
    // ------------------------------------------------------------------

    /**
     * 用掉一张效果牌之后调用（由 {@code EffectCards.commitUse} 接线）。
     *
     * <p>计数 +1；满 {@link #USES_PER_RETURN} 次就返还<b>这一张</b>（见类注释「方案 E」），
     * 计数归零，并在潜能已突破时额外结算潜能的两种效果。</p>
     *
     * @param player 使用者
     * @param cardId 刚用掉的那张牌的<b>完整 id</b>（{@code "dice_game:feast"}）；
     *               空串 / null 直接忽略（拿不到牌就不该计数）
     */
    public static void onEffectCardUsed(ServerPlayer player, String cardId) {
        onEffectCardUsed(player, cardId, AffixComponent.EMPTY);
    }

    /**
     * 用掉一张效果牌之后调用（由 {@code EffectCards.commitUse} 接线）。
     *
     * <p>计数 +1；满 {@link #USES_PER_RETURN} 次就返还<b>这一张</b>（并保留清洗后的原卡词条），
     * 计数归零，并在潜能已突破时额外结算潜能的两种效果。</p>
     *
     * @param player    使用者
     * @param cardId    刚用掉的那张牌的<b>完整 id</b>（{@code "dice_game:feast"}）；空串 / null 直接忽略
     * @param cardAffix 清洗后的原卡词条组件
     */
    public static void onEffectCardUsed(ServerPlayer player, String cardId, AffixComponent cardAffix) {
        if (player == null || cardId == null || cardId.isEmpty() || !isNinja(player)) {
            return;
        }
        int uses = RoleSeals.get(player, RoleSeals.KEY_NINJA_CARD_USES) + 1;
        if (uses < USES_PER_RETURN) {
            // 还没到 3 次：只存进度（存技能卡，跨会话不丢）
            RoleSeals.set(player, RoleSeals.KEY_NINJA_CARD_USES, uses);
            return;
        }

        // ③ 次满了 → 先归零，再返还，避免「返还出来的牌被当成一次使用」之类的重入问题
        RoleSeals.set(player, RoleSeals.KEY_NINJA_CARD_USES, 0);
        // 返还「最后使用的效果牌」= 刚用掉的那一张，保留清洗后的原卡词条（背包满则掉脚下）
        EffectCards.giveCard(player, cardId, cardAffix);
        DiceGameMod.LOGGER.info("[忍者] {} 用满 {} 次效果牌，返还「{}」",
                player.getName().getString(), USES_PER_RETURN, cardId);

        if (!RoleState.potential(player)) {
            return;
        }
        // 潜能 ①：重置主动技能冷却（没在冷却时调用无副作用）
        RoleSkills.clearCooldown(player);
        // 潜能 ②：效果牌伤害永久 +1（记入技能卡）
        int bonus = RoleSeals.add(player, RoleSeals.KEY_NINJA_DMG_BONUS,
                DMG_BONUS_PER_TRIGGER, DMG_BONUS_CAP);
        DiceGameMod.LOGGER.info("[忍者] {} 潜能触发：主动冷却已重置，效果牌伤害永久 +{}（累计）",
                player.getName().getString(), bonus);
    }

    /**
     * 当前的效果牌伤害加成（{@link RoleSeals#KEY_NINJA_DMG_BONUS}，钳到
     * {@code [0, DMG_BONUS_CAP]}）。
     *
     * <p>读取点：{@code chip/ChipHooks#cardDamage}（效果牌伤害的唯一出口）。</p>
     *
     * <p>非忍者一律返回 0：印记虽然存在卡上，但这里再判一次角色，
     * 避免「别的角色卡被复制带上这个键」时把加成泄露出去。</p>
     */
    public static int damageBonus(ServerPlayer player) {
        if (!isNinja(player)) {
            return 0;
        }
        return Math.min(DMG_BONUS_CAP, RoleSeals.get(player, RoleSeals.KEY_NINJA_DMG_BONUS));
    }

    /** 这个玩家当前装备的是不是忍者（role_03）的技能卡。 */
    public static boolean isNinja(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_NINJA;
    }

    /** 印记里累计用了几次（0..{@code USES_PER_RETURN - 1}）；调试 / 文案用。 */
    public static int uses(ServerPlayer player) {
        if (!isNinja(player)) {
            return 0;
        }
        return RoleSeals.get(player, RoleSeals.KEY_NINJA_CARD_USES);
    }

    /** 卡牌 id → 显示名（找不到就退回 path 部分），只用于提示文案。 */
    private static String cardName(String cardId) {
        var def = com.besson.dice_game.card.CardDefs.byId(cardId);
        if (def == null) {
            return com.besson.dice_game.card.CardDef.pathOf(cardId);
        }
        String name = def.cn();
        return name == null || name.isEmpty() ? com.besson.dice_game.card.CardDef.pathOf(cardId) : name;
    }
}
