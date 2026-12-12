package com.besson.dice_game.data.role;

import com.besson.dice_game.util.Notify;

import java.util.ArrayList;
import java.util.List;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.CardItem;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.combat.TargetRule;
import com.besson.dice_game.combat.TargetScopes;
import com.besson.dice_game.combat.TargetSessions;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.mobeffect.Bounty;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * role_16 黑市掌权人：三层技能实装（2026-11-18）。
 *
 * <h2>文案（{@code 角色升级文案.txt:73-76}，<b>以文件为准</b>）</h2>
 * <pre>
 * 黑市掌权人：
 * 主动：选择自身的1~3张卡牌，选择一位玩家，将选择的卡牌放至该玩家的商店内，且售价固定为2，
 *      并使其下次骰点的最终随机地块必定为商店。
 * 被动：使其他玩家获得卡牌时获得1层赏金。自身每有6赏金层数，攻击力+1，护甲值+1。
 * 潜能突破：进入决斗（不论攻守）时，对对方施加60s"悬赏"buff，冷却120s。
 *          若攻方持有"悬赏"buff，则此次战斗将进行反击。
 * </pre>
 *
 * <h2>三层拆解与落点</h2>
 * <table border="1">
 *   <caption>层级 → 实现</caption>
 *   <tr><th>层</th><th>效果</th><th>落点</th></tr>
 *   <tr><td>被动①</td><td>使别人获得卡牌时 +1 层赏金，<b>只给施予者本人</b>：<br/>
 *       A. 效果牌「无中生有」(share_card) 的<b>发起者</b>是黑市 → 发起者 +1（目标是接收方，不加）；<br/>
 *       B. 黑市主动注入商店的卡<b>被人购买</b> → <b>放卡的黑市 owner</b> +1（买家不加）。</td>
 *       <td>{@link #onShareCardGained}（{@code CardEffects} 的 share_card 分支回调）与
 *           {@link #onShopCardPurchased}（{@code ShopManager#buy} 购入黑市卡时回调，按 owner UUID）；
 *           赏金层数存<b>技能卡</b> {@link com.besson.dice_game.data.RoleSeals#KEY_BM_BOUNTY}（2026-11-18 裁定：不存玩家 NBT）。</td></tr>
 *   <tr><td>被动②</td><td>每 6 层赏金 → 攻 +1 / 甲 +1</td>
 *       <td>{@link #bountyAttackBonus}/{@link #bountyArmorBonus}（{@link com.besson.dice_game.data.RoleBonuses#refresh}
 *           读取），floor(赏金层数 / 6)。</td></tr>
 *   <tr><td>潜能</td><td>进决斗施 60s 悬赏（冷却 120s）；攻方持悬赏 → 反击</td>
 *       <td>{@link #onArenaStart}（{@link ArenaStartEvent}）；反击见 {@code ArenaBattle.counterAvailable}。</td></tr>
 *   <tr><td>主动</td><td>选自身 1~3 张卡 → 选玩家 → 卡入其商店(价2) → 该玩家下次骰点末格必为商店</td>
 *       <td>{@link #onActive}：分阶段选择（卡 → 玩家），写入目标玩家的「待注入商店队列」+ 强制商店标记。</td></tr>
 * </table>
 *
 * <h2>★ 主动：多选卡牌怎么做（复用现有选择器）</h2>
 *
 * <p>项目里没有「选背包卡牌」的专用 UI；{@link TargetSessions} 只支持「选实体」或「选一组文字选项」。
 * 这里用 <b>{@link TargetSessions#requestOptions 文字选项选择器</b>做「分阶段单选」：</p>
 *
 * <ol>
 *   <li>按背包里每一张 {@link CardItem} 生成一个选项（显示「卡名 · 槽位号」），让玩家选第 1 张；</li>
 *   <li>选完再问「继续选牌 / 完成选择」（已选 1~2 张时），最多选到 3 张；</li>
 *   <li>选完卡后，再用 {@link TargetSessions#request} 选一位玩家（{@code KIND_PLAYER}）；</li>
 *   <li>把选中的卡从发起者背包扣除，写入目标玩家的待注入商店队列 + 置强制商店标记。</li>
 * </ol>
 *
 * <p>这套流程完全跑在服务端 + 现有选择器上，<b>不改客户端</b>。代价是「选卡」不像一次性多选网格那么顺手，
 * 但功能完整、边界（超时 / 取消 / 目标跑掉）都由 {@link TargetSessions} 现成机制兜住。</p>
 */
public final class BlackMarketBossAdapter implements RoleSkill {

    /** 黑市掌权人在 {@code RoleCards.NAMES} 里的编号（1 起算）。 */
    public static final int ROLE_BLACK_MARKET = 16;

    /** 每多少层赏金加一点攻 / 甲（文案「每有6赏金层数」）。 */
    public static final int BOUNTY_PER_POINT = 6;

    /** 潜能在进入决斗时施加的悬赏时长（秒，文案「60s」）。 */
    public static final int POTENTIAL_BOUNTY_SECONDS = 60;

    /** 潜能冷却（秒，文案「冷却120s」）。 */
    public static final int POTENTIAL_COOLDOWN_SECONDS = 120;

    /** 主动：最多选几张卡（文案「1~3张」）。 */
    public static final int MAX_CARDS = 3;

    /** 主动：注入目标商店的固定售价（文案「售价固定为2」）。 */
    public static final int INJECT_PRICE = 2;

    // ---- 目标玩家持久化 NBT ----
    /** 待注入商店的卡 id 列表（逗号分隔；该玩家下次 open 商店时弹入会话）。 */
    public static final String KEY_PENDING_SHOP_CARDS = "dice_game_bm_pending_shop_cards";
    /** 「下次骰点末格必为商店」标记（> 0 = 生效，掷完清一次）。 */
    public static final String KEY_FORCE_SHOP = "dice_game_bm_force_shop";
    /** 潜能冷却到期 gameTime。 */
    public static final String KEY_POTENTIAL_CD = "dice_game_bm_potential_cd";

    // ==================================================================
    // 被动①：赏金只来自两种真正事件 → +1 层赏金
    //   A.「无中生有」(share_card) 让双方各获得 1 卡牌 → 黑市是其中一方时 +1
    //   B. 黑市主动放进的商店卡被人「购买」→ 黑市 +1（购买时触发，不是放入时）
    // ⚠ 不是「任何玩家获得任何卡牌都 +1」（旧的 onCardGainedByOther 全服广播已废弃）。
    // ==================================================================

    /**
     * 来源 A：效果牌「无中生有」({@code share_card}) 结算后调用。
     *
     * <p>「无中生有」让<b>发起者本人</b>与<b>选中的目标</b>各获得 1 张随机卡
     * （见 {@code CardEffects} 的 {@code share_card} 注册：{@code giveRandomCard(player)} +
     * {@code giveRandomCard(t)}）。</p>
     *
     * <p><b>2026-11-18 用户裁定</b>：「装备黑市掌权人的玩家<b>使别人</b>获得卡牌后，
     * <b>自身</b>增加对应赏金层数，<b>不是所有玩家</b>。只有发起无中生有的黑市掌权人获得，
     * 因为描述是『使其他玩家获得卡牌』。无中生有对自己使用时无效果，因为不符合『其他玩家』。」</p>
     *
     * <ul>
     *   <li>发起者 {@code self} 是黑市、且目标 {@code other} 是<b>别人</b>（{@code other != self}）→ {@code self} +1；</li>
     *   <li>目标是<b>自己</b>（{@code other == self} 或 {@code other == null}，即自用）→ <b>不发赏金</b>；</li>
     *   <li>接收方 {@code other} <b>一律不加</b>（即使它也是黑市 —— 它只是「获得」，不是「使别人获得」）。</li>
     * </ul>
     *
     * <p>⚠ 只影响<b>赏金</b>；「无中生有」本身的发卡逻辑（对自用是否给卡）由 {@code CardEffects} 原样决定，
     * 本方法不干预。</p>
     *
     * @param self  发动「无中生有」的玩家（施予者）
     * @param other 被选中作为交换对象的玩家（接收方；为 {@code null} 或等于 {@code self} 表示自用）
     */
    public static void onShareCardGained(ServerPlayer self, ServerPlayer other) {
        if (self == null) {
            return;
        }
        // 自用（目标是自己 / 没有其他目标）→ 不符合「使其他玩家获得卡牌」→ 不发赏金。
        if (other == null || other == self) {
            return;
        }
        // 只给施予者（发起者）本人；接收方 other 一律不加（用户裁定「只给使别人获得卡牌的那一方」）。
        grantBountyFor(self, "无中生有（发起者施予）");
    }

    /**
     * 来源 B：黑市注入卡被人购买时调用（由 {@code ShopManager#buy} 在购入黑市注入卡时回调）。
     *
     * <p><b>2026-11-18 用户裁定</b>：「购买黑市卡 +1 赏金」应加给<b>把卡放进这个商店的黑市玩家
     * （发卡源头 / 施予者）</b>，<b>不是买家</b>。买家只是掏钱把卡买走的人，不一定是黑市，
     * 更不是「使别人获得卡」的一方。</p>
     *
     * @param ownerUuid 放这张黑市卡的黑市玩家 UUID（{@code ShopManager.Card#ownerUuid}）；
     *                  为 {@code null} 表示来源未知（旧数据 / 自然刷出的黑市标记卡）→ 不加
     */
    public static void onShopCardPurchased(java.util.UUID ownerUuid) {
        if (ownerUuid == null) {
            return;   // 来源未知：宁可不加，也不加到买家头上
        }
        ServerPlayer owner = resolvePlayer(ownerUuid);
        if (owner == null) {
            return;   // 放卡的黑市已离线：不结算（不迁怒买家）
        }
        grantBountyFor(owner, "黑市注入卡被购买");
    }

    /** 按 UUID 找在线玩家；找不到返回 {@code null}。 */
    private static ServerPlayer resolvePlayer(java.util.UUID uuid) {
        var server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
        return server == null ? null : server.getPlayerList().getPlayer(uuid);
    }

    /**
     * 来源 C：系统事件给卡（「天降好礼」{@code event_drop} / 「雷暴预警」{@code lightning_storm}）。
     *
     * <p><b>2026-11-18 用户裁定</b>：「黑市掌权人通过触发事件『雷暴预警』『天降好礼』这种
     * 给予卡牌的情况时使其他玩家获得卡牌也算作给予。」</p>
     *
     * <h2>施予者 = 事件触发者（activator）</h2>
     *
     * <p>这两个事件都由<b>某位玩家</b>触发（踩到问号格 {@code TileEvents#trigger(player)} 或用事件物品
     * {@code TileEvents#triggerType(player, type)}），效果是「<b>全体</b>玩家各得 1 张随机卡」。
     * 所以「使其他玩家获得卡牌」的施予者 = <b>触发该事件的玩家</b> {@code activator}。</p>
     *
     * <p><b>2026-11-18 用户补充裁定（按人计层）</b>：「事件给牌，每给一个其他玩家算作一层赏金，
     * 如服务器除自己外有 6 个人，则一共给予 6 张牌，获得 6 赏金。」—— 所以赏金 = <b>除触发者外
     * 获得卡牌的玩家数量</b>（不是整个事件固定 +1）。</p>
     *
     * <p>⚠ 自己那张不算（触发者自己不是「其他玩家」）。</p>
     *
     * <h2>施予者 = 事件触发者（activator）</h2>
     *
     * <p>这两个事件都由<b>某位玩家</b>触发（踩到问号格 {@code TileEvents#trigger(player)} 或用事件物品
     * {@code TileEvents#triggerType(player, type)}），效果是「<b>全体</b>玩家各得 1 张随机卡」。
     * 用户确认「事件是地块骰触发的，触发时已经知道玩家了」→ {@code activator} 必非 null
     * （{@code null} 兜底只是防御）。</p>
     *
     * <p>⚠ {@code players} 来自 {@code getPlayerList().getPlayers()}，<b>含触发者本人</b>，
     * 所以用 {@code p != activator} 排除自己。</p>
     *
     * @param activator 事件的触发者（{@code TileEvents} 的 trigger 参数）
     * @param players   本事件的受益玩家列表（全体在线玩家，<b>含触发者</b>）
     * @param reason    日志用来源名（事件名）
     */
    public static void onEventGrantedBy(ServerPlayer activator, java.util.List<ServerPlayer> players,
            String reason) {
        if (activator == null || players == null) {
            return;   // 防御兜底（实际地块骰必带触发者）
        }
        if (!isBlackMarket(activator)) {
            return;   // 触发者不是黑市，直接省掉循环
        }
        // 数「除触发者外拿到卡的其他玩家」数量：每个算 1 层（自己那张不算）。
        int count = 0;
        for (ServerPlayer p : players) {
            if (p != null && p != activator) {
                count++;
            }
        }
        if (count <= 0) {
            return;   // 没有其他玩家获得 → 不加（与「无中生有对自己无效」同口径）
        }
        // 一次性加 count 层（RoleSeals.add 的 delta 支持 >1）。
        int now = com.besson.dice_game.data.RoleSeals.add(
                activator, com.besson.dice_game.data.RoleSeals.KEY_BM_BOUNTY, count,
                com.besson.dice_game.data.RoleSeals.BM_BOUNTY_CAP);
        // 赏金层数变了 → 攻/甲加成可能跨档，重算属性（幂等）。
        com.besson.dice_game.data.RoleBonuses.refresh(activator);
        // 印记同步（HUD 黑市赏金图标要刷新）。
        com.besson.dice_game.chip.layer.ChipLayerSync.push(activator);
        DiceGameMod.LOGGER.info("[技能] 黑市掌权人 {} 被动：{}（事件触发者施予 {} 人）→ +{} 赏金（当前 {} 层，存技能卡）",
                activator.getName().getString(), reason, count, count, now);
    }

    /**
     * 给「施予者（发卡 / 放卡的黑市本人）」+1 层赏金（存技能卡 {@link RoleSeals#KEY_BM_BOUNTY}）。
     *
     * <p>本方法只认<b>施予者</b>：调用方只会传入「发起无中生有的黑市」或「把卡放进商店的黑市 owner」。
     * 若传入者不是黑市掌权人则静默跳过。</p>
     *
     * @param giver  施予方（必须是黑市掌权人）
     * @param reason 日志用来源名
     */
    private static void grantBountyFor(ServerPlayer giver, String reason) {
        if (giver == null || !isBlackMarket(giver)) {
            return;
        }
        int now = com.besson.dice_game.data.RoleSeals.add(
                giver, com.besson.dice_game.data.RoleSeals.KEY_BM_BOUNTY, 1,
                com.besson.dice_game.data.RoleSeals.BM_BOUNTY_CAP);
        // 赏金层数变了 → 每 6 层攻/甲加成可能跨档，重算一次属性（幂等）。
        com.besson.dice_game.data.RoleBonuses.refresh(giver);
        // 印记同步（HUD 上 role_16 赏金图标要跟着刷新）。
        com.besson.dice_game.chip.layer.ChipLayerSync.push(giver);
        DiceGameMod.LOGGER.info("[技能] 黑市掌权人 {} 被动：{} → +1 赏金（当前 {} 层，存技能卡）",
                giver.getName().getString(), reason, now);
    }

    // ==================================================================
    // 被动②：每 6 层赏金 → 攻 +1 / 甲 +1
    // ==================================================================

    /** 当前赏金层数（存技能卡 {@link com.besson.dice_game.data.RoleSeals#KEY_BM_BOUNTY}；非黑市恒 0）。 */
    public static int bountyLayers(ServerPlayer player) {
        if (!isBlackMarket(player)) {
            return 0;
        }
        return com.besson.dice_game.data.RoleSeals.get(
                player, com.besson.dice_game.data.RoleSeals.KEY_BM_BOUNTY);
    }

    /** 被动加攻：floor(赏金 / 6)，非黑市掌权人恒 0。 */
    public static int bountyAttackBonus(ServerPlayer player) {
        return bountyLayers(player) / BOUNTY_PER_POINT;
    }

    /** 被动加甲：floor(赏金 / 6)，非黑市掌权人恒 0。 */
    public static int bountyArmorBonus(ServerPlayer player) {
        return bountyLayers(player) / BOUNTY_PER_POINT;
    }

    /** 当前装备的是不是黑市掌权人（role_16）的技能卡。 */
    public static boolean isBlackMarket(ServerPlayer player) {
        return player != null && com.besson.dice_game.data.RoleState.roleIndex(player) == ROLE_BLACK_MARKET;
    }

    // ==================================================================
    // 潜能：进入决斗施加 60s 悬赏（冷却 120s）；攻方持悬赏 → 反击
    // ==================================================================

    /**
     * 进入决斗时：若黑市掌权人（潜能已突破）在决斗任一侧，则对<b>对方</b>施加 60s 悬赏。
     *
     * <p>「不论攻守」：{@code player} 是发起方、{@code target} 是守方。只要其中任一方是潜能黑市掌权人，
     * 就对它的对手施悬赏。冷却按<b>持有者本人</b>记（120s，gameTime）。</p>
     *
     * <p>「若攻方持有悬赏 buff，则此次战斗将进行反击」—— 这条是<b>反击规则</b>，不改这里；
     * 由 {@code ArenaBattle#counterAvailable} 判定：攻方持悬赏时，若守方是潜能黑市掌权人则可反击。
     * 两者配合的效果：黑市掌权人当守方时，因它已给攻方上了悬赏，攻方「持悬赏」成立 → 守方（黑市）可反击。</p>
     */
    /**
     * 进场前悬赏施加（由 {@code ArenaBattle#start} 在 {@code S0_ENGAGE} 之前调用）：
     * 攻方或守方是潜能黑市掌权人且冷却就绪时，提前给对手上 60s 悬赏，
     * 这样后续 S0_ENGAGE（光灵箭）、千金坠与开场面板都能在「① 进入星斗场时」立刻吃到悬赏状态。
     */
    public static void applyOnArenaEngage(ServerPlayer p, LivingEntity t) {
        // 攻方（发起方）是潜能黑市 → 给守方上悬赏
        tryApplyPotential(p, t);
        // 守方是潜能黑市（PvP）→ 给攻方上悬赏
        if (t instanceof ServerPlayer tp) {
            tryApplyPotential(tp, p);
        }
    }

    /** 若 {@code owner} 是潜能黑市掌权人且冷却已好，则对它这场决斗的对手 {@code opponent} 施 60s 悬赏。 */
    private static void tryApplyPotential(ServerPlayer owner, LivingEntity opponent) {
        if (owner == null || opponent == null) {
            return;
        }
        if (!isBlackMarket(owner) || !com.besson.dice_game.data.RoleState.potential(owner)) {
            return;
        }
        long now = owner.level().getGameTime();
        long due = owner.getPersistentData().getLong(KEY_POTENTIAL_CD);
        if (due > now) {
            return;   // 冷却中
        }
        Bounty.apply(opponent, POTENTIAL_BOUNTY_SECONDS);
        owner.getPersistentData().putLong(KEY_POTENTIAL_CD, now + POTENTIAL_COOLDOWN_SECONDS * 20L);
        DiceGameMod.LOGGER.info("[技能] 黑市掌权人 {} 潜能：进入决斗 → 对 {} 施加 {}s 悬赏（冷却 {}s）",
                owner.getName().getString(), opponent.getName().getString(),
                POTENTIAL_BOUNTY_SECONDS, POTENTIAL_COOLDOWN_SECONDS);
    }

    /**
     * 反击规则判定：本场决斗「攻方持有悬赏」且「守方是潜能黑市掌权人」时，允许守方反击。
     *
     * <p>供 {@code ArenaBattle#counterAvailable} 调用。<b>只在守方是玩家且是潜能黑市时生效</b>；
     * 其余情况返回 false，不影响既有判定（敌人生物永久可反击 / 玩家消耗层数）。</p>
     *
     * @param defender 本轮守方
     * @param attacker 本轮攻方
     * @return 是否因「攻方持悬赏 + 守方是潜能黑市」而额外开启反击
     */
    public static boolean potentialCounterAvailable(LivingEntity defender, LivingEntity attacker) {
        if (!(defender instanceof ServerPlayer dp)) {
            return false;
        }
        if (!isBlackMarket(dp) || !com.besson.dice_game.data.RoleState.potential(dp)) {
            return false;
        }
        return Bounty.has(attacker);
    }

    // ==================================================================
    // 主动：选自身 1~3 张卡 → 选玩家 → 卡入其商店(价2) → 其下次骰点末格必为商店
    // ==================================================================

    @Override
    public boolean onActive(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        // 收集背包里的所有卡牌（CardItem），按槽位排序
        List<Integer> slots = new ArrayList<>();
        List<ItemStack> cards = new ArrayList<>();
        var inv = player.getInventory();
        for (int slot = 0; slot < inv.getContainerSize(); slot++) {
            ItemStack st = inv.getItem(slot);
            if (!st.isEmpty() && st.getItem() instanceof CardItem) {
                slots.add(slot);
                cards.add(st);
            }
        }
        if (cards.isEmpty()) {
            Notify.to(player, "notice.dice_game.no_card_in_bag", 0xFFFF7A7A);
            return false;
        }
        // 进入分阶段选卡流程；选卡完成后再选玩家。中途取消返回 false（不扣冷却）。
        selectCardStage(player, slots, cards, new ArrayList<>());
        return true;   // 进入选择流程即算「已生效」（真正结算在选择完成回调里）
    }

    /**
     * 选卡阶段：把「当前背包里还没被选中的卡」做成选项让玩家选一张。
     *
     * <p>选满 {@link #MAX_CARDS} 张或玩家点「完成选择」→ 转入选玩家阶段。</p>
     */
    private static void selectCardStage(ServerPlayer player, List<Integer> slots,
            List<ItemStack> cards, List<Integer> chosenSlots) {
        // 每阶段重新扫背包（此间可能有牌被动进出），只保留仍在背包且未被选过的卡
        List<String> labels = new ArrayList<>();
        List<Integer> liveSlots = new ArrayList<>();
        var inv = player.getInventory();
        for (int slot = 0; slot < inv.getContainerSize(); slot++) {
            if (chosenSlots.contains(slot)) {
                continue;
            }
            ItemStack st = inv.getItem(slot);
            if (!st.isEmpty() && st.getItem() instanceof CardItem ci) {
                liveSlots.add(slot);
                labels.add(cardLabel(ci, slot));
            }
        }
        boolean canFinish = !chosenSlots.isEmpty();   // 至少选了 1 张才能完成
        boolean canContinue = chosenSlots.size() < MAX_CARDS && !liveSlots.isEmpty();

        if (!canContinue) {
            // 没得继续选（选满 / 无更多卡）：直接进选玩家
            if (canFinish) {
                toPlayerStage(player, chosenSlots);
            } else {
                Notify.to(player, "notice.dice_game.no_card", 0xFFFF7A7A);
            }
            return;
        }
        List<String> options = new ArrayList<>(labels);
        int finishIndex = -1;
        int cancelIndex = -1;
        if (canFinish) {
            finishIndex = options.size();
            options.add("完成选择（已选 " + chosenSlots.size() + " 张）");
        }
        // 取消总是放在最后
        cancelIndex = options.size();
        options.add("取消");

        final int finish = finishIndex;
        final int cancel = cancelIndex;
        TargetSessions.requestOptions(player,
                "选卡（" + chosenSlots.size() + "/" + MAX_CARDS + "）", options,
                (p, index) -> {
                    if (index == cancel) {
                        return;   // 取消：什么都不做
                    }
                    if (index == finish) {
                        toPlayerStage(p, chosenSlots);
                        return;
                    }
                    if (index < 0 || index >= liveSlots.size()) {
                        return;
                    }
                    chosenSlots.add(liveSlots.get(index));
                    if (chosenSlots.size() >= MAX_CARDS) {
                        toPlayerStage(p, chosenSlots);
                    } else {
                        selectCardStage(p, slots, cards, chosenSlots);
                    }
                });
    }

    /** 选完卡后选一位玩家（不含自己），选完即注入。 */
    private static void toPlayerStage(ServerPlayer player, List<Integer> chosenSlots) {
        if (chosenSlots.isEmpty()) {
            return;
        }
        if (player.server == null) {
            return;
        }
        TargetRule rule = TargetRule.unlimited(TargetSessions.KIND_PLAYER, (sp, target) -> true);
        if (TargetScopes.collect(player, rule).isEmpty()) {
            Notify.to(player, "notice.dice_game.no_target", 0xFFFF7A7A);
            return;
        }
        TargetSessions.request(player, com.besson.dice_game.data.Lang.t("text.dice_game.pick_target.black_market"),
                rule, "role:16", (p, target) -> {
                    if (target instanceof ServerPlayer tp) {
                        injectShop(p, tp, chosenSlots);
                    }
                });
    }

    /**
     * 把发起者背包里 {@code chosenSlots} 的卡：从背包扣除 → 写入目标玩家待注入商店队列（价 2）
     * → 置目标「下次骰点末格必为商店」标记 → 结算主动冷却。
     */
    private static void injectShop(ServerPlayer player, ServerPlayer target, List<Integer> chosenSlots) {
        var inv = player.getInventory();
        List<String> ids = new ArrayList<>();
        for (int slot : chosenSlots) {
            ItemStack st = inv.getItem(slot);
            if (st.isEmpty() || !(st.getItem() instanceof CardItem ci)) {
                continue;   // 期间已被用掉
            }
            ids.add(ci.def().id());
        }
        if (ids.isEmpty()) {
            Notify.to(player, "notice.dice_game.card_gone", 0xFFFF7A7A);
            return;
        }
        // 从发起者背包扣除（每个槽位减 1）
        for (int slot : chosenSlots) {
            ItemStack st = inv.getItem(slot);
            if (!st.isEmpty() && st.getItem() instanceof CardItem) {
                st.shrink(1);
            }
        }
        // 写目标玩家的待注入队列（保留既有待注入项）
        // 条目格式 cardId@ownerUuid：ownerUuid = 当前发卡的黑市（施予者），购买时据此给 owner +赏金。
        String ownerTag = "@" + player.getUUID();
        String existing = target.getPersistentData().getString(KEY_PENDING_SHOP_CARDS);
        StringBuilder sb = new StringBuilder(existing);
        for (String id : ids) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(id).append(ownerTag);
        }
        target.getPersistentData().putString(KEY_PENDING_SHOP_CARDS, sb.toString());
        // 置「下次骰点末格必为商店」（每次掷骰消费一次）
        target.getPersistentData().putInt(KEY_FORCE_SHOP, 1);
        // 筹码「释放技能」阶段——排在 startCooldown 之前（潮涌引擎要减刚挂上的冷却）。
        // 主动最终落在「把卡注入目标商店」，目标玩家明确，target 传 target。
        ChipEngine.dispatchSkillCast(player, target);

        // 结算主动冷却（生效后才扣）
        int cd = Math.max(1, Skills.cooldownOf(ROLE_BLACK_MARKET));
        RoleSkills.startCooldown(player, cd * 20, cd * 20);
        DiceGameMod.LOGGER.info("[技能] 黑市掌权人 {} 主动：把 {} 张卡放入 {} 的商店（价 {}），并置下次骰点末格必为商店",
                player.getName().getString(), ids.size(), target.getName().getString(), INJECT_PRICE);
        Notify.to(player, "notice.dice_game.blackmarket_injected", 0xFF7FE3A0,
                ids.size(), target.getName().getString(), INJECT_PRICE);
        Notify.to(target, "notice.dice_game.blackmarket_injected_target", 0xFFFFD75E,
                ids.size());
    }

    /** 卡牌选项文字：「卡名 · 槽位 n」。 */
    private static String cardLabel(CardItem ci, int slot) {
        String name = ci.def().id();
        try {
            name = ci.getDescription().getString();
        } catch (Throwable ignored) {
            // 保底：拿不到显示名就用 id
        }
        return name + " · 槽位 " + (slot + 1);
    }


}
