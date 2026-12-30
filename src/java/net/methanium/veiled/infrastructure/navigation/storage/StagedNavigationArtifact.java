package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.navigation.direction.DirectionFile;
import net.methanium.veiled.infrastructure.navigation.direction.RoadNetwork.Road;
import net.methanium.veiled.infrastructure.navigation.direction.RouteTrace;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Manifest;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Piece;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind;
import net.methanium.veiled.map.publication.PublicationRepository.Blob;
import net.methanium.veiled.map.publication.PublicationRepository.Digest;
import net.methanium.veiled.map.publication.PublicationRepository.ValidatedArtifact;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.minecraft.world.phys.Vec3;

public final class StagedNavigationArtifact implements AutoCloseable {
    private final Path path;
    private final NavigationMetadata metadata;
    private final PinnedNavigationIdentity identity;
    private final List<ValidationIssue> issues;
    private final List<Road> roads;

    StagedNavigationArtifact(Path path, NavigationMetadata metadata, PinnedNavigationIdentity identity,
            List<ValidationIssue> issues, List<Road> roads) {
        this.path = path;
        this.metadata = metadata;
        this.identity = identity;
        this.issues = List.copyOf(issues);
        this.roads = List.copyOf(roads);
    }

    /** The compiled roads for the editor, or null for a map without any. */
    public PathPreviewStore readPathPreview(Runnable checkpoint) throws IOException {
        if (roads.isEmpty()) return null;
        var store = new PathPreviewStore(path.getParent(),
            new Manifest(UUID.randomUUID(), identity.pathDigest(), identity.compilationFingerprint()));
        try (var writer = store.writer()) {
            for (var road : roads) {
                checkpoint.run();
                for (int index = 0; index < road.traversals().size(); index++) {
                    var traversal = road.traversals().get(index);
                    var from = road.positions().get(index);
                    var vertices = new ArrayList<Vec3>(List.of(from));
                    vertices.addAll(RouteTrace.passage(from, road.positions().get(index + 1), traversal));
                    writer.append(new Piece(road.link() == null ? null : road.link().id(), road.destinationKey(), road.destination(),
                        road.from(), index, road.traversals().size(), traversal.id(), vertices, List.of()));
                }
            }
        } catch (IOException | RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(store, failure);
            throw failure;
        }
        return store;
    }

    public long encodedBytes() { return metadata.encodedBytes(); }
    public NavigationMetadata metadata() { return metadata; }
    public List<ValidationIssue> issues() { return issues; }

    public boolean matches(long expectedRevision, NavigationValidationInput input) {
        return metadata.artifactRevision() == expectedRevision && identity.equals(PinnedNavigationIdentity.legacy(input));
    }

    public void installPublication(PublicationRepository repository, PublicationRepository.Intent intent,
            long expectedArtifactRevision) throws IOException, SQLException {
        var compatibility = NavigationValidationReceipt.publicationCompatibility(identity);
        if (metadata.artifactRevision() != expectedArtifactRevision || !compatibility.equals(intent.compatibility(ArtifactKind.NAVIGATION)))
            throw new IllegalArgumentException("Navigation receipt differs from the captured publication");
        repository.install(intent, ArtifactKind.NAVIGATION, path, persisted -> new ValidatedArtifact(
            new Blob(new Digest(metadata.contentHash()), metadata.encodedBytes(), "application/vnd.veiled.navigation"),
            compatibility, PublicationReceiptBinding.digest(DirectionFile.SEMANTICS, Long.toString(metadata.artifactRevision()))));
    }

    long promote(Path target, long expectedRevision) throws IOException {
        if (metadata.artifactRevision() != expectedRevision) throw new IllegalArgumentException("Navigation revision mismatch");
        DurableFiles.createDirectories(target.getParent());
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Navigation revision already exists: " + target);
        DurableFiles.replace(path, target);
        return encodedBytes();
    }

    @Override public void close() throws IOException { Files.deleteIfExists(path); }
}
