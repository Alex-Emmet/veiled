package net.methanium.veiled.map.persistence;

import static net.methanium.veiled.map.publication.PublicationRepository.*;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.sql.SQLException;
import java.util.HexFormat;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.cartography.model.CartographyReadLease;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import net.methanium.veiled.map.publication.PublicationRepository;

public final class MapDefinitionPublication {
    public static final String MEDIA_KIND = "application/vnd.veiled.map-definition+json";
    private static final String ARCHIVE_MEDIA = "application/vnd.veiled.map-definition";
    public static final int MAX_DOCUMENT_BYTES = MapStore.MAX_DOCUMENT_BYTES;

    public static Compatibility compatibility(MapDefinition definition) {
        return compatibility(definition, definition.hasCartography());
    }

    private static Compatibility compatibility(MapDefinition definition, boolean archive) {
        var dependencies = PublicationReceiptBinding.digest(definition.id(), definition.worldTemplateId(),
            Long.toString(definition.revision()), Long.toString(definition.artifactRevision()));
        return archive
            ? new Compatibility(MapDefinitionEnvelope.FORMAT, "veiled-map-envelope", dependencies, "veiled-installed-map-v2")
            : new Compatibility(definition.schemaVersion(), "veiled-map-json", dependencies, "veiled-installed-map-v1");
    }

    public static void install(PublicationRepository repository, Intent intent, MapDefinition definition)
            throws IOException, SQLException {
        boolean archive = definition.hasCartography();
        repository.install(intent, ArtifactKind.MAP_DEFINITION, owned -> {
            if (archive) MapDefinitionEnvelope.write(owned, definition);
            else try (var output = Files.newBufferedWriter(owned, StandardCharsets.UTF_8)) {
                MapJson.create().toJson(definition, output);
            }
        }, persisted -> {
            long length = Files.size(persisted);
            MapDefinition decoded;
            if (archive) {
                try (var input = new DataInputStream(new BufferedInputStream(Files.newInputStream(persisted)));
                        var opened = MapDefinitionEnvelope.open(input, length, definition.id())) {
                    decoded = validate(opened.definition(), definition.id());
                }
            } else decoded = decode(persisted, definition.id());

            var contract = compatibility(decoded, archive);
            if (!compatibility(definition).equals(contract)) {
                throw new IOException("Published definition does not match the captured map identity");
            }
            var digest = new Digest(PackageHashes.sha256(persisted));
            var blob = new Blob(digest, length, archive ? ARCHIVE_MEDIA : MEDIA_KIND);
            return new ValidatedArtifact(blob, contract, digest);
        });
    }

    public static MapDefinition decode(Path input, String mapId) throws IOException {
        var json = StrictJson.read(input, MAX_DOCUMENT_BYTES);
        return validate(MapStore.decodeSource(json, mapId, true, input.getParent()), mapId);
    }

    public record Opened(MapDefinition definition, CartographyReadLease cartography) implements AutoCloseable {
        @Override public void close() { cartography.retire(); }
    }

    public static Opened open(PublicationRepository repository, CheckedManifest checked, String mapId)
            throws IOException, SQLException {
        if (checked.unavailableReason().isPresent()) throw new IOException(checked.unavailableReason().orElseThrow());
        var receipt = checked.manifest().artifacts().get(ArtifactKind.MAP_DEFINITION);
        if (receipt == null) throw new IOException("Missing published definition " + mapId);
        boolean archive = archiveMedia(receipt.blob());
        var digest = PackageHashes.sha256Digest();
        CartographyReadLease backing = null;
        try (var input = new DataInputStream(new BufferedInputStream(new DigestInputStream(repository.open(receipt.blob()), digest)))) {
            MapDefinition definition;
            if (archive) {
                var opened = MapDefinitionEnvelope.open(input, receipt.blob().byteLength(), mapId);
                backing = MapCartographyFiles.own(mapId, opened.cartography());
                definition = opened.definition();
            } else {
                definition = decodeJson(input, receipt.blob().byteLength(), mapId);
                backing = CartographyReadLease.resident(definition.cartography());
            }
            verifyDigest(receipt, digest);
            return new Opened(verifyDefinition(receipt, definition, archive, mapId), backing);
        } catch (IOException | SQLException | RuntimeException | Error failure) {
            if (backing != null) backing.retire();
            throw failure;
        }
    }

