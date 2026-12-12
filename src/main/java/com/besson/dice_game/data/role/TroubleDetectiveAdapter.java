package com.besson.dice_game.data.role;

import java.util.ArrayList;
import java.util.List;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.combat.TargetSessions;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.BountyFormula;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.data.RoleState;
import com.besson.dice_game.event.TileEvents;
import com.besson.dice_game.net.NoticePayload;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * role_28 麻烦侦探：三层技能实装（2026-11-19）。
 *
 * <h2>文案（{@code 角色升级文案.txt} 麻烦侦探段 + lang {@code role_28.skill.1..3}）</h2>
 * <pre>
 * 麻烦侦探：
 * 主动：从2个事件中选择一个触发。
 * 被动：有玩家触发事件时获得3金币（受赏金加成）。
 * 潜能突破：自身触发的事件不再立刻生效，而是以物品形式获取。
 * </pre>
 *
 * <h2>三层拆解 · 落点</h2>
 * <table border="1">
 *   <caption>层级 → 实现</caption>
 *   <tr><th>层</th><th>效果</th><th>落点</th></tr>
 *   <tr><td>主动</td><td>随机抽 2 个已实装事件让玩家二选一 → 触发选中的那个</td>
 *       <td>{@link #onActive}：{@link #pickTwoEvents()} 抽 2 个 →
 *           {@code CrossroadSession#startEventPick} 岔路口界面双选 → 回调 {@link #triggerSelected}</td></tr>
 *   <tr><td>被动</td><td>任一玩家触发事件 → 所有装麻烦侦探卡的玩家各得 3 金币（赏金加成）</td>
 *       <td>{@link #onEventTriggered(List)}：由 {@code TileEvents#trigger}/{#triggerType}
 *           在「确已触发」后调用（与调查员同一钩子位置）。赏金加成走 {@link BountyFormula#apply}。
 *           主动触发的双重选也走同一个 {@code triggerType}，因此主动触发也算「有玩家触发事件」。</td></tr>
 *   <tr><td>潜能</td><td>自身触发的事件不再立刻生效，改发对应「事件物品」</td>
 *       <td>{@link #interceptAsItem}：接入 {@code TileEvents#trigger}/{#triggerType} 的触发入口，
 *           触发者本人突破潜能 → 不 apply、改发 {@link ItemStack}（取 {@code EVENT_ITEMS}）。</td></tr>
 * </table>
 *
 * <h2>★ 主动双选：复用岔路口界面（CrossroadScreen），不新增网络包</h2>
 *
 * <p>主动技能改为<b>复用岔路口 GUI</b>（{@code CrossroadScreen}）：屏幕上出现两张岔路口样式的卡片，
 * <b>事件图标画在卡片中上方的空白处、事件名写在下部深色区（原地块格位置）</b>；
 * 确认按钮 / ESC 暂停菜单 / 75 秒超时自动选择全部沿用岔路口那套体验。
 * 数据走既有 {@code CrossroadPayload}/{@code CrossroadPickPayload} 通道（{@code event:} 前缀区分），
 * <b>不新增任何 {@code CustomPacketPayload}、不抬协议版本</b>。</p>
 * <p>服务端会话在 {@code CrossroadSession#startEventPick}/{@code #pickEvent}（独立于正常岔路，
 * 互不顶掉），选完后回调 {@link #triggerSelected}。</p>
 *
 * <h2>★ 潜能「事件物品化」的判定口径</h2>
 *
 * <p><b>触发者口径 = 「事件发起者」</b>：{@code TileEvents#trigger}/{#triggerType} 的
 * {@code ServerPlayer trigger} 形参。即：</p>
 * <ul>
 *   <li>事件物品右键触发 / 主动二选一触发 → 触发者是右键的玩家 / 主动的使用者，本来就明确；</li>
 *   <li>骰子问号格随机事件（{@code TileEvents#trigger}）→ 触发者是「踩到该格、掷出该点数」的玩家
 *       （地块结算链路里传入的 player，见 {@code TileEffects}／{@code Dice}）；</li>
 *   <li>匿行侦探击杀触发「标记调查」走的是 {@link TileEvents#triggerSecretInvestForKill}，
 *       <b>不经过本类的拦截</b>（那条路径本身已有 potential 分支，语义不同，不在这里判定）。</li>
 * </ul>
 *
 * <p>只有当<b>触发者本人</b>装备麻烦侦探卡且已突破潜能时，才改为「发事件物品」。
 * 「自身触发」严格按触发者本人算，不扩散给其它麻烦侦探。</p>
 */
public final class TroubleDetectiveAdapter implements RoleSkill {

    /** 文案编号 role_28（{@link RoleState#roleIndex} 1 起算，{@code RoleCards} 索引 27）。 */
    public static final int ROLE_TROUBLE_DETECTIVE = 28;

    /** 被动：每次有玩家触发事件，自身获得的金币（再乘赏金倍率）。 */
    public static final int PASSIVE_COINS = 3;

    // ==================================================================
    // 主动：随机抽 2 个已实装事件 → 玩家二选一 → 触发选中的那个
    // ==================================================================

    @Override
    public boolean onActive(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        // 界面还开着（上一个二选一没选完）：不重复开，也不扣冷却。
        if (com.besson.dice_game.tile.CrossroadSession.hasEventPick(player)) {
            return true;
        }
        List<TileEvents.Type> two = pickTwoEvents();
        if (two.size() < 2) {
            // 已实装事件不足 2 个（理论上不会发生）：明确提示，不扣冷却。
            PacketDistributor.sendToPlayer(player, NoticePayload.key(
                    "notice.dice_game.no_event", 0xFFFF7A7A));
            return true;
        }
        // 复用岔路口界面（CrossroadScreen）：事件图标在中上方空白处、事件名在下部深色区。
        // 无新包：数据走 CrossroadPayload（"event:" 前缀），回包仍是 CrossroadPickPayload。
        com.besson.dice_game.tile.CrossroadSession.startEventPick(player, two,
                (p, type) -> triggerSelected(p, type));
        return true;
    }

    /**
     * 玩家在岔路口样式的双选界面选中某个事件后：触发它 + 扣主动冷却。
     *
     * <p>服务端会话（{@code CrossroadSession#pickEvent}）只把<b>下标在候选里的</b>事件回调过来，
     * 越界 / 旧包 / 伪造串在那一层就被忽略（不放行、不扣冷却）。</p>
     */
    private static void triggerSelected(ServerPlayer player, TileEvents.Type chosen) {
        if (player == null || chosen == null) {
            return;
        }
        // 走 triggerType（与事件物品同一条路径）：会顺带触发「被动金币」钩子 + 可能被潜能拦成物品。
        TileEvents.triggerType(player, chosen);

        // 筹码「释放技能」阶段——排在 startCooldown 之前（潮涌引擎要减刚挂上的冷却）。
        // 主动是触发事件、无实体目标，target 传 null。
        ChipEngine.dispatchSkillCast(player, null);

        // 主动冷却（role_28 = 120s，与其它技能卡一致走 RoleSkills.startCooldown）。
        int cd = Math.max(1, Skills.cooldownOf(ROLE_TROUBLE_DETECTIVE));
        RoleSkills.startCooldown(player, cd * 20, cd * 20);

        DiceGameMod.LOGGER.info("[技能] 麻烦侦探 {} 主动：从 2 个事件中选「{}」（冷却 {}s）",
                player.getName().getString(), chosen.label(), cd);
    }

    /** 从「已实装」的事件里随机抽 2 个不同的（不含 DIVINE 血量门控——那是地块随机池的事，这里单纯二选一）。 */
    private static List<TileEvents.Type> pickTwoEvents() {
        List<TileEvents.Type> pool = new ArrayList<>();
        for (TileEvents.Type t : TileEvents.Type.values()) {
            if (t.implemented()) {
                pool.add(t);
            }
        }
        java.util.Collections.shuffle(pool, player_RNG);
        List<TileEvents.Type> out = new ArrayList<>(2);
        for (TileEvents.Type t : pool) {
            if (out.size() >= 2) {
                break;
            }
            out.add(t);
        }
        return out;
    }

    /** 洗牌用随机源（服务端主线程访问；只用于二选一的顺序，不参与任何概率门控）。 */
    private static final java.util.Random player_RNG = new java.util.Random();

    // ==================================================================
    // 被动：任一玩家触发事件 → 装麻烦侦探卡者各得 3 金币（赏金加成）
    //   接线点：event/TileEvents#trigger 与 #triggerType 的「确已触发」之后
    // ==================================================================

    /**
     * 事件真正触发后，给<b>所有在线、装麻烦侦探卡</b>的玩家各得 {@link #PASSIVE_COINS} 金币
     * （再经 {@link BountyFormula#apply} 赏金加成）。
     *
     * <p>范式与 {@code InvestigatorSkillAdapter#onTileEventTriggered} 完全一致：
     * 由 {@code TileEvents} 在「已实装事件被 apply 之后」调用，无频率限制（每次触发都发）。</p>
     *
     * <p><b>注意</b>：若本次触发被潜能拦截成「发事件物品」（未真正 apply），调用方<b>不应</b>再调本方法
     * ——「事件被暂缓成物品」不算「已触发」。见 {@code TileEvents} 里的接线。</p>
     *
     * @param players 服务端在线玩家列表（调用方传入 {@code getPlayerList().getPlayers()}）
     */
    public static void onEventTriggered(List<ServerPlayer> players) {
        if (players == null || players.isEmpty()) {
            return;
        }
        for (ServerPlayer p : players) {
            if (isTroubleDetective(p)) {
                int base = PASSIVE_COINS;
                // 任务 B：技能产币入口——「技能获取的金币享受赏金加成」未解锁时原额发放。
                int gain = BountyFormula.skillCoinsEnabled(p)
                        ? BountyFormula.apply(p, base) : base;
                if (gain > 0) {
                    Coins.add(p, gain);
                }
            }
        }
    }

    // ==================================================================
    // 潜能：自身触发的事件不立刻生效，改发对应「事件物品」
    //   接线点：event/TileEvents#trigger 与 #triggerType 的触发入口（apply 之前）
    // ==================================================================

    /**
     * 潜能拦截：若 {@code trigger} 本人装麻烦侦探卡且已突破潜能，则把本次事件「物品化」——
     * 给触发者一个对应的 {@code event_*} 物品（右键即可自行触发），返回 {@code true}
     * 表示「已被拦截，调用方不要再 apply」。
     *
     * <p>只对<b>触发者本人</b>判定（见类注释「触发者口径」）。触发者为空 / 非麻烦侦探 /
     * 未突破潜能 → 返回 {@code false}，走正常 apply。</p>
     *
     * @param trigger 事件发起者（可为 null）
     * @param type    本次要触发的事件类型
     * @return {@code true} = 已改为发物品，调用方跳过 apply
     */
    public static boolean interceptAsItem(ServerPlayer trigger, TileEvents.Type type) {
        if (trigger == null || type == null) {
            return false;
        }
        if (!isTroubleDetective(trigger)) {
            return false;
        }
        if (!RoleState.potential(trigger)) {
            return false;   // 未突破潜能：事件照常立刻生效
        }
        // 从 EVENT_ITEMS 取对应事件物品（id = "event_" + type.name().toLowerCase()）。
        String id = "event_" + type.name().toLowerCase(java.util.Locale.ROOT);
        Item item = DiceGameMod.EVENT_ITEMS.get(id).get();
        ItemStack stack = new ItemStack(item);
        // 与地块发放同口径：塞不下才掉、且立刻可捡（TileEvents.give → TileEffects.give）。
        TileEvents.give(trigger, stack);
        DiceGameMod.LOGGER.info("[技能] 麻烦侦探 {} 潜能：事件「{}」暂缓生效 → 发事件物品 {}",
                trigger.getName().getString(), type.label(), id);
        return true;
    }

    /** 这个玩家当前装备的是不是麻烦侦探（role_28）的技能卡。 */
    public static boolean isTroubleDetective(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_TROUBLE_DETECTIVE;
    }
}
