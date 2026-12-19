package com.besson.dice_game.net;

import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 客户端发包的唯一出口。
 *
 * <p>存在的理由：界面关掉、玩家断线、单人档退出这几条路径上，{@code onClose()} 可能比连接更晚执行；
 * 直接 {@code PacketDistributor.sendToServer} 会在连接对象已经拆掉时抛异常——而这类异常发生在
 * 客户端事件线程里就没人接，表现为「另一个客户端退出，我这边的客户端也崩了」。这里统一挡掉。</p>
 */
public final class ClientNet {

    private ClientNet() {
    }

    public static void send(CustomPacketPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() == null || mc.player == null || mc.level == null) {
            return;   // 已经断开，包没必要也不应该发
        }
        PacketDistributor.sendToServer(payload);
    }

    /** 发送词条工坊操作请求到服务端（协议 v53）。 */
    public static void sendAffixAction(AffixWorkshopActionPayload payload) {
        if (payload == null) {
            return;
        }
        send(payload);
    }

    /** 在当前合成屋会话内请求制作一次。 */
    public static void sendCardCraft(UUID sessionId, int requestId, String cardId) {
        if (cardId == null || cardId.isBlank()) {
            return;
        }
        send(new CardCraftActionPayload(sessionId, requestId, false, cardId));
    }

    public static void closeCardCraft(UUID sessionId) {
        send(new CardCraftActionPayload(sessionId, 0, true, ""));
    }
}
