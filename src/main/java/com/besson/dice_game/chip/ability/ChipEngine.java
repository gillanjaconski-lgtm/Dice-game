package com.besson.dice_game.chip.ability;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.affix.AffixComponent;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/**
 * 筹码派发器：收集「这个玩家装了什么」→ 按阶段跑能力 → 汇总成一组增量。
 *
 * <p>调用点全在服务端，客户端永远只收结果（防作弊分界）。</p>
 */
public final class ChipEngine {

    /**
     * 正在派发的阶段集合（A13：按 phase 防重入）。
     *
     * <p>原先是单个全局 {@code boolean dispatching}：只要有任何一层派发在进行，
     * 后续所有 {@link #run} 都直接返回 —— 于是「用牌 → 派发 S2_CARD_USE → 给牌 →
     * 派发 S2_CARD_GAIN → 再派发 S7_LAYER」这类<b>嵌套但不同阶段</b>的派发会被整段吞掉，
     * 导致 heal_capsule / heal_tonic_ten 这类 S7_LAYER 能力静默失效。</p>
     *
     * <p>现在只拦「<b>同一阶段</b>的递归重入」（那才是真正会死循环的路径，例如 S7 广播里
     * 再改层数又触发 S7），不同阶段允许嵌套。用 {@link EnumSet} 记录当前正在跑的
     * 阶段，成对 add/remove，并用 try/finally 保证异常也不会把闸门卡死。</p>
     */
    private static final java.util.EnumSet<ChipPhase> DISPATCHING =
            java.util.EnumSet.noneOf(ChipPhase.class);

    private ChipEngine() {
    }

    /**
     * 在某个阶段派发全部能力。
     *
     * @param phase  阶段
     * @param player 筹码持有者（可为 null，表示没有玩家参与）
     * @param target 该阶段的作用对象（可为 null，如 S7/S9）
     */
    public static ChipContext dispatch(ChipPhase phase, ServerPlayer player, LivingEntity target) {
        return run(phase, player, target, 0, 0, null);
    }

    /** S2：使用效果牌（带上牌 id，供「按牌触发」的能力判断） */
    public static ChipContext dispatchCard(ServerPlayer player, String cardId) {
        return dispatchCard(player, cardId, AffixComponent.EMPTY);
    }

    /** S2：使用效果牌（带上牌 id 与清洗后的原卡词条，供古老典籍复制保留） */
    public static ChipContext dispatchCard(ServerPlayer player, String cardId, AffixComponent cardAffix) {
        return run(ChipPhase.S2_CARD_USE, player, null, 0, 0, cardId, 0, cardAffix);
    }

    /**
     * S4e：伤害已经落地，把「实际造成多少」带进上下文。
     *
     * <p>电棍、医疗箱溢出转层这类能力要读 {@code ctx.postDamage}，
     * 所以必须在跑能力之前就写进上下文。</p>
     */
    public static ChipContext dispatchPost(ServerPlayer player, LivingEntity target, int dealt) {
        return run(ChipPhase.S4E_POST, player, target, dealt, 0, null);
    }

    /** S4e（挨打方）：疗愈立场这类「自己受到伤害后」的能力 */
    public static ChipContext dispatchTaken(ServerPlayer player, LivingEntity attacker, int taken) {
        return run(ChipPhase.S4E_TAKEN, player, attacker, taken, 0, null);
    }

    /** S1：把本场掷出的骰点带进上下文（每 5 点 +1 电量、每 10 点 +1 赏金都要它） */
    public static ChipContext dispatchDice(ServerPlayer player, LivingEntity target, int dice) {
        return run(ChipPhase.S1_DICE, player, target, 0, dice, null);
    }

    /**
     * S4e（效果牌）：牌造成的伤害落地后派发。
     *
     * <p>{@code cardId} 一起带进来：标记瞄具、魔术子弹走 S4E_POST（「用牌打人」后结算），
 * 狙击枪的清冷却已改到 {@code S2_CARD_USE}（用任何效果牌即触发，见 ChipAbilities）。
     * 不能跟星斗场伤害混用同一个阶段上下文。</p>
     *
     * @param preMarkLayers 伤害落地<b>之前</b>目标的标记层数（用于「原本是否带标记」的判定）
     */
    public static ChipContext dispatchCardDamage(ServerPlayer player, LivingEntity target,
                                                 String cardId, int dealt, int preMarkLayers) {
        return dispatchCardDamage(player, target, cardId, dealt, preMarkLayers, AffixComponent.EMPTY);
    }

