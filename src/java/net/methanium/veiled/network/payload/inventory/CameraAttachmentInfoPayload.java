package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record CameraAttachmentInfoPayload(int containerId, UUID cameraId, double lensMinimumMm, double lensMaximumMm,
        String filmType, int remainingExposures, boolean flashInstalled) implements CustomPacketPayload {
    public static final Type<CameraAttachmentInfoPayload> TYPE = new Type<>(Veiled.id("camera_attachment_info"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CameraAttachmentInfoPayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            buf.writeVarInt(value.containerId());
            buf.writeUUID(value.cameraId());
            buf.writeDouble(value.lensMinimumMm());
            buf.writeDouble(value.lensMaximumMm());
            buf.writeUtf(value.filmType(), 32);
            buf.writeVarInt(value.remainingExposures());
            buf.writeBoolean(value.flashInstalled());
        },
        buf -> new CameraAttachmentInfoPayload(buf.readVarInt(), buf.readUUID(), buf.readDouble(), buf.readDouble(),
            buf.readUtf(32), buf.readVarInt(), buf.readBoolean()));

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
