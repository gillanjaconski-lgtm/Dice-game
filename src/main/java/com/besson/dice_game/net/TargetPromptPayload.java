package com.besson.dice_game.net;

import java.nio.charset.StandardCharsets;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** One bounded page of an authoritative snapshot. Only the final page is complete. */
public record TargetPromptPayload(int id, String title, String entries, int view, int meta, String source,
        int serverViewDistance, long snapshotId, int pageIndex, boolean complete,
        int scope, boolean allowCrossDimension, boolean allowDynamicTargets) implements CustomPacketPayload {
    public static final int SCOPE_FINITE = 0;
    public static final int SCOPE_UNLIMITED = 1;
    public static final int SCOPE_OPTIONS = 2;

    public TargetPromptPayload {
        validate(id, title, entries, view, meta, source, serverViewDistance, snapshotId, pageIndex,
                complete, scope, allowCrossDimension, allowDynamicTargets);
    }

    public static final Type<TargetPromptPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "target_prompt"));

    public static final StreamCodec<RegistryFriendlyByteBuf, TargetPromptPayload> STREAM_CODEC =
            StreamCodec.of((buf, value) -> {
                validate(value.id, value.title, value.entries, value.view, value.meta, value.source,
                        value.serverViewDistance, value.snapshotId, value.pageIndex, value.complete,
                        value.scope, value.allowCrossDimension, value.allowDynamicTargets);
                int start = buf.writerIndex();
                buf.writeVarInt(value.id);
                writeString(buf, value.title);
                writeString(buf, value.entries);
                buf.writeVarInt(value.view);
                buf.writeVarInt(value.meta);
                writeString(buf, value.source);
                buf.writeVarInt(value.serverViewDistance);
                buf.writeVarLong(value.snapshotId);
                buf.writeVarInt(value.pageIndex);
                buf.writeBoolean(value.complete);
                buf.writeVarInt(value.scope);
                buf.writeBoolean(value.allowCrossDimension);
                buf.writeBoolean(value.allowDynamicTargets);
                TargetPayloadLimits.require(buf.writerIndex() - start <= TargetPayloadLimits.MAX_PACKET_BYTES,
                        "Encoded target payload too large");
            }, buf -> {
                int start = buf.readerIndex();
                TargetPromptPayload value = new TargetPromptPayload(buf.readVarInt(),
                        readString(buf, 128, 512, "title"), readString(buf, 8192, 16384, "entries"),
                        buf.readVarInt(), buf.readVarInt(), readString(buf, 128, 512, "source"),
                        buf.readVarInt(), buf.readVarLong(), buf.readVarInt(), buf.readBoolean(),
                        buf.readVarInt(), buf.readBoolean(), buf.readBoolean());
                TargetPayloadLimits.require(buf.readerIndex() - start <= TargetPayloadLimits.MAX_PACKET_BYTES,
                        "Decoded target payload too large");
                return value;
            });

    private static void writeString(RegistryFriendlyByteBuf buf, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        buf.writeVarInt(bytes.length);
        buf.writeBytes(bytes);
    }

    private static String readString(RegistryFriendlyByteBuf buf, int units, int bytes, String field) {
        int length = buf.readVarInt();
        TargetPayloadLimits.require(length >= 0 && length <= bytes && length <= buf.readableBytes(),
                "Invalid byte length for " + field);
        byte[] encoded = new byte[length];
        buf.readBytes(encoded);
        return TargetPayloadLimits.decodeUtf8(encoded, units, bytes, field);
    }

    private static void validate(int id, String title, String entries, int view, int meta, String source,
            int distance, long snapshotId, int pageIndex, boolean complete, int scope,
            boolean cross, boolean dynamic) {
        TargetPayloadLimits.require(id > 0 && snapshotId > 0 && pageIndex >= 0, "Invalid snapshot identity");
        TargetPayloadLimits.require(view >= 0 && view <= 3 && scope >= 0 && scope <= 2,
                "Invalid target view/scope");
        TargetPayloadLimits.require(meta >= 0 && (meta & ~0x00ffffff) == 0 && (meta & 255) <= 3,
                "Invalid target metadata");
        TargetPayloadLimits.require(distance >= 0 && distance <= 65535, "Invalid simulation distance");
        if (scope == SCOPE_OPTIONS) {
            TargetPayloadLimits.require(view == 3 && pageIndex == 0 && complete && !cross && !dynamic,
                    "Options require one independent page");
        } else {
            TargetPayloadLimits.require(view <= 2, "Invalid entity view");
            TargetPayloadLimits.require(scope != SCOPE_UNLIMITED || (cross && (meta >>> 8) == 0),
                    "Invalid unlimited flags");
            TargetPayloadLimits.require(scope != SCOPE_FINITE || !cross
                    || (meta & 255) == 0 || (meta & 255) == 3, "Finite cross-dimension must be player-only");
        }
        TargetPayloadLimits.checkText(title, "title");
        TargetPayloadLimits.checkSource(source);
        TargetPayloadLimits.checkEntries(entries, scope == SCOPE_OPTIONS);
        int size = TargetPayloadLimits.envelopeBytes(id, title, view, meta, source, distance,
                snapshotId, pageIndex, scope) + TargetPayloadLimits.stringBytes(entries);
        TargetPayloadLimits.require(size <= TargetPayloadLimits.MAX_PACKET_BYTES, "Target packet exceeds budget");
    }

    /** Display radius only; scope, never a zero radius, defines unlimited selection. */
    public static int packMeta(int kind, double range) {
        TargetPayloadLimits.require(kind >= 0 && kind <= 3 && Double.isFinite(range) && range >= 0,
                "Invalid target metadata input");
        int blocks = (int) Math.min(65535L, Math.round(range));
        return (blocks << 8) | kind;
    }

    public int kind() { return meta & 255; }
    public double range() { return (meta >>> 8) & 65535; }

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
