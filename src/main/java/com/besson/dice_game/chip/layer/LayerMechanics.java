package com.besson.dice_game.chip.layer;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.affix.WuxingRules;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.chip.ability.ChipPhase;
import com.besson.dice_game.mobeffect.Marks;

import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * 六体系的**基础机制**（与具体筹码无关，所有玩家共享）。
 *
 * <p>规格原文的实现口径：</p>
 * <ul>
 *   <li><b>疗愈</b>：受到伤害时立刻扣掉一半（向下取整），并恢复等量生命；</li>
 *   <li><b>方块值</b>：破坏方块 / 进食回 1，上限 20（由 {@link LayerStore#BLOCK_CAP} 兜住）。</li>
 * </ul>
 *
 * <p>赏金的「每层 +10% 星币」公式统一在 {@code data/BountyFormula}
 * （{@code ArenaKillReward} 的击杀结算与 {@code ChipAbilities} 的赏金跑步机都调它），
 * 标记在 {@code mobeffect/Marks}，电量由科技系筹码产出。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class LayerMechanics {

    private LayerMechanics() {
    }

    /** 疗愈：受伤后扣一半层数并回血；若伤害已归零（如水生木抵消）则不扣层；触发木生火时对来源施加等量标记。 */
    @SubscribeEvent
    public static void onHurtPost(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        float dmg = event.getNewDamage();
        LivingEntity attacker = event.getSource().getEntity() instanceof LivingEntity le ? le : null;
        // 挨打类筹码（医疗箱 / 急救绷带 / 防御立场）：任意来源的伤害都要派发一次。
        // 星斗场的伤害也是走 target.hurt() 落地的，所以这里能一并覆盖；
        // 摔落、闪电、虚空这类「无来源」伤害同样有 LivingDamageEvent，因此也能触发。
        // 先按「挨打前」的层数扣一半（向下取整），再派发挨打类筹码：
        // 否则医疗箱 / 急救绷带 / 防御立场先加层，会把这次的扣层算多。
        if (dmg > 0.0F) {
            int heal = LayerStore.get(player, LayerKind.HEAL);
            int lose = heal - (heal / 2);   // 文案：受伤后剩 floor(层数/2)（3→1，1→0）
            if (lose > 0) {
                int spent = LayerStore.spend(player, LayerKind.HEAL, lose);
                if (spent > 0) {
                    player.heal(spent);
                    DiceGameMod.LOGGER.debug("[疗愈] {} 受伤扣 {} 层，回复 {} 生命（剩余 {} 层）",
                            player.getName().getString(), spent, spent, LayerStore.get(player, LayerKind.HEAL));
                    // 木生火：受伤扣疗愈时，对伤害来源施加等同于减少疗愈层数的标记
                    if (WuxingRules.hasWoodToFire(player)
                            && attacker != null
                            && attacker != player
                            && attacker.isAlive()) {
                        Marks.add(player, attacker, spent);
                    }
                }
            }
        }
        ChipEngine.dispatchTaken(player, attacker, Math.max(0, Math.round(dmg)));
    }

    /** 每秒一次的筹码心跳（S10）：悬赏令这类「过一段时间自动施加」的效果挂在这里。 */
    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (player.tickCount % 20 != 0) {
            return;
        }
        ChipEngine.dispatch(ChipPhase.S10_TICK, player, null);
    }

    /**
     * 换维度：玩家实体会被重建，属性修正器与 HUD 同步都可能丢，重新挂一遍并推一次角色/层数快照。
     */
    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            ChipEngine.onPlayerReady(player);
            // 同步 ChipClientState（含 roleId，LayerHud.jobKindColor 依赖它为龙鳞等印记着色）
            com.besson.dice_game.chip.ChipLoadout.sync(player);
            ChipLayerSync.push(player);
        }
    }

    /** 方块值：破坏方块 +1（统一走 BlockRecovery 充能槽入口以吃满水 / 土克水倍率） */
    @SubscribeEvent
    public static void onBlockBreak(BlockEvent.BreakEvent event) {
        if (event.getPlayer() instanceof ServerPlayer player) {
            BlockRecovery.add(player, BlockRecovery.THRESHOLD);
        }
    }

    /** 方块值：进食 +1（统一走 BlockRecovery 充能槽入口以吃满水 / 土克水倍率，顺带派发 S2 进食类筹码） */
    @SubscribeEvent
    public static void onEat(LivingEntityUseItemEvent.Finish event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (!event.getItem().has(DataComponents.FOOD)) {
            return;
        }
        BlockRecovery.add(player, BlockRecovery.THRESHOLD);
        ChipEngine.dispatch(ChipPhase.S2_EAT, player, player);
    }
}
