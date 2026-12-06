package net.methanium.veiled.map.publication;

import static net.methanium.veiled.map.publication.PublicationRepository.*;

import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.sql.SQLException;
import java.util.HexFormat;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.world.template.PublishedWorldSnapshot;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.publication.PublicationProducts.ProductRef;
import net.methanium.veiled.map.validation.MapOpticalPaletteValidator;
import net.methanium.veiled.map.validation.StaticOpticalEvidence;

public final class OpticalPublication {
    private static final int MAGIC = 0x564f5054;
    private static final int FORMAT = 1;
    private static final String MEDIA_KIND = "application/vnd.veiled.optical-capture";
    private static final String COMPILER = "veiled.optical-capture.v1";
    private static final String VALIDATOR = "veiled.optical-validator.v1";
    private static final int MAX_BYTES = PublishedOpticalEvidence.MAX_BYTES + 1024;

    @FunctionalInterface
    public interface Source {
        InputStream open() throws IOException, SQLException;
    }

    private OpticalPublication() {}

    public static Compatibility compatibility(MapDefinition map, Digest snapshot) {
        String catalogue = MapOpticalPaletteValidator.catalogueFingerprint();
        return catalogue == null ? null : new Compatibility(FORMAT, COMPILER,
            PublicationReceiptBinding.digest(map.id(), map.worldTemplateId(), Long.toString(map.artifactRevision()),
                snapshot.hex(), catalogue), VALIDATOR);
    }

    public static void install(PublicationRepository repository, Intent intent, MapDefinition map,
            Receipt world, StaticOpticalEvidence capture) throws IOException, SQLException {
        var snapshot = intent.worldSnapshot();
        var expected = compatibility(map, snapshot);
        if (expected == null || !expected.equals(intent.compatibility(ArtifactKind.OPTICAL))) {
            throw new IOException("Optical publication compatibility differs from the admitted capture");
        }
        requireSealedWorld(world, map, snapshot);
        byte[] evidence = PublishedOpticalEvidence.encode(capture, snapshot, map);
        if (evidence == null) return;

        repository.install(intent, ArtifactKind.OPTICAL, owned -> {
            try (var output = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(owned)))) {
                output.writeInt(MAGIC);
                output.writeInt(FORMAT);
                output.writeUTF(map.id());
                output.writeUTF(map.worldTemplateId());
                output.writeLong(map.artifactRevision());
                output.writeUTF(snapshot.hex());
                output.writeUTF(world.validationResult().hex());
                output.writeUTF(expected.semanticDigest().hex());
                output.writeInt(evidence.length);
                output.write(evidence);
            }
        }, persisted -> {
            long length = Files.size(persisted);
            var decoded = decode(Files.newInputStream(persisted), length, map, snapshot, world.validationResult(), expected);
            if (!decoded.evidence().capture().equals(capture)) throw new IOException("Persisted optical capture differs");
            return new ValidatedArtifact(new Blob(decoded.digest(), length, MEDIA_KIND), expected, decoded.validation());
        });
    }

    public static PublishedOpticalEvidence read(ProductRef product, ProductRef world, MapDefinition definition,
            Digest snapshot, Source source) throws InterruptedIOException {
        if (product == null) return PublishedOpticalEvidence.UNPUBLISHED;
        try {
            var map = definition.withArtifactRevision(product.encodedRevision());
            if (world == null || product.encodedRevision() != world.encodedRevision()) {
                throw new IOException("Optical and world product revisions differ");
            }
            requireSealedWorld(world.receipt(), map, snapshot);
            var receipt = product.receipt();
            var expected = compatibility(map, snapshot);
            if (!receipt.compatibility().equals(expected) || !receipt.blob().mediaKind().equals(MEDIA_KIND)) {
                throw new IOException("Unsupported optical publication contract");
            }
            var decoded = decode(source.open(), receipt.blob().byteLength(), map, snapshot,
                world.receipt().validationResult(), expected);
            if (!decoded.digest().equals(receipt.blob().digest()) || !decoded.validation().equals(receipt.validationResult())) {
                throw new IOException("Optical publication differs from its receipt");
            }
            return decoded.evidence();
        } catch (InterruptedIOException failure) {
            throw failure;
        } catch (IOException | SQLException failure) {
            return new PublishedOpticalEvidence(PublishedOpticalEvidence.Status.INCOMPATIBLE, null);
        }
    }

    private static void requireSealedWorld(Receipt world, MapDefinition map, Digest snapshot) throws IOException {
        if (world == null || !world.blob().mediaKind().equals(PublishedWorldSnapshot.MEDIA_KIND)
                || !world.compatibility().equals(PublishedWorldSnapshot.sealedCompatibility(
                    map.worldTemplateId(), map.artifactRevision(), snapshot))) {
            throw new IOException("Optical publication requires a validated sealed world");
        }
    }

    private record Decoded(PublishedOpticalEvidence evidence, Digest digest, Digest validation) {}

    private static Decoded decode(InputStream source, long length, MapDefinition map, Digest snapshot, Digest sealedWorld,
            Compatibility compatibility) throws IOException {
        byte[] bytes;
        try (source) {
            if (length <= 0 || length > MAX_BYTES) throw new IOException("Optical publication exceeds its byte limit");
            bytes = source.readNBytes((int) length + 1);
        }
        if (bytes.length != length) throw new IOException("Optical publication length differs");
        try (var input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (input.readInt() != MAGIC || input.readInt() != FORMAT || !map.id().equals(input.readUTF())
                    || !map.worldTemplateId().equals(input.readUTF())
                    || map.artifactRevision() != input.readLong() || !snapshot.hex().equals(input.readUTF())
                    || !sealedWorld.hex().equals(input.readUTF()) || !compatibility.semanticDigest().hex().equals(input.readUTF())) {
                throw new IOException("Invalid optical publication header");
            }
            int size = input.readInt();
            if (size <= 0 || size > PublishedOpticalEvidence.MAX_BYTES || size != input.available()) {
                throw new IOException("Invalid optical capture size");
            }
            var evidence = PublishedOpticalEvidence.read(input.readNBytes(size), snapshot, map);
            if (evidence.status() != PublishedOpticalEvidence.Status.AVAILABLE) throw new IOException("Invalid optical capture");
            var digest = new Digest(HexFormat.of().formatHex(PackageHashes.sha256Digest().digest(bytes)));
            return new Decoded(evidence, digest, PublicationReceiptBinding.digest(VALIDATOR,
                compatibility.semanticDigest().hex(), sealedWorld.hex(), digest.hex(), evidence.capture().structuralDigest()));
        }
    }
}