    /**
     * S4e（效果牌）：牌造成的伤害落地后派发（携带清洗后的原卡词条供备用子弹复制保留）。
     */
    public static ChipContext dispatchCardDamage(ServerPlayer player, LivingEntity target,
                                                 String cardId, int dealt, int preMarkLayers,
                                                 AffixComponent cardAffix) {
        return run(ChipPhase.S4E_POST, player, target, dealt, 0, cardId, preMarkLayers, cardAffix);
    }

    /** 兼容旧签名：不提供伤害前快照时按 0 处理（等同于「原本无标记」） */
    public static ChipContext dispatchCardDamage(ServerPlayer player, LivingEntity target,
                                                 String cardId, int dealt) {
        return dispatchCardDamage(player, target, cardId, dealt, 0);
    }

    /** S2：角色主动技能真的放出去了 */
    public static ChipContext dispatchSkillCast(ServerPlayer player, LivingEntity target) {
        return run(ChipPhase.S2_SKILL_CAST, player, target, 0, 0, null);
    }

    private static ChipContext run(ChipPhase phase, ServerPlayer player, LivingEntity target,
                                   int postDamage, int dice, String cardId) {
        return run(phase, player, target, postDamage, dice, cardId, 0, AffixComponent.EMPTY);
    }

    private static ChipContext run(ChipPhase phase, ServerPlayer player, LivingEntity target,
                                   int postDamage, int dice, String cardId, int preMarkLayers,
                                   AffixComponent cardAffix) {
        // 2026-11-17：删掉这里的 ChipAbilities.bootstrap()。
        // 下面 ChipAbilities.of(phase) 内部已经做了幂等初始化，这行是纯重复——
        // 原来是 synchronized 的，等于每次派发白付 15 ns 锁开销。
        ChipContext ctx = new ChipContext(player, target, phase);
        ctx.postDamage = postDamage;
        ctx.dice = dice;
        ctx.cardId = cardId;
        ctx.preMarkLayers = preMarkLayers;
        ctx.cardAffix = cardAffix == null ? AffixComponent.EMPTY : cardAffix;
        if (player == null || DISPATCHING.contains(phase)) {
            // A13：只拦同一阶段的递归重入；不同阶段（S2 嵌套 S7 等）放行
            return ctx;
        }
        DISPATCHING.add(phase);
        try {
            for (ChipAbilities.Binding binding : ChipAbilities.of(phase)) {
                if (!ctx.has(binding.chipId())) {
                    continue;
                }
                try {
                    binding.ability().apply(ctx);
                } catch (RuntimeException ex) {
                    DiceGameMod.LOGGER.error("[筹码] 能力 {} 在阶段 {} 抛异常", binding.chipId(), phase, ex);
                }
            }
        } finally {
            DISPATCHING.remove(phase);
        }
        return ctx;
    }

    /**
     * 装备变化后的重算入口（{@code ChipLoadout#setEquippedIds} 是唯一写入口）。
     *
     * <p>属性修正器与「占位式层数」都在这里重算，靠固定 id 幂等，重复调用不会叠加。</p>
     */
    public static void onLoadoutChanged(ServerPlayer player) {
        ChipPassives.refresh(player);
        ChipBattleBuffs.refreshTonicTen(player);
        // 护齿 / 肾上腺素的「生命 < 50% 时攻击力 +4 / +8」是条件型属性修饰符，
        // 条件（半血）与装备（穿着哪条筹码）任一变化都要重算 ——
        // 装备这一侧就在这里，血量那一侧由 HalfHpEvents 负责。
        // 放在 ChipPassives 之后：静态表已经挂好，这里只在半血时补上条件加成。
        com.besson.dice_game.combat.HalfHpAttribute.refresh(player);
        dispatch(ChipPhase.S9_PASSIVE, player, null);
    }

    /** 登录 / 重生：先重算词条快照再重挂属性修正器（保证随后 ChipLayerSync 读到最新词条数值） */
    public static void onPlayerReady(ServerPlayer player) {
        com.besson.dice_game.affix.AffixSnapshot.rebuild(player);
        onLoadoutChanged(player);
    }

    /** 命中（守方未闪避成功；0 伤害也算命中）。 */
    public static void dispatchHit(ServerPlayer player, LivingEntity target) {
        dispatch(ChipPhase.S4E_HIT, player, target);
    }
}