    public static MapDefinition materialize(PublicationRepository repository, Receipt receipt, String mapId, Path metadata,
            PackageScratch scratch, IoCancellation cancellation, int jsonLimit, long archiveLimit) throws IOException, SQLException {
        return materialize(repository, receipt, mapId, metadata, scratch, cancellation, jsonLimit, archiveLimit, true);
    }

    public static MapDefinition materialize(PublicationRepository repository, Receipt receipt, String mapId, Path metadata,
            PackageScratch scratch, IoCancellation cancellation, int jsonLimit, long archiveLimit, boolean resolveCartography)
            throws IOException, SQLException {
        boolean archive = archiveMedia(receipt.blob());
        long length = receipt.blob().byteLength();
        if (!archive && length > jsonLimit) throw new IOException("Published definition exceeds its byte limit");

        Files.createDirectories(metadata.getParent());
        var digest = PackageHashes.sha256Digest();
        try (var input = new DataInputStream(new BufferedInputStream(new DigestInputStream(repository.open(receipt.blob()), digest)))) {
            if (archive) {
                MapDefinitionEnvelope.materialize(input, length, metadata, scratch, cancellation, jsonLimit, archiveLimit);
            } else {
                byte[] json = input.readNBytes(Math.toIntExact(length));
                if (json.length != length || input.read() != -1) throw new IOException("Published definition length differs");
                scratch.write(metadata, json);
            }
            verifyDigest(receipt, digest);
        }
        var json = StrictJson.read(metadata, jsonLimit);
        var definition = resolveCartography ? MapStore.decodeSource(json, mapId, true, metadata.getParent())
            : MapStore.decodeMetadata(json, mapId, true);
        return verifyDefinition(receipt, definition, archive, mapId);
    }

    private static boolean archiveMedia(Blob blob) throws IOException {
        if (ARCHIVE_MEDIA.equals(blob.mediaKind())) return true;
        if (MEDIA_KIND.equals(blob.mediaKind()) && blob.byteLength() <= MAX_DOCUMENT_BYTES) return false;
        throw new IOException("Missing or incompatible published definition");
    }

    private static MapDefinition decodeJson(DataInputStream input, long length, String mapId) throws IOException {
        byte[] bytes = input.readNBytes(Math.toIntExact(length));
        if (bytes.length != length || input.read() != -1) throw new IOException("Published definition length differs");
        return MapStore.decodeSource(StrictJson.parse(bytes), mapId, true);
    }

    private static void verifyDigest(Receipt receipt, java.security.MessageDigest digest) throws IOException {
        if (!HexFormat.of().formatHex(digest.digest()).equals(receipt.blob().digest().hex())) {
            throw new IOException("Published map definition digest differs");
        }
    }

    private static MapDefinition verifyDefinition(Receipt receipt, MapDefinition definition, boolean archive, String mapId)
            throws IOException {
        if (!compatibility(definition, archive).equals(receipt.compatibility())) {
            throw new IOException("Published map definition identity differs " + mapId);
        }
        return validate(definition, mapId);
    }

    private static MapDefinition validate(MapDefinition definition, String mapId) throws IOException {
        try {
            if (!new MapValidationService().validateDefinition(definition).valid()) {
                throw new IOException("Published map definition failed validation " + mapId);
            }
            return definition;
        } catch (UncheckedIOException invalidArchive) {
            throw new IOException("Published map cartography archive failed validation " + mapId, invalidArchive);
        }
    }

    private MapDefinitionPublication() {}
}
