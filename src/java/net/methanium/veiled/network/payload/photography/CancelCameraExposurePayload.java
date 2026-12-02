package net.methanium.veiled.network.payload.photography;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record CancelCameraExposurePayload(UUID matchId, UUID exposureId) implements CustomPacketPayload {
    public static final Type<CancelCameraExposurePayload> TYPE = new Type<>(Veiled.id("cancel_camera_exposure"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CancelCameraExposurePayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeUUID(value.exposureId()); },
        buf -> new CancelCameraExposurePayload(buf.readUUID(), buf.readUUID()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
