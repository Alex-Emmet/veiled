package net.methanium.veiled.infrastructure.world;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.navigation.storage.PublishedNavigationInput;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.map.publication.PublishedMapFiles;

public record PublishedMatchSource(MapDefinition definition, UUID sourceMap, UUID publicationId, PublicationRepository repository,
        Function<Revision, View> pin) {
    public PublishedMatchSource(MapDefinition definition, UUID sourceMap, UUID publicationId, PublicationRepository repository) {
        this(definition, sourceMap, publicationId, repository, null);
    }

    public ResolvedMatchSource materialize(Path root, IoCancellation cancellation) throws IOException {
        cancellation.check();
        var manifest = checkedHead();
        cancellation.check();
        Path staging = Files.createTempDirectory(Files.createDirectories(root), "match-");
        Path worlds = staging.resolve("worlds");
        try (var scratch = PackageScratch.track(staging)) {
            var decoded = PublishedMapFiles.materializeMatch(repository, manifest, definition.id(),
                staging.resolve("map.json"), worlds, scratch, cancellation);
            if (!decoded.equals(definition)) throw new IOException("Selected match metadata differs from the published definition");
            var receipt = manifest.artifacts().get(PublicationRepository.ArtifactKind.NAVIGATION);
            var navigation = receipt == null ? null
                : PublishedNavigationInput.capture(decoded, manifest.intent().source(), receipt, pin, cancellation::check);
            requireCurrent();
            cancellation.check();
            return new ResolvedMatchSource(publicationId, decoded, worlds, navigation, () -> {
                try {
                    FileTreeOps.deleteTree(staging);
                } catch (IOException failure) {
                    throw new UncheckedIOException("Could not release materialized match publication", failure);
                }
            });
        } catch (IOException | RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(() -> FileTreeOps.deleteTree(staging), failure);
            throw failure;
        }
    }

    public boolean hasMatchArtifacts() throws IOException {
        var artifacts = checkedHead().artifacts();
        requireCurrent();
        return artifacts.containsKey(PublicationRepository.ArtifactKind.MAP_DEFINITION)
            && artifacts.containsKey(PublicationRepository.ArtifactKind.MATCH_TEMPLATE)
            && artifacts.containsKey(PublicationRepository.ArtifactKind.ACOUSTIC);
    }

    private PublicationRepository.Manifest checkedHead() throws IOException {
        var manifest = PublishedMapFiles.head(repository, sourceMap);
        if (!manifest.intent().id().equals(publicationId)) throw new IOException("The selected match publication changed");
        return manifest;
    }

    public void requireCurrent() throws IOException {
        try {
            if (!repository.headId(sourceMap).equals(Optional.of(publicationId))) {
                throw new IOException("The selected match publication changed");
            }
        } catch (SQLException failure) {
            throw new IOException("Could not recheck the match publication head", failure);
        }
    }
}
