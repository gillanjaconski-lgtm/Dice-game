package com.besson.dice_game.gametest;

import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;

/** 仅在内存收集服务端单播。使用原版骑乘和受伤逻辑，FakePlayer 会直接拒绝上车。 */
final class TestPlayer extends ServerPlayer {
    private final List<CustomPacketPayload> packets = new ArrayList<>();
    private boolean spectator;

    TestPlayer(GameTestHelper helper, String name) {
        super(helper.getLevel().getServer(), helper.getLevel(), new GameProfile(UUID.randomUUID(), name),
                ClientInformation.createDefault());
        BlockPos pos = helper.absolutePos(new BlockPos(1, 1, 1));
        setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        connection = new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND), this,
                CommonListenerCookie.createInitial(getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket custom) packets.add(custom.payload());
            }
            @Override public void send(Packet<?> packet, PacketSendListener listener) { send(packet); }
        };
    }

    @Override public boolean isCreative() { return false; }
    @Override public boolean isSpectator() { return spectator; }
    void spectator(boolean value) { spectator = value; }
    void clearPackets() { packets.clear(); }
    int count(Class<?> type) { return (int) packets.stream().filter(type::isInstance).count(); }

    <T extends CustomPacketPayload> T last(Class<T> type) {
        for (var packet : packets.reversed()) if (type.isInstance(packet)) return type.cast(packet);
        throw new IllegalStateException("没有收到 " + type.getSimpleName());
    }
}
