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
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.function.Consumer;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.cartography.model.CartographyReadLease;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.map.publication.OpticalPublication;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.map.publication.PublicationProducts;
import net.methanium.veiled.map.publication.PublishedOpticalEvidence;
import net.methanium.veiled.map.validation.StaticOpticalEvidence;

public final class MapDefinitionPublication {
    public static final String MEDIA_KIND = "application/vnd.veiled.map-definition+json";
    private static final String ARCHIVE_MEDIA = "application/vnd.veiled.map-definition";
    public static final int MAX_DOCUMENT_BYTES = MapStore.MAX_DOCUMENT_BYTES;

    public static Compatibility compatibility(MapDefinition definition) {
        return compatibility(definition, definition.hasCartography() ? MapDefinitionEnvelope.FORMAT : 0);
    }

    static Compatibility compatibility(MapDefinition definition, int envelopeFormat) {
        var dependencies = PublicationReceiptBinding.digest(definition.id(), definition.worldTemplateId(),
            Long.toString(definition.revision()), Long.toString(definition.artifactRevision()));
        return switch (envelopeFormat) {
            case 0 -> new Compatibility(definition.schemaVersion(), "veiled-map-json", dependencies, "veiled-installed-map-v1");
            case MapDefinitionEnvelope.FORMAT ->
                new Compatibility(envelopeFormat, "veiled-map-envelope", dependencies, "veiled-installed-map-v2");
            case MapDefinitionEnvelope.BOUND_FORMAT ->
                new Compatibility(envelopeFormat, "veiled-map-envelope", dependencies, "veiled-installed-map-v3");
            case MapDefinitionEnvelope.OPTICAL_FORMAT ->
                new Compatibility(envelopeFormat, "veiled-map-envelope", dependencies, "veiled-installed-map-v4");
            default -> throw new IllegalArgumentException("Unregistered map definition envelope format");
        };
    }

    public static void install(PublicationRepository repository, Intent intent, MapDefinition definition)
            throws IOException, SQLException {
        var expected = intent.compatibility(ArtifactKind.MAP_DEFINITION);
        if (compatibility(definition, MapDefinitionEnvelope.BOUND_FORMAT).equals(expected)) {
            var receipts = repository.installedArtifacts(intent);
            var products = new EnumMap<ArtifactKind, PublicationProducts.ProductRef>(ArtifactKind.class);
            receipts.forEach((kind, receipt) -> {
                if (PublicationProducts.revisioned(kind)) {
                    products.put(kind, new PublicationProducts.ProductRef(kind, receipt,
                        definition.worldTemplateId(), definition.artifactRevision()));
                }
            });
            install(repository, intent, definition, receipts, products);
        } else if (compatibility(definition, MapDefinitionEnvelope.OPTICAL_FORMAT).equals(expected)) {
            installOptical(repository, intent, definition, null, Map.of(), null);
        } else {
            install(repository, intent, definition, null, Map.of());
        }
    }

    static void install(PublicationRepository repository, Intent intent, MapDefinition definition,
            Map<ArtifactKind, Receipt> receipts, Map<ArtifactKind, PublicationProducts.ProductRef> products)
            throws IOException, SQLException {
        int format = receipts != null ? MapDefinitionEnvelope.BOUND_FORMAT
            : definition.hasCartography() ? MapDefinitionEnvelope.FORMAT : 0;
        install(repository, intent, definition, receipts, products, format, null);
    }

    static void installOptical(PublicationRepository repository, Intent intent, MapDefinition definition,
            Map<ArtifactKind, Receipt> receipts, Map<ArtifactKind, PublicationProducts.ProductRef> products,
            StaticOpticalEvidence evidence) throws IOException, SQLException {
        install(repository, intent, definition, receipts, products, MapDefinitionEnvelope.OPTICAL_FORMAT,
            PublishedOpticalEvidence.encode(evidence, intent.worldSnapshot(), definition));
    }

