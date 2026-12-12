package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 筹码层数：只带「有层数的筹码」，值变化时才发（事件驱动，无 tick）。 */
public record ChipStackPayload(java.util.Map<String, Integer> stacks) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<ChipStackPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(
                    DiceGameMod.MOD_ID, "chip_stacks"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ChipStackPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buf, p) -> {
                        java.util.Map<String, Integer> m =
                                p.stacks() == null ? java.util.Map.of() : p.stacks();
                        buf.writeVarInt(m.size());
                        for (java.util.Map.Entry<String, Integer> e : m.entrySet()) {
                            buf.writeUtf(e.getKey(), 64);
                            buf.writeVarInt(e.getValue() == null ? 0 : e.getValue());
                        }
                    },
                    buf -> {
                        int count = buf.readVarInt();
                        // 上限防御：脏包/恶意包声称有 1e9 个筹码条目时不要真的 new 一个大 Map
                        if (count < 0 || count > 64) {
                            throw new IllegalArgumentException("非法筹码层数条目数: " + count);
                        }
                        java.util.Map<String, Integer> m = new java.util.HashMap<>(Math.max(4, count));
                        for (int i = 0; i < count; i++) {
                            String key = buf.readUtf(64);
                            m.put(key, buf.readVarInt());
                        }
                        return new ChipStackPayload(m);
                    });

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
