package com.besson.dice_game.chip;

import java.util.List;

import com.besson.dice_game.affix.AffixComponent;
import com.besson.dice_game.card.EffectCards;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.combat.ArenaDamage;
import com.besson.dice_game.mobeffect.Marks;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/**
 * 筹码与「别的系统」之间的窄接口。
 *
 * <p>为什么单独一个类：{@code chip} 包不应该反过来依赖 {@code card}/{@code combat} 的内部细节，
 * 但「用牌造成伤害」这类动作天然横跨两边。所有跨包调用都收在这一处，
 * 以后改卡牌系统只改这里。</p>
 */
public final class ChipHooks {

    private ChipHooks() {
    }

    /**
     * 「重置」印记在重置闸门里的<b>参与 id</b>（不是筹码 id，也不是印记的存储键）。
     *
     * <h2>为什么需要它</h2>
     *
     * <p>潮涌引擎（筹码 {@code tech_surge}）攒下的「重置」印记也会「重置效果牌冷却」，
     * 所以它必须和别的冷却类筹码一起排进 {@link #priorityOf} 的同一张表 ——
     * 否则就会出现用户反馈的「印记无效消耗」：同一 tick 里美糖 / 狙击枪 / 腰带已经把冷却清完，
     * 排在最后的潮涌引擎仍把印记吃掉、再清一次空集合。</p>
     *
     * <h2>为什么值不直接用 {@code "tech_surge"}</h2>
     *
     * <p>印记的语义是「跟随玩家、可跨筹码共享」（见 {@code ChipSeals.KEY_RESET} 的类注释），
     * 它<b>不绑定</b>潮涌引擎这枚筹码（卸下潮涌引擎后印记仍能生效）。
     * 用筹码 id 当闸门 id 会把「闸门里的来源」和「谁真的在触发」搅在一起，
     * 以后若有别的筹码也产「重置」印记，就会出现两个 id 抢同一池子的语义分裂。
     * 所以这里用独立的字面量，并在 {@link #priorityOf} 里显式给一档 = 1（排在全部冷却类筹码之后）。</p>
     */
    public static final String RESET_SEAL_CHIP_ID = "chip_seal_reset";

    /**
     * 效果牌射程加成（单位：格）。
     *
     * <p><b>设计标准</b>（用户 2026-11-15）：以服务端 10 区块（160 格）为标准，
     * 所有射程加成筹码总和 = 8 区块（128 格），留 2 区块余量给后续技能卡。
     * 基础射程最高 16 格（1 区块），所以 16 + 112 = 128 格 = 8 区块。</p>
     *
     * <ul>
     *   <li>狙击枪 {@code mark_sniper}：+64 格（4 区块）</li>
     *   <li>僚机 {@code gen_wingman}：+32 格（2 区块）</li>
     *   <li>标记瞄具 {@code mark_sight}：+16 格（1 区块）</li>
     *   <li>破甲弹 {@code gen_pierce}：+16 格（1 区块）</li>
     * </ul>
     *
     * <p><b>激光瞄具</b>（{@code mark_laser}）不是加法，见 {@link #laserSightFloor}。</p>
     */
    public static int cardRangeBonus(ServerPlayer player) {
        int bonus = 0;
        List<String> ids = ChipLoadout.equippedIds(player);
        if (ids.contains("mark_sniper")) {
            bonus += 64;        // 4 区块
        }
        if (ids.contains("gen_wingman")) {
            bonus += 32;        // 2 区块
        }
        if (ids.contains("mark_sight")) {
            bonus += 16;        // 1 区块
        }
        if (ids.contains("gen_pierce")) {
            bonus += 16;        // 1 区块（破甲弹，N3 新增）
        }
        // role_19 调查员 · 主动：射程 +16（持续 60s，可刷新）。
        // 状态存玩家 NBT 到期 tick（InvestigatorRangeState），仅在装备调查员卡且未到期时生效。
        if (com.besson.dice_game.data.role.InvestigatorRangeState.isActive(
                player, player.level().getGameTime())) {
            bonus += com.besson.dice_game.data.role.InvestigatorSkillAdapter.ACTIVE_RANGE_BONUS;
        }
        return bonus;
    }