    private static void install(PublicationRepository repository, Intent intent, MapDefinition definition,
            Map<ArtifactKind, Receipt> receipts, Map<ArtifactKind, PublicationProducts.ProductRef> products,
            int format, byte[] optical) throws IOException, SQLException {
        var expected = compatibility(definition, format);
        boolean archive = format != 0;
        byte[] bindings = receipts == null ? null : PublicationProducts.bind(receipts, products);
        var attachments = new MapDefinitionEnvelope.Attachments(format, bindings, optical);
        repository.install(intent, ArtifactKind.MAP_DEFINITION, owned -> {
            if (archive) MapDefinitionEnvelope.write(owned, definition, attachments);
            else try (var output = Files.newBufferedWriter(owned, StandardCharsets.UTF_8)) {
                MapJson.create().toJson(definition, output);
            }
        }, persisted -> {
            long length = Files.size(persisted);
            MapDefinition decoded;
            int writtenFormat = 0;
            if (archive) {
                try (var input = new DataInputStream(new BufferedInputStream(Files.newInputStream(persisted)));
                        var opened = MapDefinitionEnvelope.open(input, length, definition.id())) {
                    decoded = validate(opened.definition(), definition.id());
                    writtenFormat = opened.attachments().format();
                    byte[] writtenBindings = opened.attachments().bindings();
                    if (receipts != null) {
                        if (writtenBindings == null) throw new IOException("Missing publication product bindings");
                        PublicationProducts.resolve(decoded, receipts, writtenBindings).requireIdentities(products);
                    }
                    byte[] writtenOptical = opened.attachments().optical();
                    if (!java.util.Arrays.equals(writtenOptical, optical)
                            || writtenOptical != null && PublishedOpticalEvidence.read(writtenOptical, intent.worldSnapshot(), decoded)
                                .status() != PublishedOpticalEvidence.Status.AVAILABLE) {
                        throw new IOException("Published optical metadata does not match the admitted capture");
                    }
                }
            } else decoded = decode(persisted, definition.id());

            var contract = compatibility(decoded, writtenFormat);
            if (!expected.equals(contract)) {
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

    public record Opened(MapDefinition definition, CartographyReadLease cartography, PublicationProducts products,
            PublishedOpticalEvidence optical) implements AutoCloseable {
        @Override public void close() { cartography.retire(); }
    }

    public record Materialized(MapDefinition definition, PublicationProducts products, PublishedOpticalEvidence optical) {}

    public static Opened open(PublicationRepository repository, CheckedManifest checked, String mapId)
            throws IOException, SQLException {
        if (checked.unavailableReason().isPresent()) throw new IOException(checked.unavailableReason().orElseThrow());
        return open(checked.manifest(), mapId, (kind, receipt) -> repository.open(receipt.blob()), true);
    }

    public static Opened open(PublicationLease lease, String mapId) throws IOException, SQLException {
        return open(lease.checked().manifest(), mapId, (kind, receipt) -> lease.open(kind), true);
    }

    public static String readTemplateReference(PublicationRepository repository, Manifest manifest, String mapId)
            throws IOException, SQLException {
        try (var opened = open(manifest, mapId, (kind, receipt) -> repository.open(receipt.blob()), false)) {
            return opened.definition().worldTemplateId();
        }
    }

    @FunctionalInterface
    private interface ArtifactInput {
        java.io.InputStream open(ArtifactKind kind, Receipt receipt) throws IOException, SQLException;
    }

    private static Opened open(Manifest manifest, String mapId, ArtifactInput source, boolean resolveCartography)
            throws IOException, SQLException {
        var receipt = definitionReceipt(manifest, mapId);
        boolean archive = archiveMedia(receipt.blob());
        var digest = PackageHashes.sha256Digest();
        CartographyReadLease backing = null;
        try (var input = new DataInputStream(new BufferedInputStream(
                new DigestInputStream(source.open(ArtifactKind.MAP_DEFINITION, receipt), digest)))) {
            MapDefinition definition;
            var attachments = new MapDefinitionEnvelope.Attachments(0, null, null);
            if (archive) {
                var opened = resolveCartography ? MapDefinitionEnvelope.open(input, receipt.blob().byteLength(), mapId)
                    : MapDefinitionEnvelope.readMetadata(input, receipt.blob().byteLength(), mapId);
                backing = opened.cartography() == null ? CartographyReadLease.resident(opened.definition().cartography())
                    : MapCartographyFiles.own(mapId, opened.cartography());
                definition = opened.definition();
                attachments = opened.attachments();
            } else {
                definition = decodeJson(input, receipt.blob().byteLength(), mapId);
                backing = CartographyReadLease.resident(definition.cartography());
            }
            verifyDigest(receipt, digest);
            definition = verifyDefinition(receipt, definition, attachments.format(), mapId);
            var products = resolveCartography ? PublicationProducts.resolve(manifest, definition, attachments.bindings()) : null;
            var optical = resolveCartography ? readOptical(manifest, definition, products, attachments.optical(), source)
                : PublishedOpticalEvidence.UNPUBLISHED;
            return new Opened(definition, backing, products, optical);
        } catch (IOException | SQLException | RuntimeException | Error failure) {
            if (backing != null) backing.retire();
            throw failure;
        }
    }

    public static Materialized materialize(PublicationRepository repository, Manifest manifest, String mapId, Path metadata,
            PackageScratch scratch, IoCancellation cancellation, int jsonLimit, long archiveLimit, boolean resolveCartography,
            Consumer<CartographyReadLease> ownCartography)
            throws IOException, SQLException {
        var receipt = definitionReceipt(manifest, mapId);
        long length = receipt.blob().byteLength();
        boolean archive = archiveMedia(receipt.blob());
        if (!archive && length > jsonLimit) throw new IOException("Published definition exceeds its byte limit");

        Files.createDirectories(metadata.getParent());
        var digest = PackageHashes.sha256Digest();
        var attachments = new MapDefinitionEnvelope.Attachments(0, null, null);
        try (var input = new DataInputStream(new BufferedInputStream(new DigestInputStream(repository.open(receipt.blob()), digest)))) {
            if (archive) {
                attachments = MapDefinitionEnvelope.materialize(input, length, metadata, scratch, cancellation, jsonLimit, archiveLimit);
            } else {
                byte[] json = input.readNBytes(Math.toIntExact(length));
                if (json.length != length || input.read() != -1) throw new IOException("Published definition length differs");
                scratch.write(metadata, json);
            }
            verifyDigest(receipt, digest);
        }
        var json = StrictJson.read(metadata, jsonLimit);
        MapDefinition definition;
        if (ownCartography != null) {
            definition = MapStore.decodeMetadata(json, mapId, true);
            var reference = MapCartographyFiles.reference(json);
            var backing = MapCartographyFiles.open(definition, reference, metadata.getParent());
            ownCartography.accept(backing);
            if (reference != null) definition = definition.withCartography(backing.document());
        } else {
            definition = resolveCartography ? MapStore.decodeSource(json, mapId, true, metadata.getParent())
                : MapStore.decodeMetadata(json, mapId, true);
        }
        definition = verifyDefinition(receipt, definition, attachments.format(), mapId);
        var products = PublicationProducts.resolve(manifest, definition, attachments.bindings());
        var optical = readOptical(manifest, definition, products, attachments.optical(),
            (kind, opticalReceipt) -> repository.open(opticalReceipt.blob()));
        return new Materialized(definition, products, optical);
    }

    private static PublishedOpticalEvidence readOptical(Manifest manifest, MapDefinition definition,
            PublicationProducts products, byte[] inlineEvidence, ArtifactInput source) throws IOException {
        var optical = products.find(ArtifactKind.OPTICAL);
        var snapshot = manifest.intent().worldSnapshot();
        return optical == null ? PublishedOpticalEvidence.read(inlineEvidence, snapshot, definition)
            : OpticalPublication.read(optical, products.find(ArtifactKind.MATCH_TEMPLATE), definition, snapshot,
                () -> source.open(ArtifactKind.OPTICAL, optical.receipt()));
    }

    private static Receipt definitionReceipt(Manifest manifest, String mapId) throws IOException {
        var receipt = manifest.artifacts().get(ArtifactKind.MAP_DEFINITION);
        if (receipt == null) throw new IOException("Missing published definition " + mapId);
        return receipt;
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

    private static MapDefinition verifyDefinition(Receipt receipt, MapDefinition definition, int envelopeFormat, String mapId)
            throws IOException {
        if (!compatibility(definition, envelopeFormat).equals(receipt.compatibility())) {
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
