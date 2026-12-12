package com.besson.dice_game.chip;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;
import com.besson.dice_game.combat.duel.DuelTag;

import net.minecraft.server.level.ServerPlayer;

/**
 * 两底鞋（{@code block_shoes}）：空中多段跳，每次 2 点方块值。
 *
 * <p>参考 MoePus/MoesTweaks 的两段 mixin（`LocalPlayerMixinDoubleJmp` +
 * `ServerPlayerMixinDoubleJmp`，证据见
 * {@code 2026.11.11-两底鞋与鞘翅-参考模组代码证据.md}），但**不引 mixin**：
 * 那个 mixin 只是「在 aiStep 末尾判断跳跃键 → 再跳一次 → 清摔落距离」，
 * 用「客户端跳跃键上升沿发包 + 服务端校验后跳」可以等价实现，
 * 代价是一次往返延迟（同一台机/局域网无感）。</p>
 *
 * <p>三个判定细节（照 MoeTweaks 的语义）：</p>
 * <ul>
 *   <li>必须有跳跃<b>上升沿</b>：按住不放不能连跳（MoeTweaks 用 {@code lastJumpInput}）。</li>
 *   <li>落地才算「新的一次滞空」—— 我们没有次数上限，只有方块值上限，所以不需要计数复位，
 *       但仍要拒绝在地面上的请求，否则等于「原地无限跳」。</li>
 *   <li>跳完必须 {@code resetFallDistance()}：{@code jumpFromGround()} 内部已经做了，
 *       这里再显式做一次是为了防止落地前一段的摔落距离被带到下一段。</li>
 * </ul>
 */
public final class ChipAirJump {

    public static final String CHIP = "block_shoes";

    /** 每次空中跳消耗的方块值 */
    public static final int COST = 2;

    private ChipAirJump() {
    }

    /** 服务端校验并执行一次空中跳；返回是否真的跳了 */
    public static boolean jump(ServerPlayer player) {
        if (player == null || player.isRemoved() || !player.isAlive()) {
            return false;
        }
        if (!ChipLoadout.equippedIds(player).contains(CHIP)) {
            return false;
        }
        if (DuelTag.isDueling(player)) {
            return false;
        }
        if (player.onGround() || player.isInWater() || player.isInLava() || player.onClimbable()
                || player.isPassenger() || player.isFallFlying() || player.isSpectator()
                || player.getAbilities().flying) {
            return false;
        }
        // 创造模式免消耗（LayerStore.spend 内部处理），但仍要求装了方块系筹码
        if (!LayerStore.canAfford(player, LayerKind.BLOCK, COST)) {
            return false;
        }
        if (LayerStore.spend(player, LayerKind.BLOCK, COST) < COST) {
            return false;
        }
        // 冲量由客户端预测（ChipAirJumpClient 里直接 jumpFromGround），服务端只记账：
        // 服务端写 deltaMovement 会走 ClientboundSetEntityMotionPacket，把客户端算好的
        // 水平动量整段覆盖掉 —— 走路起跳会明显「跳不远」，疾跑因为原版有冲刺加成不明显。
        player.resetFallDistance();
        DiceGameMod.LOGGER.debug("[筹码] 两底鞋：{} 空中再跳，剩余方块值 {}",
                player.getGameProfile().getName(), LayerStore.get(player, LayerKind.BLOCK));
        return true;
    }
}
