package net.methanium.veiled.network.payload.photography;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record CameraExposurePayload(UUID matchId, UUID requestId, UUID cameraId, UUID exposureId,
        double focalLengthMm) implements CustomPacketPayload {
    public CameraExposurePayload(UUID matchId, UUID exposureId, double focalLengthMm) {
        this(matchId, new UUID(0, 0), new UUID(0, 0), exposureId, focalLengthMm);
    }
    public CameraExposurePayload(UUID matchId, UUID exposureId) { this(matchId, exposureId, 28.0); }
    public static final Type<CameraExposurePayload> TYPE = new Type<>(Veiled.id("camera_exposure"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CameraExposurePayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeUUID(value.requestId()); buf.writeUUID(value.cameraId());
            buf.writeUUID(value.exposureId()); buf.writeDouble(value.focalLengthMm()); },
        buf -> new CameraExposurePayload(buf.readUUID(), buf.readUUID(), buf.readUUID(), buf.readUUID(), buf.readDouble()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
