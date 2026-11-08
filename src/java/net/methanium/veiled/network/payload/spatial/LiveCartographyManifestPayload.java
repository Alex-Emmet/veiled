package net.methanium.veiled.network.payload.spatial;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record LiveCartographyManifestPayload(UUID contextId, long sequence, String dimension, String mapId,
        long metadataRevision, String hash, int length, int fragments) implements CustomPacketPayload {
    public LiveCartographyManifestPayload {
        java.util.Objects.requireNonNull(contextId);
        if (sequence < 0 || dimension.isBlank() || mapId.isBlank()) throw new IllegalArgumentException("Invalid live document identity");
        net.methanium.veiled.network.payload.cartography.CartographyManifestPayload.validate(hash, length, fragments, metadataRevision);
    }
    public static final Type<LiveCartographyManifestPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("spatial_cartography_manifest_v1"));
    public static final StreamCodec<RegistryFriendlyByteBuf, LiveCartographyManifestPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.contextId()); buf.writeVarLong(value.sequence()); buf.writeUtf(value.dimension(), 256);
            buf.writeUtf(value.mapId(), 80); buf.writeVarLong(value.metadataRevision()); buf.writeUtf(value.hash(), 64);
            buf.writeVarInt(value.length()); buf.writeVarInt(value.fragments()); },
        buf -> new LiveCartographyManifestPayload(buf.readUUID(), buf.readVarLong(), buf.readUtf(256), buf.readUtf(80), buf.readVarLong(), buf.readUtf(64), buf.readVarInt(), buf.readVarInt()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
