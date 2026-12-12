package com.besson.dice_game.affix;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/**
 * 单条词条实例数据（持久化于 {@link AffixComponent}）。
 *
 * @param affixId 词条注册 ID（对应 {@link AffixRegistry}）
 * @param tier    品质档位（蓝 / 紫 / 金）
 * @param roll    档位内随机浮点权重（0.0 ~ 1.0），精炼升档时保留原 roll
 * @param locked  是否锁定（重铸刷新时保留）
 */
public record AffixEntry(String affixId, AffixTier tier, float roll, boolean locked) {

    public static final Codec<AffixEntry> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.STRING.fieldOf("id").forGetter(AffixEntry::affixId),
            AffixTier.CODEC.optionalFieldOf("tier", AffixTier.BLUE).forGetter(AffixEntry::tier),
            Codec.FLOAT.optionalFieldOf("roll", 0.0F).forGetter(AffixEntry::roll),
            Codec.BOOL.optionalFieldOf("locked", false).forGetter(AffixEntry::locked))
            .apply(i, AffixEntry::new));

    public static final StreamCodec<ByteBuf, AffixEntry> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.STRING_UTF8, AffixEntry::affixId,
            AffixTier.STREAM_CODEC, AffixEntry::tier,
            ByteBufCodecs.FLOAT, AffixEntry::roll,
            ByteBufCodecs.BOOL, AffixEntry::locked,
            AffixEntry::new);

    public AffixEntry {
        affixId = affixId == null ? "" : affixId;
        tier = tier == null ? AffixTier.BLUE : tier;
        roll = Float.isFinite(roll) ? Math.max(0.0F, Math.min(1.0F, roll)) : 0.0F;
    }

    public AffixEntry withTier(AffixTier nextTier) {
        return new AffixEntry(affixId, nextTier == null ? tier : nextTier, roll, locked);
    }

    public AffixEntry withLocked(boolean newLocked) {
        return new AffixEntry(affixId, tier, roll, newLocked);
    }
}
