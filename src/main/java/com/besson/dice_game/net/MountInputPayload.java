package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 -&gt; 服务端：骑乘 role_17 青春少女坐骑时的「载具 WASD 输入」（协议 v39 新增）。
 *
 * <h2>★ 2026-11-18：坐骑改「客户端权威」物理后的定位（<b>保留，改用途</b>）</h2>
 * <p>物理已迁到<b>客户端</b>跑（{@code YouthMountEntity#physicsTickClient} 本地读
 * {@code LocalPlayer.input} 跑物理 + 原版 {@code ServerboundMoveVehiclePacket} 自动上报位置）。
 * <b>本包不再驱动物理</b>：服务端处理器 {@code MountInputPayload → setMountInput} 仅把输入
 * 记在实体上备查（日志 / 未来反作弊参考），<b>不写位置、不加速度</b>。</p>
 *
 * <p>保留而不删除：协议 v39 已注册此包，删掉会让旧客户端连接被拒；且「只在变化时发」使静止零流量，
 * 开销可忽略。向后兼容优先。</p>
 *
 * <h2>历史（Bug 2「按 WASD 无法移动」根因，已随客户端权威改造成为背景）</h2>
 * <p>旧服务端物理直接读 {@code rider.zza}/{@code xxa}，但这两个是 {@code LivingEntity} 的客户端本地
 * 输入镜像，服务端 {@code ServerPlayer} 上不随按键实时更新（受 {@code isPassenger()} 守卫 + 每 tick
 * 0.98 衰减），结果物理读到接近 0 → 车不加速。当时用本包把客户端输入主动上报解决。现物理已在客户端跑，
 * 本包的历史职能被 {@code physicsTickClient} 取代。</p>
 *
 * @param forward 前进量：{@code (input.up?1:0)-(input.down?1:0)} → 1=W 前进，-1=S 后退，0=无
 * @param strafe  左右量：{@code (input.left?1:0)-(input.right?1:0)} → 1=A 左，-1=D 右，0=无
 */
public record MountInputPayload(float forward, float strafe) implements CustomPacketPayload {

    public static final Type<MountInputPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "mount_input"));

    public static final StreamCodec<RegistryFriendlyByteBuf, MountInputPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.FLOAT, MountInputPayload::forward,
                    ByteBufCodecs.FLOAT, MountInputPayload::strafe,
                    MountInputPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
