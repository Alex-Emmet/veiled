package net.methanium.veiled.network.payload.cartography;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record CartographyEditorSnapshotPayload(UUID sessionId, long revision, String hash, int length,
        int fragments) implements CustomPacketPayload {
    public CartographyEditorSnapshotPayload { CartographyManifestPayload.validate(hash, length, fragments, revision); }
    public static final Type<CartographyEditorSnapshotPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("cartography_editor_snapshot"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CartographyEditorSnapshotPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.sessionId()); buf.writeLong(value.revision()); buf.writeUtf(value.hash(), 64); buf.writeVarInt(value.length()); buf.writeVarInt(value.fragments()); },
        buf -> new CartographyEditorSnapshotPayload(buf.readUUID(), buf.readLong(), buf.readUtf(64), buf.readVarInt(), buf.readVarInt()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
