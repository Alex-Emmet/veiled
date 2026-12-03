package net.methanium.veiled.infrastructure.world.compilation;

import java.io.IOException;
import java.nio.file.Files;
import java.security.DigestInputStream;
import java.sql.SQLException;
import java.util.HexFormat;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind;
import net.methanium.veiled.map.publication.PublicationRepository.Blob;
import net.methanium.veiled.map.publication.PublicationRepository.Compatibility;
import net.methanium.veiled.map.publication.PublicationRepository.Digest;
import net.methanium.veiled.map.publication.PublicationRepository.Receipt;
import net.methanium.veiled.map.publication.PublicationRepository.ValidatedArtifact;

public final class RuntimePreparationPublication {
    private static final String MEDIA_KIND = "application/vnd.veiled.runtime-preparation";

    private RuntimePreparationPublication() {}

    public static Compatibility compatibility(MapDefinition map, Digest snapshot, Compatibility acoustic) {
        var digest = PublicationReceiptBinding.digest(snapshot.hex(), acoustic.semanticDigest().hex(),
            Integer.toString(acoustic.formatVersion()), acoustic.compilerIdentity(), acoustic.validatorIdentity(),
            Integer.toString(map.boundaryContract().compilerVersion()));
        return new Compatibility(RuntimePreparationPlanCodec.FORMAT_VERSION, RuntimePreparationPlanCodec.SEMANTICS,
            digest, "runtime-preparation-equivalence-v2");
    }

    public static void install(PublicationRepository repository, PublicationRepository.Intent intent, MapDefinition map,
            AcousticTopology topology) throws Exception {
        var cancellation = new IoCancellation();
        cancellation.check();
        var plan = RuntimePreparationCompiler.compile(map, topology);
        var expected = compatibility(map, intent.worldSnapshot(), intent.compatibility(ArtifactKind.ACOUSTIC));
        repository.install(intent, ArtifactKind.RUNTIME_PREP, path -> {
            try (var output = Files.newOutputStream(path)) {
                RuntimePreparationPlanCodec.write(output, plan);
            }
        }, path -> {
            try (var input = Files.newInputStream(path)) {
                var persisted = RuntimePreparationPlanCodec.read(input, map, topology, cancellation::check);
                RuntimePreparationPlanCodec.requireEquivalent(persisted, plan);
            }
            var digest = new Digest(PackageHashes.sha256(path));
            return new ValidatedArtifact(new Blob(digest, Files.size(path), MEDIA_KIND), expected, digest);
        });
    }

    public static boolean matchesReceipt(Receipt receipt, Compatibility expected) {
        return receipt != null && expected.equals(receipt.compatibility()) && MEDIA_KIND.equals(receipt.blob().mediaKind())
            && receipt.validationResult().equals(receipt.blob().digest());
    }

    public static RuntimePreparationCompiler.Plan read(PublicationRepository.PublicationLease publication, MapDefinition map,
            AcousticTopology topology, IoCancellation cancellation) throws IOException {
        var manifest = publication.checked().manifest();
        var receipt = manifest.artifacts().get(ArtifactKind.RUNTIME_PREP);
        if (receipt == null) return null;

        var intent = manifest.intent();
        var expected = compatibility(map, intent.worldSnapshot(), intent.compatibility(ArtifactKind.ACOUSTIC));
        if (!matchesReceipt(receipt, expected)) {
            throw new IOException("Runtime preparation receipt is incompatible with the admitted publication");
        }
        var digest = PackageHashes.sha256Digest();
        try (var input = new DigestInputStream(publication.open(ArtifactKind.RUNTIME_PREP), digest)) {
            var plan = RuntimePreparationPlanCodec.read(input, map, topology, cancellation::check);
            if (!HexFormat.of().formatHex(digest.digest()).equals(receipt.blob().digest().hex())) {
                throw new IOException("Runtime preparation bytes differ from the admitted publication");
            }
            return plan;
        } catch (IOException | SQLException failure) {
            throw new IOException("Could not open runtime preparation for publication " + intent.id(), failure);
        }
    }
}
