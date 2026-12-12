package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 -&gt; 客户端：技能表盘状态（§135，§159 扩成三环）。
 *
 * <p>三环含义（用户 m16366）：</p>
 * <ul>
 *   <li>外环白环 + 黑幕扇形 = 主动技能冷却（{@code remain/total}）；</li>
 *   <li>内圈黄圆 = 本技能<b>自身持续时间</b>（{@code durRemain/durTotal}，如小狐狸追击 90s）；</li>
 *   <li>内圈浅蓝圆 = <b>副技能（潜能突破主动）</b>冷却（{@code subRemain/subTotal}）。</li>
 * </ul>
 *
 * <p>黄与浅蓝在同一个内圈位置、互斥：有持续时间的技能没有副技能冷却，反之亦然。
 * 三个字段都为 0 时表盘整体隐藏。</p>
 */
public record SkillCdPayload(int remain, int total,
                             int durRemain, int durTotal,
                             int subRemain, int subTotal) implements CustomPacketPayload {

    public static final Type<SkillCdPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "skill_cd"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SkillCdPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buf, p) -> {
                        buf.writeVarInt(p.remain());
                        buf.writeVarInt(p.total());
                        buf.writeVarInt(p.durRemain());
                        buf.writeVarInt(p.durTotal());
                        buf.writeVarInt(p.subRemain());
                        buf.writeVarInt(p.subTotal());
                    },
                    buf -> new SkillCdPayload(
                            buf.readVarInt(), buf.readVarInt(),
                            buf.readVarInt(), buf.readVarInt(),
                            buf.readVarInt(), buf.readVarInt()));

    /** 只有冷却，没有持续时间与副技能。 */
    public static SkillCdPayload cooldown(int remain, int total) {
        return new SkillCdPayload(remain, total, 0, 0, 0, 0);
    }

    /** 冷却 + 自身持续时间（黄圈）。 */
    public static SkillCdPayload withDuration(int remain, int total, int durRemain, int durTotal) {
        return new SkillCdPayload(remain, total, durRemain, durTotal, 0, 0);
    }

    /** 冷却 + 副技能冷却（浅蓝圈）。 */
    public static SkillCdPayload withSub(int remain, int total, int subRemain, int subTotal) {
        return new SkillCdPayload(remain, total, 0, 0, subRemain, subTotal);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
