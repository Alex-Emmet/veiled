package net.methanium.veiled.network.payload.photography;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record OpenCameraPayload(UUID matchId, UUID cameraId, double minFocalLength, double maxFocalLength,
        double focalLengthMm, int flashUses, int filmExposures, boolean mainHand)
        implements CustomPacketPayload {
    public OpenCameraPayload(UUID matchId, UUID cameraId, double minFocalLength, double maxFocalLength) {
        this(matchId, cameraId, minFocalLength, maxFocalLength, minFocalLength, 0, 0, true);
    }
    public OpenCameraPayload(UUID matchId, UUID cameraId, double minFocalLength, double maxFocalLength,
            double focalLengthMm, int flashUses, int filmExposures) {
        this(matchId, cameraId, minFocalLength, maxFocalLength, focalLengthMm, flashUses, filmExposures, true);
    }
    public static final Type<OpenCameraPayload> TYPE = new Type<>(Veiled.id("open_camera"));
    public static final StreamCodec<RegistryFriendlyByteBuf, OpenCameraPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeUUID(value.cameraId());
            buf.writeDouble(value.minFocalLength()); buf.writeDouble(value.maxFocalLength());
            buf.writeDouble(value.focalLengthMm()); buf.writeVarInt(value.flashUses()); buf.writeVarInt(value.filmExposures());
            buf.writeBoolean(value.mainHand()); },
        buf -> new OpenCameraPayload(buf.readUUID(), buf.readUUID(), buf.readDouble(), buf.readDouble(), buf.readDouble(),
            buf.readVarInt(), buf.readVarInt(), buf.readBoolean()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
