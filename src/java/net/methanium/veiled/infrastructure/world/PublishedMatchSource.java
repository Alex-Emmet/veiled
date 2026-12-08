package net.methanium.veiled.infrastructure.world;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.infrastructure.lifecycle.RetainedDisposal;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.navigation.storage.PublishedNavigationInput;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.storage.IoProgress;
import net.methanium.veiled.map.cartography.model.CartographyReadLease;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.MapDefinitionPublication;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.map.publication.PublishedMapFiles;

public record PublishedMatchSource(MapDefinition definition, UUID sourceMap, UUID publicationId, PublicationRepository repository,
        Function<Revision, View> pin) {
    public PublishedMatchSource(MapDefinition definition, UUID sourceMap, UUID publicationId, PublicationRepository repository) {
        this(definition, sourceMap, publicationId, repository, null);
    }

    private static final class Staging implements AutoCloseable {
        private final Path directory;
        private final PublicationRepository.PublicationLease publication;
        private CartographyReadLease cartography;

        Staging(Path directory, PublicationRepository.PublicationLease publication) {
            this.directory = directory;
            this.publication = publication;
        }

        @Override public void close() throws IOException {
            if (cartography != null) ResourceCleanup.awaitIoRelease(cartography.retireAndAwaitBackingRelease());
            FileTreeOps.deleteTree(directory);
            publication.close();
        }
    }

    public ResolvedMatchSource materialize(Path root, IoCancellation cancellation, Consumer<AutoCloseable> retire) throws IOException {
        cancellation.check();
        var lease = selectedLease();
        boolean transferred = false;
        try {
            var manifest = lease.checked().manifest();
            cancellation.check();
            Path staging = Files.createTempDirectory(Files.createDirectories(root), "match-");
            var owned = new Staging(staging, lease);
            Path worlds = staging.resolve("worlds");
            try {
                MapDefinitionPublication.Materialized materialized;
                try (var scratch = PackageScratch.track(staging)) {
                    materialized = PublishedMapFiles.materializeMatchWithProducts(repository, manifest, definition.id(),
                        staging.resolve("map.json"), worlds, scratch, cancellation, backing -> owned.cartography = backing);
                }
                var decoded = materialized.definition();
                if (!decoded.equals(definition)) throw new IOException("Selected match metadata differs from the published definition");
                var receipt = manifest.artifacts().get(PublicationRepository.ArtifactKind.NAVIGATION);
                var navigation = receipt == null ? null
                    : PublishedNavigationInput.capture(decoded, manifest.intent().source(), receipt, pin, cancellation::check);
                cancellation.check();
                var resolved = new ResolvedMatchSource(publicationId, decoded, worlds, navigation, lease, materialized.products(),
                    materialized.optical(), () -> {
                    try {
                        owned.close();
                    } catch (IOException failure) {
                        throw new UncheckedIOException("Could not release materialized match publication", failure);
                    }
                });
                transferred = true;
                return resolved;
            } catch (IOException | RuntimeException | Error failure) {
                var disposal = new RetainedDisposal(List.of(owned));
                transferred = true;
                try {
                    cancellation.report("materialize", IoProgress.State.CLEANING);
                } catch (RuntimeException | Error reportingFailure) {
                    if (reportingFailure != failure) failure.addSuppressed(reportingFailure);
                }
                disposal.retainAfterFailure(failure, retire);
                throw failure;
            }
        } finally {
            if (!transferred) lease.close();
        }
    }

    public boolean hasMatchArtifacts() throws IOException {
        try (var lease = selectedLease()) {
            var artifacts = lease.checked().manifest().artifacts();
            return artifacts.containsKey(PublicationRepository.ArtifactKind.MAP_DEFINITION)
                && artifacts.containsKey(PublicationRepository.ArtifactKind.MATCH_TEMPLATE)
                && artifacts.containsKey(PublicationRepository.ArtifactKind.ACOUSTIC);
        }
    }

    private PublicationRepository.PublicationLease selectedLease() throws IOException {
        try {
            var lease = repository.leasePublication(publicationId);
            var intent = lease.checked().manifest().intent();
            if (!intent.id().equals(publicationId) || !intent.source().mapId().equals(sourceMap)) {
                lease.close();
                throw new IOException("Selected publication identity differs");
            }
            return lease;
        } catch (SQLException failure) {
            throw new IOException("Could not lease the selected publication", failure);
        }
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
