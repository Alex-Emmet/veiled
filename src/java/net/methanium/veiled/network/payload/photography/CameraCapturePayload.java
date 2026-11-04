package net.methanium.veiled.network.payload.photography;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record CameraCapturePayload(UUID matchId, UUID requestId, UUID cameraId, double focalLengthMm, boolean flash)
        implements CustomPacketPayload {
    public CameraCapturePayload(UUID matchId, UUID cameraId, double focalLengthMm, boolean flash) {
        this(matchId, UUID.randomUUID(), cameraId, focalLengthMm, flash);
    }

    public static final Type<CameraCapturePayload> TYPE = new Type<>(Veiled.id("camera_capture"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CameraCapturePayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeUUID(value.requestId()); buf.writeUUID(value.cameraId());
            buf.writeDouble(value.focalLengthMm()); buf.writeBoolean(value.flash()); },
        buf -> new CameraCapturePayload(buf.readUUID(), buf.readUUID(), buf.readUUID(), buf.readDouble(), buf.readBoolean()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