    /**
     * 激光瞄具的「基础射程抬升」：原始基础射程 ≤10 的效果牌，基础射程改为 16。
     *
     * <p>用户 2026-11-15：「激光瞄具新增效果：将基础射程≤10的效果牌的基础射程改为16」。
     * 语义是<b>抬升到 16</b>，不是加法；且判定用的是<b>原始基础射程</b>（加成前的值）。</p>
     *
     * @param rawRange 牌的原始基础射程（格）；0 = 不限距离，不参与
     * @return 抬升后的基础射程
     */
    public static double laserSightFloor(ServerPlayer player, double rawRange) {
        if (rawRange <= 0 || rawRange > 10.0) {
            return rawRange;      // 无限距离 / 已经 >10 的牌不受影响
        }
        if (ChipLoadout.equippedIds(player).contains("mark_laser")) {
            return 16.0;
        }
        return rawRange;
    }

    /**
     * 效果牌造成伤害的唯一出口：算加成 → 落地 → 回读实际伤害 → 派发 S4E。
     *
     * <p>「把实际造成多少带回去」是必须的：魔术子弹、狙击枪这类要按伤害决定后续，
     * 而实际伤害会被护甲/减伤/无敌帧改掉。</p>
     *
     * <p><b>N4</b>：破甲弹从 S4E_POST 的「补一刀」搬到这里，和其它加成一起算进同一次
     * {@link ArenaDamage#apply} —— 伤害数字只跳一次，也不再需要清 {@code invulnerableTime}
     * 才能让第二段生效。搬过来之后 {@code ChipAbilities} 里那段 S4E_POST 已删除，
     * 否则会双计。</p>
     *
     * <p><b>枪口补偿器</b>（{@code gen_muzzle}）：效果牌伤害 +2，固定值、不依赖护甲/标记，
     * 排在最前面，与护甲/标记类加成叠加。守卫条件是 {@code cardId != null}，即只在
     * 「正在结算一张效果牌」时生效。因为本方法是效果牌伤害的唯一出口
     * （{@code EffectCards.hit} → 这里），所以只影响效果牌，不影响战斗牌、
     * 技能伤害（{@code ChipAbilities} / {@code RoleSkills} 直接走
     * {@link ArenaDamage#apply}）和星斗场决斗伤害（{@code ArenaBattle} 走自己的入口）。</p>
     */
    public static int cardDamage(ServerPlayer player, LivingEntity target, int base, String cardId) {
        return cardDamage(player, target, base, cardId, AffixComponent.EMPTY);
    }

    public static int cardDamage(ServerPlayer player, LivingEntity target, int base,
                                 String cardId, AffixComponent cardAffix) {
        if (target == null) {
            return 0;
        }
        int dmg = base;
        // 标记层数快照必须在任何加成/伤害落地之前取（狙击枪的 +层数伤害也读它，
        // 但那一处读实时值是对的：它算的是「这一刀本身的加成」）。
        int preMark = Marks.layers(target);
        // 枪口补偿器：效果牌伤害 +2（固定值，不吃护甲/标记等条件）
        // cardId != null 才生效 —— 只对「效果牌结算」这一路加成，技能/决斗伤害不走这里
        if (cardId != null && ChipLoadout.equippedIds(player).contains("gen_muzzle")) {
            dmg += 2;
        }
        // role_03 忍者 · 潜能：效果牌伤害永久 +N（N 记在忍者那张技能卡的印记组件上）。
        // 加在这里而不是别处，是因为本方法是效果牌伤害的<b>唯一出口</b>：
        // 战斗牌（ArenaPlayCardPayload 那条）、技能伤害（ChipAbilities / RoleSkills）、
        // 星斗场决斗伤害（ArenaBattle）都不经过 cardDamage，所以正好对应文案
        // 「自身效果牌造成的伤害永久+1」。
        // damageBonus 内部会判「是否装备忍者卡」，非忍者恒返回 0（不会误加给别人）。
        int ninjaBonus = com.besson.dice_game.data.role.NinjaSkillAdapter.damageBonus(player);
        if (ninjaBonus > 0) {
            dmg += ninjaBonus;
        }
        // 狙击枪：伤害类效果牌额外 + 目标标记层数
        if (ChipLoadout.equippedIds(player).contains("mark_sniper")) {
            dmg += Marks.layers(target);
        }
        // 破甲弹：效果牌伤害额外 + 目标护甲值（N4：与上面合并成一次伤害）
        int pierce = com.besson.dice_game.chip.ability.ChipAbilities.pierceBonus(player, target);
        if (pierce > 0) {
            dmg += pierce;
            com.besson.dice_game.DiceGameMod.LOGGER.info(
                    "[筹码] 破甲弹：{} 对 {} 伤害 +{}（护甲），合计 {}",
                    player.getName().getString(), target.getName().getString(), pierce, dmg);
        }
        int dealt = ArenaDamage.apply(target, player, dmg);
        // 伤害落地之前先抓标记层数快照：S4E_POST 里标记瞄具会先 +1 标记，
        // 备用子弹/自适应弹匣若读实时层数就会被「本张牌自己施加的标记」骗过去。
        ChipEngine.dispatchCardDamage(player, target, cardId, dealt, preMark, cardAffix);
        // role_19 调查员 · 潜能：伤害类效果牌命中「原本带标记」的目标 →
        //   清牌冷却 + 调查员层数 +1；满 9 层清空并进 90s 冷却。
        // 接在这里而不是 ChipAbilities 的 S4E_POST：ChipEngine#run 只对「装了该筹码」的玩家
        // 派发绑定，而调查员潜能不是筹码（详见 InvestigatorSkillAdapter 类注释）。
        // 本方法（cardDamage）是效果牌伤害的唯一出口，天然对应文案「使用伤害类效果牌命中」。
        com.besson.dice_game.data.role.InvestigatorSkillAdapter.onCardDamage(
                player, target, cardId, dealt, preMark);
        return dealt;
    }

