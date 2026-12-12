package com.besson.dice_game.data;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/**
 * §138：技能卡自带的养成数据（存在卡物品的 DataComponent 上，而不是玩家 NBT）。
 *
 * <p>参考 Travelers-Backpack 1.21-neoforge 的做法——把「内容」放在 ItemStack 的组件里，
 * 这样卡被取下、放进箱子、丢掉再捡回来，等级与突破状态都跟着卡走。</p>
 *
 * <p>经验不在这里：升级消耗的是玩家自己的原版经验点数（见 {@link RoleState}）。</p>
 *
 * <h2>2026-11-17：只剩 {@code (level, potential)} 两个字段</h2>
 *
 * <p>用户要求「统一印记存储」，于是原先的两个长驻资源字段都迁走了：</p>
 *
 * <ul>
 *   <li>{@code foxfire}（role_22 小狐狸「狐火」）→ {@link RoleSeals#KEY_FOXFIRE}；</li>
 *   <li>{@code seal}（收容生物「印记」）→ <b>直接删除</b>：grep 全仓确认零调用，
 *       是纯死字段。</li>
 * </ul>
 *
 * <p>现在任何角色要新增一种「印记 / 层数 / 累计器」，都走 {@link RoleSeals} 的
 * {@code Map<String, Integer>}，<b>不再</b>改动本 record 的形状与
 * {@link #CODEC} / {@link #STREAM_CODEC}——协议就稳定在这两个字段上。</p>
 *
 * <p>⚠ 本次改动是<b>协议变更</b>（{@code STREAM_CODEC} 从 4 个字段减到 2 个）。
 * 用户明确「不用顾忌旧存档」，所以不做兼容读取：旧存档里的 {@code foxfire} / {@code seal}
 * 会被 codec 忽略（{@code optionalFieldOf} 不报错，只是不再读），等级与潜能照常保留。</p>
 *
 * @param level     1..{@link RoleCurve#MAX_LEVEL}
 * @param potential 潜能是否已突破（= 第 7 级）
 */
public record RoleCardData(int level, boolean potential) {

    /** 新卡的初始状态。 */
    public static final RoleCardData DEFAULT = new RoleCardData(1, false);

    public static final Codec<RoleCardData> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.optionalFieldOf("level", 1).forGetter(RoleCardData::level),
            Codec.BOOL.optionalFieldOf("potential", false).forGetter(RoleCardData::potential))
            .apply(i, RoleCardData::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, RoleCardData> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, RoleCardData::level,
                    ByteBufCodecs.BOOL, RoleCardData::potential,
                    RoleCardData::new);

    public RoleCardData {
        level = Math.max(1, Math.min(RoleCurve.MAX_LEVEL, level));
    }

    public RoleCardData withLevel(int value) {
        return new RoleCardData(value, potential);
    }

    public RoleCardData withPotential(boolean value) {
        return new RoleCardData(level, value);
    }
}
