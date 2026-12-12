package com.besson.dice_game.chip.ability;

import java.util.List;

import com.besson.dice_game.affix.AffixComponent;
import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/**
 * 一次派发的上下文（L2Hostility {@code TraitEffectCache} 的思路：事件级缓存）。
 *
 * <p>同一阶段内十几条能力会反复问「有没有装 X」「目标几层标记」，
 * 所以装备列表与层数在这里只读一次，避免每条能力都去解析 NBT。</p>
 *
 * <p>伤害修三件套语义：</p>
 * <ul>
 *   <li>{@link #percent} —— 加到 Σ百分比（正=增伤，负=减伤）；</li>
 *   <li>{@link #flat} —— 加到最终伤害（正=增伤，负=减伤）；</li>
 *   <li>{@link #attack} —— 直接加到攻方面板攻击（S4b 专用）；</li>
 *   <li>{@link #multiplier} —— 独立乘算（乘进 {@code damageMultiplier}）。</li>
 * </ul>
 */
public final class ChipContext {

    public final ServerPlayer player;
    public final LivingEntity target;
    public final ChipPhase phase;

    private List<String> loadout;

    public double percent;
    public int flat;
    public int attack;
    public double multiplier = 1.0D;

    /** S4e：本回合实际造成的伤害 */
    public int postDamage;
    /**
     * S4e：<b>伤害落地之前</b>目标的标记层数快照。
     *
     * <p>为什么需要它：标记瞄具 {@code mark_sight} 和备用子弹 {@code mark_bullet}
     * 都注册在 {@link ChipPhase#S4E_POST}，派发顺序按登记顺序（瞄具在前）。
     * 瞄具会先给目标 +1 标记，于是子弹再读 {@code Marks.layers(target)} 就永远 &gt; 0 ——
     * 等于「没标记也能触发复制」，与文案「若目标持有标记」不符。</p>
     *
     * <p>所以凡是「判定目标是否<b>原本</b>带标记」的能力都必须读这个快照，
     * 而不是读实时层数。由 {@code ChipHooks.cardDamage} 在 {@code ArenaDamage.apply}
     * 之前写入。</p>
     */
    public int preMarkLayers;
    /** S1：本场掷出的骰点 */
    public int dice;
    /** S2：正在使用的效果牌 id */
    public String cardId;
    /** S2 / S4e：正在使用的效果牌词条（已清洗剥离防无限刷词条，供古老典籍/备用子弹复制保留） */
    public AffixComponent cardAffix = AffixComponent.EMPTY;
    /** S4e：这次伤害是否由效果牌造成 */
    public boolean cardDamage;

    /** 放过链上是否已被某个面具认领（行侠面具优先，不义面具见此处为 true 就跳过） */
    public boolean spareDone;

    ChipContext(ServerPlayer player, LivingEntity target, ChipPhase phase) {
        this.player = player;
        this.target = target;
        this.phase = phase;
    }

    /** 该玩家是否装备了这条筹码 */
    public boolean has(String chipId) {
        if (player == null) {
            return false;
        }
        if (loadout == null) {
            loadout = ChipLoadout.equippedIds(player);
        }
        return loadout.contains(chipId);
    }

    public int layers(LayerKind kind) {
        return player == null ? 0 : LayerStore.get(player, kind);
    }

    public void addPercent(double value) {
        percent += value;
    }

    public void addFlat(int value) {
        flat += value;
    }

    public void addAttack(int value) {
        attack += value;
    }

    public void multiply(double value) {
        multiplier *= value;
    }
}