    /** 技能冷却乘数（秒表 / 计时沙漏 -35% + 筹码词条主动技能冷却缩减），返回最终 tick 数（下限保底 ≥ 1s） */
    public static int skillCooldownTicks(ServerPlayer player, int baseTicks) {
        int safeBase = Math.max(1, baseTicks);
        double mult = 1.0D;
        if (player != null && ChipLoadout.equippedIds(player).contains("gen_hourglass")) {
            mult *= 0.65D;  // -35%（用户 2026-11-15）
        }
        double affixReduce = player != null
                ? Math.max(0.0D, Math.min(0.90D,
                        com.besson.dice_game.affix.AffixSnapshot.activeSkillCdReducePct(player)))
                : 0.0D;
        if (affixReduce > 0.0D) {
            mult *= (1.0D - affixReduce);
        }
        int floor = Math.min(safeBase, 20);
        return Math.max(floor, (int) Math.ceil(safeBase * mult));
    }

    /**
     * 只<b>查询</b>本 tick 这个筹码能不能拿下重置，不写闸门、不清冷却。
     *
     * <p>给「重置前要先付代价」的调用点用：那些筹码是先扣资源/先开始自身冷却、再清牌冷却的
     * （{@code gen_belt} 先 {@code ready(...)} 起 1200 tick 冷却、{@code heal_candy} 先扣 4 饱食、
     * {@code mark_magazine} 先加印记）。如果先付代价再问闸门，被拦下来时代价已经白付了 ——
     * 那正是用户说的「浪费」。所以这些点必须先 peek 再付。</p>
     *
     * <p><b>刻意不判「此刻有没有冷却可清」</b>（见 {@link #hasCardCooldown} 的说明）：
     * {@code mark_magazine} / 调查员潜能是在 S4E_POST 触发的，那时 {@code commitUse} 的
     * {@code startCooldown} <b>还没跑</b>，冷却常常是 0；它们的重置是「向前生效」的
     * ——{@code EffectCards#clearCooldown} 会顺手置 {@code clearCdAfterCommit}，
     * 让紧随其后的 {@code startCooldown} 自己清掉。所以要判「有没有冷却」只能在
     * 已经挂完冷却的时刻（潮涌引擎所在的 {@code commitUse} 末尾）做。</p>
     *
     * @return true 表示本 tick 还没有更高（或同）优先级的筹码拿下重置
     */
    public static boolean canTakeReset(ServerPlayer player, String chipId) {
        long now = player.level().getGameTime();
        int pri = priorityOf(chipId);
        ResetGate gate = RESET_GATES.get(player.getUUID());
        return gate == null || gate.tick() != now || pri > gate.priority();
    }

