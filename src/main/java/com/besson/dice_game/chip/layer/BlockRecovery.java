package com.besson.dice_game.chip.layer;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.affix.WuxingRules;

import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.living.LivingEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * 方块值（{@code BLOCK}）的恢复：照抄原版饥饿值的「隐藏充能槽」（exhaustion）。
 *
 * <p>原版口径（{@code FoodData#addExhaustion} / {@code FoodData#tick}）：
 * 挖掘 / 攻击 / 跳跃 / 受伤都往一个隐藏的 float 计量里加数，累计 <b>&gt; 4.0</b> 就扣掉 4.0，
 * 再让饥饿值 -1（有饱和度时先扣饱和度）。这个隐藏计量就是玩家说的「充能槽」。</p>
 *
 * <p><b>我们只抄累加与阈值，不碰饥饿值</b>（2026-11-10 裁定：饥饿值是原版内容，不改）：
 * 槽满一次就 {@code LayerStore.add(BLOCK, 1)}，饥饿值原样不动。</p>
 *
 * <p>三条来源：</p>
 * <ul>
 *   <li><b>行为累加</b>：数值按 2026-11-10 裁定放大（挖掘 0.05、攻击 0.15、跳跃 0.1、受伤 0.3）。
 *       <b>疾跑里程不计</b>（裁定 §1）。</li>
 *   <li><b>被动回复</b>：每 80 tick（4 秒）直接 +1 点（2026-11-11 裁定；旧口径「每 20 tick +0.15、
 *       约 27 秒 1 点」已作废，实现见 {@link #PASSIVE_TICKS} 与 {@link #onPlayerTick}）。</li>
 *   <li><b>进食</b>：吃一份食物按营养值加充能（4 营养 = 1 点方块值），
 *       这样「靠食物恢复」才有实感（原版吃饭加的是营养/饱和度，不产生 exhaustion）。</li>
 * </ul>
 *
 * <p>只对「上限 &gt; 0」的玩家记数 —— 没装方块系筹码时上限是 0，压根不累加（企划 §17）。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class BlockRecovery {

    /** 隐藏充能槽（单位与原版 exhaustion 一致） */
    private static final String KEY_CHARGE = "dice_game_block_charge";

    /** 原版阈值：{@code FoodData#tick} 里 {@code exhaustionLevel > 4.0F} 结算一次（相当于 1 点方块值） */
    public static final float THRESHOLD = 4.0F;

    /** 与原版 {@code causeFoodExhaustion} 同一组来源，但数值按本模组手感放大（2026-11-10 裁定） */
    private static final float MINE_BLOCK = 0.05F;
    private static final float ATTACK = 0.15F;
    private static final float JUMP = 0.1F;
    private static final float HURT = 0.3F;

    /** 被动回复：每 4 秒（80 tick）直接 +1 点（2026-11-11 裁定） */
    private static final int PASSIVE_TICKS = 80;

    /** 进食：营养值 × 该系数（4 营养 = 1 点方块值 = 一个满槽） */
    private static final float FOOD_PER_NUTRITION = 0.25F;

    private BlockRecovery() {
    }

    @SubscribeEvent
    public static void onBreak(BlockEvent.BreakEvent event) {
        if (event.getPlayer() instanceof ServerPlayer player) {
            add(player, MINE_BLOCK);
        }
    }

    @SubscribeEvent
    public static void onJump(LivingEvent.LivingJumpEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            add(player, JUMP);
        }
    }

    @SubscribeEvent
    public static void onAttack(AttackEntityEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            add(player, ATTACK);
        }
    }

    @SubscribeEvent
    public static void onHurt(LivingDamageEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            add(player, HURT);
        }
    }

    /** 进食：按营养值补充能槽 */
    @SubscribeEvent
    public static void onEat(LivingEntityUseItemEvent.Finish event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        var food = event.getItem().get(DataComponents.FOOD);
        if (food == null) {
            return;
        }
        add(player, food.nutrition() * FOOD_PER_NUTRITION * THRESHOLD);
    }

    /** 被动回复：每 4 秒补 1 满槽充能（统一走 {@link #add} 入口，吃满水属性 / 土克水倍率） */
    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (player.tickCount % PASSIVE_TICKS != 0) {
            return;
        }
        add(player, THRESHOLD);
    }

    /**
     * 往方块值隐藏充能槽中加数并结算：先乘以五行（水 / 土克水）回复效率倍率，每满 4.0 换 1 点方块值。
     *
     * @param baseAmount 本次对应的基础 exhaustion 量（4.0F 等价于基础 1 点方块值）
     */
    public static void add(ServerPlayer player, float baseAmount) {
        if (player == null || baseAmount <= 0.0F) {
            return;
        }
        double mult = WuxingRules.blockRecoveryMultiplier(player);
        if (mult <= 0.0D) {
            return;
        }
        float amount = (float) (baseAmount * mult);
        if (amount <= 0.0F) {
            return;
        }
        int cap = LayerStore.cap(player, LayerKind.BLOCK);
        if (cap <= 0) {
            return; // 没装方块系筹码：上限 0，不记数
        }
        if (LayerStore.get(player, LayerKind.BLOCK) >= cap) {
            return; // 已满：槽不再累计
        }
        var data = player.getPersistentData();
        float charge = data.getFloat(KEY_CHARGE) + amount;
        while (charge >= THRESHOLD) {
            charge -= THRESHOLD;
            LayerStore.add(player, LayerKind.BLOCK, 1);
            if (LayerStore.get(player, LayerKind.BLOCK) >= cap) {
                charge = 0.0F; // 到上限后剩余充能作废
                break;
            }
        }
        // 原版 addExhaustion 也把总量夹在 40.0
        data.putFloat(KEY_CHARGE, Math.min(charge, 40.0F));
    }
}
