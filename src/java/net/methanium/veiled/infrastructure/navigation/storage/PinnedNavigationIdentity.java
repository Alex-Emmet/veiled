package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.util.HexFormat;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.persistence.PathSourceRepository.Allowance;
import net.methanium.veiled.map.persistence.PathSourceRepository.Configuration;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.methanium.veiled.map.persistence.PathSourceScan;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;

public record PinnedNavigationIdentity(String pathDigest, String destinationDigest, String compilationFingerprint,
        boolean hasAuthoredIntent) {
    private static final Allowance PAGE = new Allowance(64, 64 * 1024, 128);

    static PinnedNavigationIdentity legacy(NavigationValidationInput input) {
        return new PinnedNavigationIdentity(input.pathDigest(), NavigationValidationReceipt.digestDestinations(input.destinations()),
            input.compilationFingerprint(), input.hasPaths());
    }

    public static PinnedNavigationIdentity capture(View source, MapDefinition definition, Runnable checkpoint) throws IOException {
        return capture(source, definition, PagedNavigationFile.STABLE_DESTINATION_FORMAT, checkpoint);
    }

    public static PinnedNavigationIdentity capture(View source, MapDefinition definition, int format, Runnable checkpoint)
            throws IOException {
        boolean stableDestinations = format == PagedNavigationFile.STABLE_DESTINATION_FORMAT;
        var geometry = new NavigationValidationInput(java.util.List.of(), PathNetworkDefinition.EMPTY, definition.boundaryContract(),
            java.util.Map.of());
        boolean[] authored = {false};
        var digest = PackageHashes.sha256Digest();
        var destinations = PackageHashes.sha256Digest();
        String destinationContract = stableDestinations ? "veiled-pinned-destinations-v2" : "veiled-pinned-destinations-v1";
        destinations.update(destinationContract.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        try (var data = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest))) {
            data.writeUTF("veiled-pinned-path-source-v1");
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
                data.writeByte(link.direction() == PathLink.Direction.BOTH ? 2 : 1);
            });
            visit(source, source::destinations, checkpoint, destination -> {
                data.writeByte(3);
                writeId(data, destination.id());
                String target = DestinationKey.of(destination.target()).digest();
                data.writeUTF(target);
                String destinationDigest = stableDestinations
                    ? DestinationKey.authored(new PositionRegion(destination.target().target(), destination.id())).digest()
                    : target;
                destinations.update(HexFormat.of().parseHex(destinationDigest));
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
        var fingerprint = PublicationReceiptBinding.digest(geometry.compilationFingerprint(), revision.mapId().toString(),
            Long.toString(revision.ordinal()), paths);
        String destinationDigest = HexFormat.of().formatHex(destinations.digest());
        if (stableDestinations) {
            fingerprint = PublicationReceiptBinding.digest(fingerprint.hex(), destinationDigest,
                NavigationMetadata.STABLE_DESTINATION_SEMANTICS);
        }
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