    /**
     * 本玩家此刻是否<b>至少有一张</b>效果牌还在冷却里。
     *
     * <p>给<b>已经挂完冷却</b>的重置点用 —— 目前唯一调用方是潮涌引擎的「重置」印记
     * （{@code EffectCards#commitUse} 的最末，{@code startCooldown} 之后）。语义是：
     * 冷却已经被更高优先级的路径清干净了，这时再消耗印记去清一次空集合就是<b>无效消耗</b>
     * （用户 2026-12-03：「冷却已归零则不要同时消耗潮涌引擎印记」）。</p>
     *
     * <p><b>不能</b>把它塞进 {@link #canTakeReset} / {@link #clearCardCooldown}：那些调用点里
     * {@code mark_magazine}（S4E_POST）与调查员潜能跑在 {@code startCooldown} <b>之前</b>，
     * 冷却本来就是 0，靠 {@code clearCdAfterCommit} 向前生效。加进去会让它们彻底失效。</p>
     *
     * <p>遍历范围与 {@code EffectCards#clearCooldown} 完全一致（同一个 {@code cardItems()} 列表），
     * 保证「判定有冷却」与「清冷却」用的是同一批物品，不会判有却清不掉。</p>
     */
    public static boolean hasCardCooldown(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        for (net.minecraft.world.item.Item item : EffectCards.cardItems()) {
            if (player.getCooldowns().isOnCooldown(item)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 多个「重置效果牌冷却」的筹码在同一 tick 一起满足时，只让**优先级最高**的那个真正生效
     * （重放冷却本身是幂等的，这条闸门管的是各筹码自己的附加效果，例如自适应弹匣 +1 印记）。
     *
     * <p>优先级（按 {@link #priorityOf} 实际映射，2026-11-21 定稿）：<b>效果牌自身 &gt;
     * 疗愈(糖果) 6 ＞ 标记(狙击枪) 5 ＞ 通用(猎人腰带) 4 ＞ 自适应弹匣 3 ＞ 调查员潜能 2 ＞ 其他 1</b>。
     * 其中「效果牌自身」不经过本方法，由 {@link #occupyResetGate} 直接占住闸门。</p>
     *
     * <p>2026-12-03：潮涌引擎的「重置」印记也走这里（{@link #RESET_SEAL_CHIP_ID}，优先级 1）。
     * 它排在最后，所以本 tick 只要有更高优先级的筹码先拿下闸门，印记就会被拦下、<b>不消耗</b> ——
     * 这正是用户要的「严格遵循冷却触发优先级」。反过来印记先拿下时会占住闸门（pri=1），
     * 同 tick 后续 {@code pri <= 1} 的重置来源不再重复触发。</p>
     *
     * @return true 表示本次由这个筹码拿下重置；false = 本 tick 已被更高（或同）优先级拿下，
     *         调用方应放弃自己的附加效果与代价
     */
    public static boolean clearCardCooldown(ServerPlayer player, String chipId) {
        long now = player.level().getGameTime();
        int pri = priorityOf(chipId);
        ResetGate gate = RESET_GATES.get(player.getUUID());
        if (gate != null && gate.tick() == now && pri <= gate.priority()) {
            return false;
        }
        RESET_GATES.put(player.getUUID(), new ResetGate(now, pri));
        pruneGates(now);
        EffectCards.clearCooldown(player);
        return true;
    }

    /**
     * 某个玩家「本 tick 已被谁拿下重置机会」的记录。
     *
     * <p><b>必须按玩家分表</b>（原实现是两个 {@code static} 长整型，全服共用一份）：
     * 竞技场是多人的，A 玩家在 tick T 触发重置后，B 玩家同一 tick 的重置会被
     * {@code pri <= LAST_CLEAR_PRI} 误判成「被更低优先级抢先」而静默吞掉。
     * 加上 {@link #occupyResetGate} 之后更糟 —— 一个人用「命运的指引」会让全服
     * 该 tick 的所有筹码重置失效。所以这里改成 {@code UUID -> ResetGate}。</p>
     */
    private record ResetGate(long tick, int priority) {
    }

    /** 每个玩家各自的闸门状态（只在服务端主线程读写） */
    private static final java.util.Map<java.util.UUID, ResetGate> RESET_GATES = new java.util.HashMap<>();

    /** 表内条目超过这个数就清一遍过期 tick，避免长期运行后无限增长 */
    private static final int GATE_PRUNE_THRESHOLD = 32;

    /** 丢掉不属于 {@code now} 这个 tick 的旧记录（跨 tick 的闸门本来就已失效） */
    private static void pruneGates(long now) {
        if (RESET_GATES.size() <= GATE_PRUNE_THRESHOLD) {
            return;
        }
        RESET_GATES.values().removeIf(g -> g.tick() != now);
    }

    /**
     * 占住「重置效果牌冷却」的闸门，让同一 tick 里后续的筹码都不再生效。
     *
     * <p>给「效果牌自身重置」用（{@code 命运的指引}）：用户 2026-11-17 定稿，
     * 效果牌自身的重置优先级最高，应当吃掉这一 tick 的全部重置机会。</p>
     *
     * <p>实现上把闸门优先级抬到 {@link Integer#MAX_VALUE}：后续筹码调
     * {@link #clearCardCooldown(ServerPlayer, String)} 时 {@code pri（6/5/4/3/2/1）<= MAX_VALUE}
     * 恒成立，于是全部被拦下 —— 这正是「同时只触发一个，避免浪费」。</p>
     */
    public static void occupyResetGate(ServerPlayer player) {
        RESET_GATES.put(player.getUUID(),
                new ResetGate(player.level().getGameTime(), Integer.MAX_VALUE));
    }

    /**
     * 重置效果牌冷却的优先级（用户 2026-11-17 定稿）。
     *
     * <p>从高到低：<b>效果牌自身 &gt; 疗愈(6) &gt; 标记(狙击枪 5) &gt; 通用(猎人腰带 4)
     * &gt; 自适应弹匣(3) &gt; 调查员潜能(2) &gt; 其他(1)</b>。</p>
     *
     * <p>「效果牌自身」不在本方法里 —— 它走 {@code EffectCards} 的直通路径
     * （{@code 命运的指引} 的 {@code clearCd}），不经过本闸门，天然最高。</p>
     *
     * <h2>★ 2026-11-21 优先级最终映射</h2>
     *
     * <p>按具体 chipId 的显式映射表：美糖 6 &gt; 狙击枪 5 &gt; 猎人腰带 4 &gt; 自适应弹匣 3
     * &gt; 调查员潜能 2 &gt; 其他 1。闸门规则是 {@code pri <= gate.priority()} 就拦下，
     * 所以只有严格更高的一方才胜出；同 tick 被更高优先级抢先时，低优先级方连自己的附加
     * 效果（如弹匣 +1 印记）都不结算 —— 走 {@code canTakeReset} 的 peek，刻意不白给资源。</p>
     *
     * <h2>★ 2026-12-03：潮涌引擎的「重置」印记也进这张表（{@link #RESET_SEAL_CHIP_ID} = 1）</h2>
     *
     * <p>印记必须排在<b>所有</b>冷却类筹码之后（1 = 「其他」档），因为触发时刻本来就最晚
     * （{@code EffectCards#commitUse} 的最后一步，S2 筹码已经跑完）。这保证了用户要的口径：</p>
     *
     * <ul>
     *   <li>本 tick 已有更高优先级筹码（美糖 6 / 狙击 5 / 腰带 4 / 弹匣 3 / 潜能 2）清过冷却
     *       → 印记的 {@code pri(1) <= gate.priority()} 成立、被拦下 → <b>印记不消耗</b>；</li>
     *   <li>没有任何筹码抢先 → 印记拿下闸门并占住 {@code pri=1} → 同 tick 后续任何
     *       {@code pri <= 1} 的重置来源都不再重复触发（「同一 tick 只让一个真正生效」）。</li>
     * </ul>
     *
     * <p>为什么不给印记更高的优先级：印记的触点在所有筹码之后，若把它抬到 6 以上，
     * 就会出现「美糖刚付了 4 点饱食清完冷却 → 印记再清一次空集合还把印记烧掉」，
     * 正是本次要修的「无效消耗」。</p>
     */
    public static int priorityOf(String chipId) {
        // 2026-11-19 用户定稿：改为按具体 chipId 的显式映射表（不再按 ChipSystem 粗分）。
        // 效果牌自身 = Integer.MAX_VALUE，走 occupyResetGate，不经过本方法。
        if (chipId == null) {
            return 1;
        }
        return switch (chipId) {
            case "heal_candy" -> 6;              // 疗愈 / 美味浆果
            case "mark_sniper" -> 5;             // 标记 / 彍弩
            case "gen_belt" -> 4;                // 通用 / 小箱子
            case "investigator_potential" -> 2;  // 调查员潜能
            case RESET_SEAL_CHIP_ID -> 1;        // 合成器的「重置」印记：排在所有冷却类筹码之后
            default -> 1;                        // 其余一律 1
        };
    }

    /** 给一张指定的效果牌（僚机给激光冲击、古籍给最后一张牌） */
    public static void giveCard(ServerPlayer player, String cardId) {
        EffectCards.giveCard(player, cardId);
    }

    /** 给一张指定的效果牌并附加词条（古老典籍 / 备用子弹复制保留原卡词条用） */
    public static void giveCard(ServerPlayer player, String cardId, AffixComponent affix) {
        EffectCards.giveCard(player, cardId, affix);
    }

    /** 给一张随机效果牌（对讲机） */
    public static void giveRandomCard(ServerPlayer player) {
        EffectCards.giveRandomPublic(player);
    }
}
