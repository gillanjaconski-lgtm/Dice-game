package com.besson.dice_game.client.entity;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.entity.YouthMountEntity;
import com.besson.dice_game.net.ClientNet;
import com.besson.dice_game.net.MountInputPayload;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * 客户端每 tick 把「骑乘青春少女坐骑时的 WASD 输入」上报给服务端（<b>兼容保留</b>）。
 *
 * <h2>★ 2026-11-18 客户端权威改造后的定位</h2>
 * <p>物理已改为<b>客户端跑</b>（见 {@code YouthMountEntity#physicsTickClient}：本地直接读
 * {@link Input#up}/{@code down/left/right} 跑物理 + 原版 {@code ServerboundMoveVehiclePacket}
 * 自动上报位置）。<b>本包不再驱动物理</b>——服务端 {@code setMountInput} 只是把输入记下备查，
 * 不参与位置推进。保留本客户端 ticker 是为了：</p>
 * <ul>
 *   <li>协议/注册向后兼容（v39 已注册的 {@code MountInputPayload} 不删，避免连接拒绝）；</li>
 *   <li>未来若服务端需要读「骑手意图」（日志 / 反作弊参考）仍有数据。</li>
 * </ul>
 * <p>它「只在输入变化时发」的性质不变，静止时零流量，开销可忽略。</p>
 *
 * <h2>为什么读 {@link LocalPlayer#input} 而不是 {@code zza/xxa}</h2>
 * <p>{@link Input} 上的原始按键状态 {@code input.up/down/left/right} 是<b>按键级别的权威意图</b>
 * （{@code KeyboardInput.tick} 每 tick 由 {@code options.keyUp.isDown() …} 填充）。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class YouthMountInputClient {

    /** 上次上报的 forward（保持跨 tick，用于「变化才发」）。 */
    private static int lastForward = 0;
    /** 上次上报的 strafe。 */
    private static int lastStrafe = 0;

    private YouthMountInputClient() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) {
            // 离开世界：清掉缓存，避免下次进服第一帧误判「无变化」少发一次。
            lastForward = 0;
            lastStrafe = 0;
            return;
        }

        // 只有骑的正是青春少女坐骑时才上报；否则不上报（避免污染其它载具）。
        Entity vehicle = player.getVehicle();
        if (!(vehicle instanceof YouthMountEntity)) {
            // 下马后清缓存：下次再上车，若按住键，会因「与 0 不同」立即补发一次。
            lastForward = 0;
            lastStrafe = 0;
            return;
        }

        // 读原始按键意图（Automobility 同款：input.up/down/left/right）。
        Input input = player.input;
        if (input == null) {
            return;
        }
        int forward = (input.up ? 1 : 0) - (input.down ? 1 : 0);   // W=+1，S=-1
        int strafe = (input.left ? 1 : 0) - (input.right ? 1 : 0); // A=+1（左），D=-1

        // 变化才发（含首次上车 / 松键回 0）。
        if (forward != lastForward || strafe != lastStrafe) {
            lastForward = forward;
            lastStrafe = strafe;
            ClientNet.send(new MountInputPayload(forward, strafe));
        }
    }
}
