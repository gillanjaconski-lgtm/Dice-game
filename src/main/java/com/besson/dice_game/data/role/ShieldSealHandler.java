package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ChipSeals;
import com.besson.dice_game.net.NoticePayload;
import com.besson.dice_game.seal.SealDef;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 「护盾」印记的伤害拦截（role_05 仓鼠球）。
 *
 * <h2>语义（文案 {@code 角色升级文案.txt:78-82}）</h2>
 *
 * <pre>
 * "护盾"：上限1，受到伤害时层数-1，拦截此次伤害。
 * 潜能突破："护盾"的效果变为"下次受到伤害时，拦截此次伤害并获得5秒的抗性提升5"。
 * </pre>
 *
 * <h2>拦截时序 —— 与 {@link com.besson.dice_game.chip.ChipLethalGuard} 同款</h2>
 *
 * <p>挂 {@link LivingDamageEvent.Pre}，用 <b>{@code event.setNewDamage(0.0F)}</b> 把这次伤害清零，
 * <b>不是</b> {@code setCanceled(true)}：</p>
 *
 * <ul>
 *   <li>{@code ChipLethalGuard}（不死图腾）用的就是 {@code setNewDamage(0)}——照抄它的范式，
 *       因为星斗场伤害走 {@code ArenaDamage#apply → target.hurt()}，前置事件把 newDamage 清零后
 *       {@code hurt()} 实际不扣血；</li>
 *   <li>于是 {@code ArenaDamage#apply} 里 {@code int applied = before - getHealth()} 算出 0，
 *       <b>虚拟值也不扣</b>——这正是「拦截 = 不掉血」想要的效果；</li>
 *   <li>不用 {@code setCanceled}：原版 {@code LivingEntity#hurt} 对已 cancel 的 Pre 事件有特殊
 *       早退分支，可能连带跳过无敌帧/击退处理，与 {@code setNewDamage(0)} 的「伤害为 0 但流程走完」
 *       语义不同。跟既有图腾保持一致更安全。</li>
 * </ul>
 *
 * <h2>★ 潜能：拦截后额外 5 秒抗性提升 5</h2>
 *
 * <p>用 {@code shield_boost} 附属键区分（施加时烘好的）：为 1 才追加剧性提升。
 * 「抗性提升 5」= <b>amplifier 4</b>（等级 V = (4+1)×5 = 25 点 = 100% 减伤），
 * 与 {@code NunSkillAdapter#RESISTANCE_AMPLIFIER} 同源同值。持续 {@code 5 * 20 = 100} tick。</p>
 *
 * <p><b>决斗中被续期是设计如此</b>：{@code ArenaFreeze#onEffectExpired} 会把到期效果顶到 400 tick
 * 并反复续——这是<b>决斗期间丢失 buff 时间的补偿机制</b>（用户 2026-11-17 确认：所有 buff 一律允许
 * 被星斗场续期）。所以这里<b>不做</b>任何「精确 5 秒」的补丁，直接按 5 秒挂上去即可；
 * 决斗中它自然被续期，正是期望行为。<b>不改 {@code ArenaFreeze}</b>（用户明确要求不动）。</p>
 *
 * <h2>非星斗伤害也拦</h2>
 *
 * <p>文案只说「受到伤害时」，没限定星斗场——所以原版近战、摔落、火焰等任何 {@code LivingDamageEvent.Pre}
 * 都会消耗护盾并拦一次。这也与「护盾」作为通用防御印记的直觉一致。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class ShieldSealHandler {

    /** 「抗性提升 5」= amplifier 4 = 等级 V = 100% 减伤（与 NunSkillAdapter 同源）。 */
    public static final int RESISTANCE_AMPLIFIER = 4;

    /** 潜能抗性提升持续时间：5 秒。 */
    public static final int RESISTANCE_TICKS = 5 * 20;

    private ShieldSealHandler() {
    }

    @SubscribeEvent
    public static void onDamagePre(LivingDamageEvent.Pre event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        DamageSource source = event.getSource();
        if (source != null && (source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)
                || source.is(DamageTypes.GENERIC_KILL)
                || source.is(DamageTypes.FELL_OUT_OF_WORLD))) {
            return;
        }
        // 没有伤害就不用拦（避免 setNewDamage(0) 在 0 伤害时白白消耗护盾）。
        if (event.getNewDamage() <= 0.0F) {
            return;
        }
        if (ChipSeals.get(player, HamsterGirlSkillAdapter.KEY_SHIELD) <= 0) {
            return;
        }

        // ① 消耗护盾（上限 1，直接清零）+ 清掉附属的潜能标记。
        boolean boosted = ChipSeals.get(player, HamsterGirlSkillAdapter.KEY_SHIELD_BOOST) > 0;
        ChipSeals.clear(player, HamsterGirlSkillAdapter.KEY_SHIELD);
        ChipSeals.clear(player, HamsterGirlSkillAdapter.KEY_SHIELD_BOOST);

        // ② 拦截本次伤害（清零 → hurt() 不扣血 → ArenaDamage.applied = 0）。
        event.setNewDamage(0.0F);

        // ③ 潜能：额外 5 秒抗性提升 V（amplifier 4 = 100% 减伤）。
        if (boosted) {
            player.addEffect(new MobEffectInstance(
                    MobEffects.DAMAGE_RESISTANCE, RESISTANCE_TICKS, RESISTANCE_AMPLIFIER, false, true, true));
        }

        // ④ 层数清零 → 推包刷新目标 HUD（护盾图标消失）。
        com.besson.dice_game.chip.layer.ChipLayerSync.push(player);

        DiceGameMod.LOGGER.info("[仓鼠球] 护盾拦截：{}（潜能={}）",
                player.getName().getString(), boosted);
    }

    /**
     * 死亡清零护盾（用户 2026-11-17：「护盾是抵挡伤害的，死亡时就说明护盾已经没了，清零。」）。
     *
     * <p><b>为什么挂在 {@link LivingDeathEvent} 且用 LOWEST</b>：</p>
     *
     * <ul>
     *   <li>死亡后 {@code PlayerDataKeep} 在 {@code PlayerEvent.Clone}（{@code isWasDeath}）里把整棵
     *       {@code persistentData} 合并到新实体——若不在此刻先清，护盾会跟到重生后的玩家身上。
     *       所以必须在<b>死亡当次</b>清，而不是重生后清（重生后新实体已经拿到旧数据了）；</li>
     *   <li>用 {@link EventPriority#LOWEST}：不死图腾（{@code ChipLethalGuard}，HIGHEST）会
     *       {@code setCanceled(true)} 取消死亡。取消后死亡没发生，护盾不该清——放在 LOWEST 且
     *       先判 {@code event.isCanceled()}，被取消就跳过；</li>
     *   <li>真正的清零逻辑在 {@link ChipSeals#clearOnDeath}：它按 {@link SealDef.SealStore#CHIP}
     *       分流只清护盾这类玩家 NBT 印记，并连带清 {@code shield_boost} 附属键，
     *       不会误伤死亡不清零的「重置」印记。</li>
     * </ul>
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (event.isCanceled() || !(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        int cleared = ChipSeals.clearOnDeath(player);
        if (cleared > 0) {
            // 层数清零 → 推包刷新（此时玩家即将重生，HUD 也会在重生后重置，双保险）。
            com.besson.dice_game.chip.layer.ChipLayerSync.push(player);
            DiceGameMod.LOGGER.info("[仓鼠球] 死亡清零护盾印记 {} 项：{}",
                    cleared, player.getName().getString());
        }
    }
}
