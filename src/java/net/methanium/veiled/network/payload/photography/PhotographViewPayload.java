package net.methanium.veiled.network.payload.photography;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record PhotographViewPayload(UUID matchId, UUID requestId, UUID photoId, byte[] jpeg, String dimension,
        double x, double y, double z, float yaw, float pitch, String phase, UUID targetEntityId)
        implements CustomPacketPayload {
    public static final int MAX_BYTES = 256 * 1024;
    public static final Type<PhotographViewPayload> TYPE = new Type<>(Veiled.id("photograph_view"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PhotographViewPayload> CODEC = StreamCodec.of(
        (buf, value) -> { if (value.jpeg.length > MAX_BYTES) throw new IllegalArgumentException("Photo is too large");
            buf.writeUUID(value.matchId); buf.writeUUID(value.requestId); buf.writeUUID(value.photoId);
            buf.writeVarInt(value.jpeg.length); buf.writeBytes(value.jpeg);
            buf.writeUtf(value.dimension, 256); buf.writeDouble(value.x); buf.writeDouble(value.y); buf.writeDouble(value.z);
            buf.writeFloat(value.yaw); buf.writeFloat(value.pitch); buf.writeUtf(value.phase, 64);
            buf.writeBoolean(value.targetEntityId != null); if (value.targetEntityId != null) buf.writeUUID(value.targetEntityId); },
        buf -> { UUID match = buf.readUUID(); UUID request = buf.readUUID(); UUID photo = buf.readUUID(); int length = buf.readVarInt();
            if (length < 1 || length > MAX_BYTES || length > buf.readableBytes()) throw new IllegalArgumentException("Invalid photo length");
            byte[] bytes = new byte[length]; buf.readBytes(bytes);
            return new PhotographViewPayload(match, request, photo, bytes, buf.readUtf(256), buf.readDouble(), buf.readDouble(),
                buf.readDouble(), buf.readFloat(), buf.readFloat(), buf.readUtf(64), buf.readBoolean() ? buf.readUUID() : null); });
    public PhotographViewPayload(UUID matchId, UUID photoId, byte[] jpeg) {
        this(matchId, photoId, photoId, jpeg, "", 0, 0, 0, 0, 0, "", null);
    }
    public PhotographViewPayload { jpeg = jpeg.clone(); }
    @Override public byte[] jpeg() { return jpeg.clone(); }
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
