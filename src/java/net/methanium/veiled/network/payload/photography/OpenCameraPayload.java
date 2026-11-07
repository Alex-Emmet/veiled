package net.methanium.veiled.network.payload.photography;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record OpenCameraPayload(UUID matchId, UUID cameraId, double minFocalLength, double maxFocalLength,
        double focalLengthMm, boolean flashInstalled, int filmExposures, boolean mainHand, boolean filmInstalled)
        implements CustomPacketPayload {
    public OpenCameraPayload(UUID matchId, UUID cameraId, double minFocalLength, double maxFocalLength) {
        this(matchId, cameraId, minFocalLength, maxFocalLength, minFocalLength, false, 0, true, false);
    }
    public OpenCameraPayload(UUID matchId, UUID cameraId, double minFocalLength, double maxFocalLength,
            double focalLengthMm, boolean flashInstalled, int filmExposures) {
        this(matchId, cameraId, minFocalLength, maxFocalLength, focalLengthMm, flashInstalled, filmExposures, true,
            filmExposures > 0);
    }
    public static final Type<OpenCameraPayload> TYPE = new Type<>(Veiled.id("open_camera"));
    public static final StreamCodec<RegistryFriendlyByteBuf, OpenCameraPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeUUID(value.cameraId());
            buf.writeDouble(value.minFocalLength()); buf.writeDouble(value.maxFocalLength());
            buf.writeDouble(value.focalLengthMm()); buf.writeBoolean(value.flashInstalled());
            buf.writeVarInt(value.filmExposures());
            buf.writeBoolean(value.mainHand()); buf.writeBoolean(value.filmInstalled()); },
        buf -> new OpenCameraPayload(buf.readUUID(), buf.readUUID(), buf.readDouble(), buf.readDouble(), buf.readDouble(),
            buf.readBoolean(), buf.readVarInt(), buf.readBoolean(), buf.readBoolean()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
