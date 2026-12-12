package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 -&gt; 服务端：锦鲤「爆回 / CA」按钮意图（只带会话号与动作码，服务端权威校验）。
 *
 * <p>动作码：</p>
 * <ul>
 *   <li>{@link #CANCEL}（0）：取消爆回准备（退还状态 / 未消耗的方块值）；</li>
 *   <li>{@link #ARM}（1）：点击小按钮 → 本次攻击变为爆回；</li>
 *   <li>{@link #GOLD}（2）：长按小按钮 1.0s → 消耗 2 方块值，变为金色强化爆回；</li>
 *   <li>{@link #CA}（3）：爆回动画期间按下的无文案按钮 → 消耗 18 方块值衔接 CA；</li>
 *   <li>{@link #CA_AHEAD}（4）：攻方开启爆回后<b>再次长按</b>准备按钮 → 预排队 CA（判定时才扣 18 方块值）。</li>
 * </ul>
 */
public record ArenaKoiActionPayload(int sid, int action) implements CustomPacketPayload {

    /** 取消爆回准备（再点一次按钮）。 */
    public static final int CANCEL = 0;
    /** 点击：本次攻击变为爆回。 */
    public static final int ARM = 1;
    /** 长按 1.0s：消耗 2 方块值，金色强化爆回。 */
    public static final int GOLD = 2;
    /** 爆回期间衔接 CA：消耗 18 方块值。 */
    /** 爆回期间衔接 CA：消耗 18 方块值。 */
    public static final int CA = 3;
    /** 攻方开启爆回后再次长按准备按钮：预排队 CA（真正扣费发生在本轮判定）。 */
    public static final int CA_AHEAD = 4;

    public static final Type<ArenaKoiActionPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "arena_koi_action"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ArenaKoiActionPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, ArenaKoiActionPayload::sid,
                    ByteBufCodecs.VAR_INT, ArenaKoiActionPayload::action,
                    ArenaKoiActionPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
