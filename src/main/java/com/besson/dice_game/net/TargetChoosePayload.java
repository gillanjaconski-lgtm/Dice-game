package com.besson.dice_game.net;

import java.util.UUID;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** UUID is the only entity identity. entityId is a display hint or a negative option/cancel code. */
public record TargetChoosePayload(int id, long snapshotId, UUID targetUuid, int entityId, int view)
        implements CustomPacketPayload {
    public static final int VIEW_GAZE = 0;
    public static final int VIEW_MAP = 1;
    public static final int VIEW_LIST = 2;

    public TargetChoosePayload {
        validate(id, snapshotId, targetUuid, entityId, view);
    }

    public static final Type<TargetChoosePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "target_choose"));

    public static final StreamCodec<RegistryFriendlyByteBuf, TargetChoosePayload> STREAM_CODEC =
            StreamCodec.of((buf, value) -> {
                validate(value.id, value.snapshotId, value.targetUuid, value.entityId, value.view);
                buf.writeVarInt(value.id);
                buf.writeVarLong(value.snapshotId);
                buf.writeBoolean(value.targetUuid != null);
                if (value.targetUuid != null) {
                    buf.writeUUID(value.targetUuid);
                }
                buf.writeVarInt(value.entityId);
                buf.writeVarInt(value.view);
            }, buf -> new TargetChoosePayload(buf.readVarInt(), buf.readVarLong(),
                    buf.readBoolean() ? buf.readUUID() : null, buf.readVarInt(), buf.readVarInt()));

    private static void validate(int id, long snapshotId, UUID uuid, int entityId, int view) {
        TargetPayloadLimits.require(id > 0 && snapshotId > 0 && view >= VIEW_GAZE && view <= VIEW_LIST,
                "Invalid target choice identity/view");
        TargetPayloadLimits.require(uuid != null || entityId == -1 || entityId <= -1000,
                "Entity choices require UUID");
    }

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
