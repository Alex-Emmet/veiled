package net.methanium.veiled.network.payload.photography;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record CancelCameraCaptureRequestPayload(UUID matchId, UUID requestId, UUID cameraId) implements CustomPacketPayload {
    public static final Type<CancelCameraCaptureRequestPayload> TYPE =
        new Type<>(Veiled.id("cancel_camera_capture_request"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CancelCameraCaptureRequestPayload> CODEC =
        StreamCodec.of((buf, value) -> {
            buf.writeUUID(value.matchId()); buf.writeUUID(value.requestId()); buf.writeUUID(value.cameraId());
        }, buf -> new CancelCameraCaptureRequestPayload(buf.readUUID(), buf.readUUID(), buf.readUUID()));

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
