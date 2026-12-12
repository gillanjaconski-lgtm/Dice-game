package com.besson.dice_game.compat.create.mixin;

import com.besson.dice_game.compat.create.CrankStressBonus;

import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;
import com.besson.dice_game.compat.create.CrankStressTiers;
import com.besson.dice_game.compat.create.CreateDispatch;

import com.simibubi.create.AllItems;
import com.simibubi.create.content.kinetics.crank.HandCrankBlock;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 手摇曲柄的「摇动」钩子：玩家右键 Create 原版手摇曲柄时，
 * 按他的<b>方块值上限</b>档位写入应力加成，并消耗方块值。
 *
 * <h2>★ 为什么挂在 {@code HandCrankBlock#useItemOn} 而不是 BE 的 {@code turn}</h2>
 * <p>{@code HandCrankBlockEntity#turn(boolean)} 只收一个 {@code boolean}
 * （javap 确认），<b>拿不到 Player</b> —— 没有玩家就查不了方块值上限、扣不了方块值、
 * 也判不了延长手柄。而 {@code useItemOn} 的参数是完整的
 * {@code (ItemStack, BlockState, Level, BlockPos, Player, InteractionHand, BlockHitResult)}。</p>
 *
 * <p>更重要的是<b>频率对齐</b>：Create 的饥饿值消耗就写在 {@code useItemOn} 里
 * （javap 实证：{@code player.causeFoodExhaustion(getRotationSpeed() * crankHungerMultiplier)}），
 * 即「<b>每次右键一次</b>」，不是每 tick。挂在同一处，方块值的消耗节奏天然与饥饿值一致。</p>
 *
 * <h2>为什么是 {@code @At("TAIL")}</h2>
 * <p>{@code useItemOn} 开头有 {@code if (player.isSpectator()) return PASS;} 的提前返回。
 * {@code TAIL} 指向方法的<b>最后一个</b> return，旁观者路径不会走到这里 ——
 * 于是旁观者既不消耗方块值、也不写加成，正合需求，不必自己再判一次。</p>
 *
 * <h2>加成与消耗的分离（定稿语义）</h2>
 * <ul>
 *   <li><b>加成是否生效</b> = 是否装备女仆装。<b>与方块值余量无关</b>：
 *       方块值归零后加成仍然生效，方块值只是「消耗源」不是「生效条件」；</li>
 *   <li><b>是否消耗方块值</b> = 方块值 &gt; 0 且<b>没</b>手持延长手柄。
 *       扣不动（{@code spend == 0}）不影响加成，所以不写任何「失败就撤销」的分支；</li>
 *   <li><b>延长手柄（EXTENDO_GRIP）豁免</b>：Create 手持它时跳过饥饿值消耗，
 *       这里同步跳过方块值消耗。用户已确认允许「白嫖」——这是刻意对齐，不是漏洞。</li>
 * </ul>
 *
 * <h2>为什么卸载女仆装后要写 0</h2>
 * <p>加成写在 BE 上、不随装备状态自动消失。若只在「装备了」时写值，
 * 玩家卸下筹码后已摇过的曲柄会一直保留加成。所以这里<b>两个方向都写</b>：
 * 装备了写档位值，没装备写 0。下一次右键即完成清除，不需要额外的失效扫描。</p>
 *
 * <h2>条件加载</h2>
 * <p>本类只由 {@code dice_game.create.mixins.json} 加载，该配置在
 * {@code neoforge.mods.toml} 里带 {@code requiredMods = ["create"]}。
 * 未装 Create 时整个配置不应用，本类不会被触碰。</p>
 */
@Mixin(HandCrankBlock.class)
public abstract class HandCrankUseMixin {

    @Inject(method = "useItemOn", at = @At("TAIL"))
    private void dice_game$applyMaidBonus(ItemStack stack, BlockState state, Level level,
            BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit,
            CallbackInfoReturnable<ItemInteractionResult> cir) {
        // 只在服务端做：方块值是服务端权威数据，动能网络也只在服务端有意义
        if (level.isClientSide || !(player instanceof ServerPlayer sp)) {
            return;
        }

        BlockEntity be = level.getBlockEntity(pos);
        if (!(be instanceof CrankStressBonus crank)) {
            // 理论上不会发生（这个位置的方块就是手摇曲柄）。
            // 取不到就什么都不做，不抛异常、不影响玩家照常摇。
            return;
        }

        // ---- 1. 写应力加成（档位按方块值「上限」） ----
        // CrankStressTiers.bonusCapacityFor 内部已判「装没装女仆装」：
        // 没装返回 0f，于是这里天然完成了「卸下后清除」。
        crank.dice_game$setMaidBonusCapacity(CrankStressTiers.bonusCapacityFor(sp));

        // ---- 2. 消耗方块值 ----
        // 手持延长手柄时豁免，与 Create 跳过饥饿值消耗的做法对齐。
        if (stack.is(AllItems.EXTENDO_GRIP.get())) {
            return;
        }
        // 扣不动就算了：spend 只动增量段，返回 0 表示这次没扣到。
        // 此时加成已经在上面写好了，不受影响 —— 这就是「归零后加成仍生效」。
        LayerStore.spend(sp, LayerKind.BLOCK, CreateDispatch.MAID_CRANK_COST);
    }
}
