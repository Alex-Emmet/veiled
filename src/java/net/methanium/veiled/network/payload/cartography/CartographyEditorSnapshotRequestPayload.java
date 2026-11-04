package net.methanium.veiled.network.payload.cartography;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record CartographyEditorSnapshotRequestPayload(UUID sessionId, long revision, UUID operationId) implements CustomPacketPayload {
    public CartographyEditorSnapshotRequestPayload(UUID sessionId, long revision) { this(sessionId, revision, null); }
    public static final Type<CartographyEditorSnapshotRequestPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("cartography_editor_snapshot_request"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CartographyEditorSnapshotRequestPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.sessionId()); buf.writeLong(value.revision()); buf.writeBoolean(value.operationId() != null); if (value.operationId() != null) buf.writeUUID(value.operationId()); },
        buf -> new CartographyEditorSnapshotRequestPayload(buf.readUUID(), buf.readLong(), buf.readBoolean() ? buf.readUUID() : null));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
