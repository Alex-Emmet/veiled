package net.methanium.veiled.network.payload.photography;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record CameraCaptureRejectedPayload(UUID matchId, UUID requestId, UUID cameraId, String message)
        implements CustomPacketPayload {
    public static final Type<CameraCaptureRejectedPayload> TYPE = new Type<>(Veiled.id("camera_capture_rejected"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CameraCaptureRejectedPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeUUID(value.requestId()); buf.writeUUID(value.cameraId());
            buf.writeUtf(value.message(), 256); },
        buf -> new CameraCaptureRejectedPayload(buf.readUUID(), buf.readUUID(), buf.readUUID(), buf.readUtf(256)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
