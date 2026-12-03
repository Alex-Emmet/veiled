package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.sql.SQLException;
import java.util.List;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind;
import net.methanium.veiled.map.publication.PublicationRepository.Blob;
import net.methanium.veiled.map.publication.PublicationRepository.Digest;
import net.methanium.veiled.map.publication.PublicationRepository.ValidatedArtifact;

public final class StagedNavigationArtifact implements AutoCloseable {
    private final Path path;
    private final long revision;
    private final NavigationMetadata metadata;
    private final NavigationValidationReceipt receipt;

    private final List<ValidationIssue> issues;
    private final String pathDigest;
    private final String destinationDigest;
    private final String compilationFingerprint;

    StagedNavigationArtifact(Path path, NavigationMetadata metadata, List<ValidationIssue> issues,
            PinnedNavigationIdentity identity) {
        this.path = path;
        this.issues = List.copyOf(issues);
        this.pathDigest = identity.pathDigest();
        this.destinationDigest = identity.destinationDigest();
        this.compilationFingerprint = identity.compilationFingerprint();
        this.revision = metadata.artifactRevision();
        this.metadata = metadata;
        receipt = NavigationValidationReceipt.forSource(metadata, identity);
    }

    public PathPreviewStore readPathPreview(Runnable checkpoint) throws IOException {
        return PathPreviewReader.read(path, pathDigest, compilationFingerprint, checkpoint);
    }

    public long encodedBytes() { return metadata.encodedBytes(); }
    public NavigationValidationReceipt receipt() { return receipt; }

    public NavigationMetadata metadata() { return metadata; }

    public List<ValidationIssue> issues() { return issues; }

    public boolean matches(long expectedRevision, NavigationValidationInput input) {
        return revision == expectedRevision && pathDigest.equals(input.pathDigest())
            && compilationFingerprint.equals(input.compilationFingerprint())
            && destinationDigest.equals(NavigationValidationReceipt.digestDestinations(input.destinations()));
    }

    public void installPublication(PublicationRepository repository, PublicationRepository.Intent intent,
            long expectedArtifactRevision, NavigationValidationInput capturedInput) throws IOException, SQLException {
        if (!matches(expectedArtifactRevision, capturedInput)) {
            throw new IllegalArgumentException("Navigation receipt differs from the captured publication");
        }
        installPublication(repository, intent, expectedArtifactRevision);
    }

    public void installPublication(PublicationRepository repository, PublicationRepository.Intent intent,
            long expectedArtifactRevision) throws IOException, SQLException {
        int format = metadata.formatVersion();
        if (MapCompatibility.authoredProofFormat(format) && format != PagedNavigationFile.CORRIDOR_ENVELOPE_FORMAT)
            throw new IOException("Obsolete corridor proof navigation requires republication");
        var compatibility = receipt.publicationCompatibility(metadata.formatVersion());
        if (revision != expectedArtifactRevision || !compatibility.equals(intent.compatibility(ArtifactKind.NAVIGATION))) {
            throw new IllegalArgumentException("Navigation receipt differs from the captured publication");
        }
        repository.install(intent, ArtifactKind.NAVIGATION, path, persisted -> {
            var blob = new Blob(new Digest(receipt.contentHash()), metadata.encodedBytes(), "application/vnd.veiled.navigation");
            var result = PublicationReceiptBinding.digest(receipt.compilationSemantics(), Long.toString(revision));
            return new ValidatedArtifact(blob, compatibility, result);
        });
    }

    long promote(Path target, long expectedRevision) throws IOException {
        if (MapCompatibility.authoredProofFormat(metadata.formatVersion()))
            throw new IOException("Proof-bearing navigation requires a pinned publication receipt");
        if (revision != expectedRevision) throw new IllegalArgumentException("Navigation revision mismatch");
        DurableFiles.createDirectories(target.getParent());
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Navigation revision already exists: " + target);
        DurableFiles.replace(path, target);
        return encodedBytes();
    }

    @Override public void close() throws IOException { Files.deleteIfExists(path); }
}
