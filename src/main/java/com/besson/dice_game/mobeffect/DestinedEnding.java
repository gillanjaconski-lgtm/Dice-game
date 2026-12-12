package com.besson.dice_game.mobeffect;

import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;

/**
 * 「命定的结局」（role_12 占卜少女潜能）：<b>90s 内星斗场受到的最终伤害 +10%，死亡后给击杀者一张「星愿之力」</b>。
 *
 * <p>自身不带 tick 逻辑、也不带属性修饰符 —— 它是一个<b>状态标记 + 计时器</b>（与
 * {@link ModificationEffect} / 吸血印记 {@code VAMPIRIC_BLOOD} 同构），时长由施加方
 * {@code addEffect} 指定（90s），星斗场内由 {@code ArenaFreeze} 续期（用户已确认接受）。</p>
 *
 * <h2>两个事实判定点（都不在这里，只读「效果在不在」）</h2>
 * <ul>
 *   <li><b>受伤害 +10%</b>：{@code ArenaBattle#computeDamage} 里，守方有本效果时
 *       {@code st.damageMultiplier *= 1.1}（放大伤害，与锦鲤减伤方向相反）。</li>
 *   <li><b>死亡给牌</b>：{@code FortuneTellerPassiveEvents#onDeath}（{@code LivingDeathEvent}）
 *       判死者有本效果 → 给 {@code event.getSource().getEntity()} 一张 {@code wish} 牌。</li>
 * </ul>
 *
 * <p>施加见 {@code FortuneTellerSkillAdapter#applyDestinedEnding}。</p>
 */
public class DestinedEnding extends MobEffect {

    /** 效果颜色（紫色）。 */
    public static final int COLOR = 0x9B59B6;

    public DestinedEnding() {
        super(MobEffectCategory.HARMFUL, COLOR);
    }
}
