package com.besson.dice_game.affix;

import javax.annotation.Nullable;

import com.mojang.serialization.Codec;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/**
 * 词条品质档位：蓝（低档）/ 紫（中档）/ 金（高档及专属机制）。
 */
public enum AffixTier {

    BLUE(0, "蓝", 0xFF55AAFF),
    PURPLE(1, "紫", 0xFFC066FF),
    GOLD(2, "金", 0xFFFFD359);

    public static final Codec<AffixTier> CODEC = Codec.INT.xmap(AffixTier::byId, AffixTier::id);

    public static final StreamCodec<ByteBuf, AffixTier> STREAM_CODEC =
            ByteBufCodecs.VAR_INT.map(AffixTier::byId, AffixTier::id);

    private final int id;
    private final String label;
    private final int argb;

    AffixTier(int id, String label, int argb) {
        this.id = id;
        this.label = label;
        this.argb = argb;
    }

    public int id() {
        return id;
    }

    public String label() {
        return label;
    }

    public int argb() {
        return argb;
    }

    public int rgb() {
        return argb & 0x00FFFFFF;
    }

    /** 精炼目标档位：蓝 → 紫，紫 → 金，金返回 null。 */
    @Nullable
    public AffixTier next() {
        return switch (this) {
            case BLUE -> PURPLE;
            case PURPLE -> GOLD;
            case GOLD -> null;
        };
    }

    /** 按编号查找，越界回退至 {@link #BLUE}。 */
    public static AffixTier byId(int id) {
        return switch (id) {
            case 1 -> PURPLE;
            case 2 -> GOLD;
            default -> BLUE;
        };
    }
}
