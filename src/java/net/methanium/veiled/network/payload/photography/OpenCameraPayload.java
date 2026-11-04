package net.methanium.veiled.network.payload.photography;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record OpenCameraPayload(UUID matchId, UUID cameraId, double minFocalLength, double maxFocalLength)
        implements CustomPacketPayload {
    public static final Type<OpenCameraPayload> TYPE = new Type<>(Veiled.id("open_camera"));
    public static final StreamCodec<RegistryFriendlyByteBuf, OpenCameraPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeUUID(value.cameraId());
            buf.writeDouble(value.minFocalLength()); buf.writeDouble(value.maxFocalLength()); },
        buf -> new OpenCameraPayload(buf.readUUID(), buf.readUUID(), buf.readDouble(), buf.readDouble()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
