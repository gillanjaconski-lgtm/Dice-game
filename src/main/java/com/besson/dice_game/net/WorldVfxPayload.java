package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 → 客户端 视觉特效广播包。
 *
 * <ul>
 *   <li>{@link #KIND_DUEL_RING_ON} / {@link #KIND_DUEL_RING_OFF}：同步决斗中实体 id（供旁观者渲染脚下红蓝双色旋转光环）；</li>
 *   <li>{@link #KIND_TELEPORT_DEPART} / {@link #KIND_TELEPORT_ARRIVE}：传送起跳/落地青色光环与上升光柱；</li>
 *   <li>{@link #KIND_WISH_SPIRAL}：星愿之力深蓝+紫色螺旋上升飘带；</li>
 *   <li>{@link #KIND_FIREWORK_BURST}：二踢脚（定向爆破）命中的彩色烟花爆炸演出；</li>
 *   <li>{@link #KIND_LASER_BEAM}：激光命中处的红色信标光柱（粗细快速缩放抖动）。</li>
 * </ul>
 */
public record WorldVfxPayload(int kind, int entityId, double x, double y, double z)
        implements CustomPacketPayload {

    public static final int KIND_DUEL_RING_ON = 1;
    public static final int KIND_DUEL_RING_OFF = 2;
    public static final int KIND_TELEPORT_DEPART = 3;
    public static final int KIND_TELEPORT_ARRIVE = 4;
    public static final int KIND_WISH_SPIRAL = 5;
    public static final int KIND_FIREWORK_BURST = 6;
    public static final int KIND_LASER_BEAM = 7;


    public static final Type<WorldVfxPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "world_vfx"));

    public static final StreamCodec<ByteBuf, WorldVfxPayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, WorldVfxPayload::kind,
            ByteBufCodecs.VAR_INT, WorldVfxPayload::entityId,
            ByteBufCodecs.DOUBLE, WorldVfxPayload::x,
            ByteBufCodecs.DOUBLE, WorldVfxPayload::y,
            ByteBufCodecs.DOUBLE, WorldVfxPayload::z,
            WorldVfxPayload::new
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
