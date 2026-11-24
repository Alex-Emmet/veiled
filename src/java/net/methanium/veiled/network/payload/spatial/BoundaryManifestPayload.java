package net.methanium.veiled.network.payload.spatial;

import java.util.Objects;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.boundary.BoundaryGeometryTransfer;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.methanium.veiled.spatial.SpatialContextId;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record BoundaryManifestPayload(SpatialContextId contextId, long contextSequence, long boundaryRevision,
        int compilerVersion, String digest, int length) implements CustomPacketPayload {
    public static final Type<BoundaryManifestPayload> TYPE = new Type<>(Veiled.id("spatial_boundary_manifest_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, BoundaryManifestPayload> CODEC =
        StreamCodec.of((out, manifest) -> manifest.write(out), BoundaryManifestPayload::read);

    public BoundaryManifestPayload {
        Objects.requireNonNull(contextId);
        if (contextSequence < 0 || boundaryRevision < 0 || compilerVersion != BoundaryGeometryContract.V2.compilerVersion()
                || digest.length() != 64 || !digest.chars().allMatch(c -> c >= '0' && c <= '9' || c >= 'a' && c <= 'f')
                || length <= 0 || length > BoundaryGeometryTransfer.MAX_BYTES)
            throw new IllegalArgumentException("Invalid boundary manifest");
    }

    public int pageCount() {
        return Math.ceilDiv(length, BoundaryGeometryTransfer.PAGE_BYTES);
    }

    public int pageLength(int index) {
        Objects.checkIndex(index, pageCount());
        return Math.min(BoundaryGeometryTransfer.PAGE_BYTES, length - index * BoundaryGeometryTransfer.PAGE_BYTES);
    }

    void write(FriendlyByteBuf out) {
        out.writeUUID(contextId.value());
        out.writeVarLong(contextSequence);
        out.writeVarLong(boundaryRevision);
        out.writeVarInt(compilerVersion);
        out.writeUtf(digest, 64);
        out.writeVarInt(length);
    }

    static BoundaryManifestPayload read(FriendlyByteBuf in) {
        return new BoundaryManifestPayload(new SpatialContextId(in.readUUID()), in.readVarLong(), in.readVarLong(),
            in.readVarInt(), in.readUtf(64), in.readVarInt());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
