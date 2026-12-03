package net.methanium.veiled.network.payload.gameplay.spatial;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationFragmentLayout;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactCodec;
import net.methanium.veiled.map.navigation.NavigationRoutingPolicy;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record NavigationManifestPayload(UUID matchId, long contextSequence, String dimension, long revision,
        String hash, long length, int fragments, String pageHeader) implements CustomPacketPayload {
    private static final int ROOT_HEX_LENGTH = PagedNavigationFile.ROUTING_HEADER_BYTES * 2;

    public NavigationManifestPayload(UUID id, String dimension, long revision, String hash, int length, int fragments) {
        this(id, 0, dimension, revision, hash, length, fragments);
    }

    public NavigationManifestPayload(UUID id, long sequence, String dimension, long revision, String hash, int length, int fragments) {
        this(id, sequence, dimension, revision, hash, length, fragments, "");
    }

    public NavigationManifestPayload {
        if (contextSequence < 0 || !hash.matches("[0-9a-f]{64}") || revision < 0)
            throw new IllegalArgumentException("Invalid navigation manifest");
        if (pageHeader.isEmpty()) {
            if (length <= 0 || length > NavigationArtifactCodec.MAX_BYTES
                    || fragments != NavigationFragmentLayout.count(length, NavigationTransferData.FRAGMENT_BYTES))
                throw new IllegalArgumentException("Invalid legacy navigation layout");
        } else if (length <= 0 || fragments != 0
                || (pageHeader.length() != PagedNavigationFile.CURRENT_HEADER_BYTES * 2
                && pageHeader.length() != PagedNavigationFile.HEADER_BYTES * 2
                && pageHeader.length() != PagedNavigationFile.SHARDED_HEADER_BYTES * 2 && pageHeader.length() != ROOT_HEX_LENGTH)
                || !pageHeader.matches("[0-9a-f]+")) {
            throw new IllegalArgumentException("Invalid paged navigation layout");
        } else {
            try {
                var header = java.util.HexFormat.of().parseHex(pageHeader);
                int format = PagedNavigationFile.version(header);
                if (MapCompatibility.authoredProofFormat(format) && format != PagedNavigationFile.CORRIDOR_ENVELOPE_FORMAT)
                    throw new IllegalArgumentException("Obsolete corridor proof navigation requires republication");
                if (PagedNavigationFile.revision(header) != revision)
                    throw new IllegalArgumentException("Invalid paged navigation revision");
            } catch (java.io.IOException invalid) {
                throw new IllegalArgumentException("Invalid paged navigation root", invalid);
            }
        }
    }

    public boolean paged() { return !pageHeader.isEmpty(); }

    public NavigationRoutingPolicy routingPolicy() {
        if (!paged()) return NavigationRoutingPolicy.LEGACY_PREFERRED;
        try {
            return policy(PagedNavigationFile.version(java.util.HexFormat.of().parseHex(pageHeader)));
        } catch (java.io.IOException invalid) {
            throw new IllegalStateException("Validated navigation manifest has an invalid format", invalid);
        }
    }

    private static NavigationRoutingPolicy policy(int format) {
        return MapCompatibility.authoredProofFormat(format)
            ? NavigationRoutingPolicy.AUTHORED_REQUIRED : NavigationRoutingPolicy.LEGACY_PREFERRED;
    }

    public static final Type<NavigationManifestPayload> TYPE = new Type<>(Veiled.id("spatial_navigation_manifest_v8"));
    public static final StreamCodec<RegistryFriendlyByteBuf, NavigationManifestPayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            NavigationWireSource.write(buf, value.matchId(), value.contextSequence(), value.hash());
            buf.writeUtf(value.dimension(), 256);
            buf.writeLong(value.revision());
            buf.writeVarLong(value.length());
            buf.writeVarInt(value.fragments());
            buf.writeUtf(value.pageHeader(), ROOT_HEX_LENGTH);
        },
        buf -> {
            var source = NavigationWireSource.read(buf);
            return new NavigationManifestPayload(source.match(), source.sequence(), buf.readUtf(256), buf.readLong(),
                source.hash(), buf.readVarLong(), buf.readVarInt(), buf.readUtf(ROOT_HEX_LENGTH));
        });

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
