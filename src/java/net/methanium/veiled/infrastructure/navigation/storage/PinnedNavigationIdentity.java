package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.DigestOutputStream;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.persistence.PathSourceRepository.Allowance;
import net.methanium.veiled.map.persistence.PathSourceRepository.Configuration;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.methanium.veiled.map.persistence.PathSourceScan;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;

/** Identifies what a compiled map was built from. {@link #legacy} covers maps without a path source of their own. */
public record PinnedNavigationIdentity(String pathDigest, String destinationDigest, String compilationFingerprint,
        boolean hasAuthoredIntent) {
    private static final Allowance PAGE = new Allowance(64, 64 * 1024, 128);

    public static PinnedNavigationIdentity legacy(NavigationValidationInput input) {
        return new PinnedNavigationIdentity(input.pathDigest(), NavigationValidationReceipt.digestDestinations(input.destinations()),
            input.compilationFingerprint(), input.hasPaths());
    }

    public static PinnedNavigationIdentity capture(View source, MapDefinition definition, Runnable checkpoint) throws IOException {
        var geometry = new NavigationValidationInput(List.of(), PathNetworkDefinition.EMPTY, definition.boundaryContract(), Map.of());
        var settings = source.routingSettings();
        boolean[] authored = {settings.isPresent()};
        var digest = PackageHashes.sha256Digest();
        var destinations = PackageHashes.sha256Digest();
        destinations.update("veiled-pinned-destinations-v2".getBytes(StandardCharsets.US_ASCII));
        try (var data = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest))) {
            data.writeUTF("veiled-pinned-path-source-v3");
            visit(source, source::points, checkpoint, point -> {
                authored[0] = true;
                data.writeByte(1);
                writeId(data, point.id());
                data.writeDouble(point.x());
                data.writeDouble(point.y());
                data.writeDouble(point.z());
            });
            visit(source, source::links, checkpoint, link -> {
                data.writeByte(2);
                writeId(data, link.id());
                writeId(data, link.fromId());
                writeId(data, link.toId());
                data.writeByte(link.tag());
            });
            visit(source, source::destinations, checkpoint, destination -> {
                data.writeByte(3);
                writeId(data, destination.id());
                String target = DestinationKey.of(destination.target()).digest();
                data.writeUTF(target);
                destinations.update(HexFormat.of().parseHex(
                    DestinationKey.authored(new PositionRegion(destination.target().target(), destination.id())).digest()));
                boolean explicit = source.policy(destination.id())
                    .map(policy -> policy.configuration() == Configuration.EXPLICIT).orElse(false);
                authored[0] |= explicit;
                data.writeBoolean(explicit);
            });
            visit(source, source::approaches, checkpoint, approach -> {
                data.writeByte(4);
                writeId(data, approach.id());
                writeId(data, approach.destinationId());
                writeId(data, approach.pointId());
            });
        }
        var revision = source.revision();
        var paths = HexFormat.of().formatHex(digest.digest());
        String destinationDigest = HexFormat.of().formatHex(destinations.digest());
        var fingerprint = PublicationReceiptBinding.digest(geometry.compilationFingerprint(), revision.mapId().toString(),
            Long.toString(revision.ordinal()), paths, destinationDigest);
        return new PinnedNavigationIdentity(paths, destinationDigest, fingerprint.hex(), authored[0]);
    }

    private static <T> void visit(View source, PathSourceScan.Read<T> read, Runnable checkpoint,
            PathSourceScan.Row<T> row) throws IOException {
        new PathSourceScan<>(source.revision(), read, PAGE).visitRows(checkpoint, row);
    }

    private static void writeId(DataOutputStream output, UUID id) throws IOException {
        output.writeLong(id.getMostSignificantBits());
        output.writeLong(id.getLeastSignificantBits());
    }
}
