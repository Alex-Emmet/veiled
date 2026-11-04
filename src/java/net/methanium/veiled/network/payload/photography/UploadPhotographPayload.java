package net.methanium.veiled.network.payload.photography;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record UploadPhotographPayload(UUID matchId, UUID exposureId, byte[] jpeg) implements CustomPacketPayload {
    public static final int MAX_BYTES = 256 * 1024;
    public static final Type<UploadPhotographPayload> TYPE = new Type<>(Veiled.id("upload_photograph"));
    public static final StreamCodec<RegistryFriendlyByteBuf, UploadPhotographPayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            if (value.jpeg().length > MAX_BYTES) throw new IllegalArgumentException("Photograph upload is too large");
            buf.writeUUID(value.matchId()); buf.writeUUID(value.exposureId()); buf.writeVarInt(value.jpeg().length);
            buf.writeBytes(value.jpeg());
        }, buf -> {
            UUID match = buf.readUUID(); UUID exposure = buf.readUUID(); int length = buf.readVarInt();
            if (length < 1 || length > MAX_BYTES || length > buf.readableBytes()) {
                throw new IllegalArgumentException("Invalid photograph upload length");
            }
            byte[] image = new byte[length]; buf.readBytes(image);
            return new UploadPhotographPayload(match, exposure, image);
        });
    public UploadPhotographPayload { jpeg = jpeg.clone(); }
    @Override public byte[] jpeg() { return jpeg.clone(); }
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
