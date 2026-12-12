package com.besson.dice_game.client.chip;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.net.AirJumpPayload;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 两底鞋（{@code block_shoes}）与幻想鞘翅（{@code block_elytra}）的客户端入口：
 * 抓「跳跃键上升沿 + 人在空中」，按装了什么各自发一次意图包。
 *
 * <p>两个筹码都在时**同一次按键同时触发**：先请求起滑翔（服务端置滑翔标志），
 * 再本地补一次 {@code jumpFromGround()} 并上报空中跳（扣 2 点方块值）。
 * 顺序不能反：起滑翔要求“没在滑翔”，而空中跳会先改一次速度。</p>
 *
 * <p>本地 {@code jumpFromGround()} 是为了保住玩家当前的水平速度——如果让服务端
 * 写 {@code deltaMovement} + {@code hurtMarked}，{@code ClientboundSetEntityMotionPacket}
 * 会用服务端的旧速度覆盖本地，表现就是“走路起跳跳不远”。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class ChipAirJumpClient {

    private static boolean lastJumpDown;

    private ChipAirJumpClient() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.screen != null || !mc.mouseHandler.isMouseGrabbed()) {
            lastJumpDown = false;
            return;
        }
        boolean down = mc.options.keyJump.isDown();
        boolean rising = down && !lastJumpDown;
        lastJumpDown = down;
        if (!rising) {
            return;
        }
        // 本地先做最粗的过滤，省掉明显无效的包；真正判定仍在服务端
        if (player.onGround() || player.isInWater() || player.isInLava() || player.onClimbable()
                || player.isPassenger() || player.isFallFlying() || player.getAbilities().flying) {
            return;
        }
        boolean shoes = ChipClientState.equipped.contains("block_shoes");
        boolean elytra = ChipClientState.equipped.contains("block_elytra");

        // ① 幻想鞘翅：请求起滑翔（服务端复核装配、冷却与方块值）
        if (elytra && LayerClientState.canAffordBlock(1)) {
            PacketDistributor.sendToServer(
                    com.besson.dice_game.net.ElytraStartPayload.INSTANCE);
        }
        // ② 两底鞋：本地预测这一跳 + 上报扣值
        if (shoes && LayerClientState.canAffordBlock(2)) {
            player.jumpFromGround();
            player.resetFallDistance();
            PacketDistributor.sendToServer(AirJumpPayload.INSTANCE);
        }
    }
}
