package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 → 客户端：网络骇客「科幻显示屏」HUD 指令（阶段三）。
 *
 * <p>由 {@code data.role.NetHackerSkillAdapter} 在选完目标后下发，客户端
 * {@code client.arena.NetHackerFrameHud} 收到后在世界 HUD（{@code RenderGuiEvent.Post}）与
 * 星斗场界面顶层（{@code ScreenEvent.Render.Post}）绘制同一份像素风显示屏。</p>
 *
 * <h2>字段语义</h2>
 * <ul>
 *   <li>{@link #sid()}：
 *       <ul>
 *         <li>{@link #SID_NONE 0} = 延迟阶段（玩家目标，还没开战）。进星斗场后自动把当前场的
 *             sid 绑上去，过渡动画无缝接续；</li>
 *         <li>&gt; 0 = 已绑定本场星斗场（非玩家生物立刻开战）。收到对应 sid 的
 *             {@code ArenaClosePayload} 时关闭；</li>
 *         <li>{@link #SID_CLOSE -1} = 立即关闭 / 清屏（延迟被取消、掉线、开战失败等）。</li>
 *       </ul></li>
 *   <li>{@link #delayTicks()}：过渡出现段时长（tick）。玩家目标 = 20~60（1~3s，按距离线性）；
 *       非玩家生物 = 16（0.80s，与星斗场进场动画 INTRO_GROW 0.35 + INTRO_SHRINK 0.45 同步）。</li>
 *   <li>{@link #role()}：{@link #ROLE_ATTACKER 0} 青蓝（攻方）/{@link #ROLE_DEFENDER 1} 红色（守方）。</li>
 * </ul>
 */
public record NetHackerFxPayload(int sid, int delayTicks, int role) implements CustomPacketPayload {

    /** 攻方：青蓝（{@code frames_cyan.png} / {@code steady_cyan.png} …）。 */
    public static final int ROLE_ATTACKER = 0;
    /** 守方：红色（{@code frames_red.png} / {@code steady_red.png} …）。 */
    public static final int ROLE_DEFENDER = 1;

    /** 延迟阶段（还没有星斗场会话号）。 */
    public static final int SID_NONE = 0;
    /** 立即关闭 / 清除 HUD。 */
    public static final int SID_CLOSE = -1;

    public static final Type<NetHackerFxPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "nethacker_fx"));

    public static final StreamCodec<RegistryFriendlyByteBuf, NetHackerFxPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, NetHackerFxPayload::sid,
                    ByteBufCodecs.VAR_INT, NetHackerFxPayload::delayTicks,
                    ByteBufCodecs.VAR_INT, NetHackerFxPayload::role,
                    NetHackerFxPayload::new);

    /** 关闭指令（{@code sid = -1}）。 */
    public static NetHackerFxPayload close(int role) {
        return new NetHackerFxPayload(SID_CLOSE, 0, role);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
