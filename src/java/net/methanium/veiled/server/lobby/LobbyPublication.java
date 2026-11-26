package net.methanium.veiled.server.lobby;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.function.Function;
import net.methanium.veiled.hosting.catalogue.archive.CartographyArchiveRef;
import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.packageio.PackageNavigation;
import net.methanium.veiled.map.persistence.MapDefinitionPublication;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.map.publication.PublicationRepository.Manifest;
import net.methanium.veiled.map.publication.PublishedMapFiles;
import net.methanium.veiled.server.lobby.codec.LobbyReleaseContentCodec;

final class LobbyPublication {
    private final MapRepository maps;
    private final Path sourceDirectory;

    LobbyPublication(MapRepository maps, Path sourceDirectory) {
        this.maps = maps;
        this.sourceDirectory = sourceDirectory;
    }

    UUID selected(MapDefinition map) throws IOException {
        return selected(map, 0);
    }

    boolean isSelected(LobbyRelease release) throws IOException {
        return release.publicationId().equals(selected(release.definition(), release.format()));
    }

    private UUID selected(MapDefinition map, int format) throws IOException {
        var publication = maps == null ? null : maps.sourcePublication(map.id()).orElse(null);
        var source = maps == null ? null : maps.pathSourceHead(map.id()).orElse(null);
        if (publication == null || source == null
                || !publicationDefinition(publication.definition(), format).equals(map)) {
            throw new LobbyReleaseCodec.RepublishingRequired("Lobby has no matching selected H2 publication");
        }
        UUID id = publication.operationId();
        try {
            if (maps.publications().orElseThrow().headId(source.mapId()).filter(id::equals).isEmpty()) {
                throw new LobbyArtifactIntegrityException("The selected lobby publication changed");
            }
        } catch (SQLException failure) {
            throw new IOException("Could not read the selected lobby publication", failure);
        }
        return id;
    }

    private static MapDefinition publicationDefinition(MapDefinition map, int format) {
        if (format < LobbyRelease.PUBLICATION_FORMAT) return map;
        return LobbyReleaseContentCodec.projection(format >= LobbyRelease.CARTOGRAPHY_ARCHIVE_FORMAT
            ? map.withCartography(null) : map);
    }

    LobbyReleaseStore.Assets materialize(MapDefinition map, UUID id, int format, IoCancellation cancellation) throws IOException {
        cancellation.check();
        if (maps != null) {
            return materialize(maps.publications().orElseThrow(), maps::pinPathSource, map, id, format, cancellation);
        }
        if (sourceDirectory == null || !Files.isDirectory(sourceDirectory, LinkOption.NOFOLLOW_LINKS)) {
            throw new LobbyArtifactIntegrityException("Selected H2 source storage is missing for lobby publication " + id);
        }
        LobbyReleaseStore.Assets assets = null;
        try (var source = new SourceReader(PathSourceStorage.open(sourceDirectory, 2, 1))) {
            assets = materialize(source.storage().publications(), source.storage()::pin, map, id, format, cancellation);
        } catch (SQLException failure) {
            throw new IOException("Could not open the selected H2 lobby source", failure);
        } catch (IOException | RuntimeException | Error failure) {
            if (assets != null) ResourceCleanup.closeAfterFailure(assets, failure);
            throw failure;
        }
        return assets;
    }

    private record SourceReader(PathSourceStorage storage) implements AutoCloseable {
        @Override public void close() throws IOException {
            try {
                storage.close().join();
            } catch (CompletionException failure) {
                throw new IOException("Could not close the selected H2 lobby source", failure.getCause());
            }
        }
    }

    private static LobbyReleaseStore.Assets materialize(PublicationRepository repository, Function<Revision, View> pin,
            MapDefinition map, UUID id, int format, IoCancellation cancellation) throws IOException {
        var manifest = exact(repository, id);
        Path staging = Files.createTempDirectory("veiled-lobby-publication-");
        Path worlds = staging.resolve("worlds");
        Path metadata = staging.resolve("map.json");
        boolean indexed = format >= LobbyRelease.CARTOGRAPHY_ARCHIVE_FORMAT;
        try (var scratch = PackageScratch.track(staging)) {
            var decoded = PublishedMapFiles.materializeMatch(repository, manifest, map.id(),
                metadata, worlds, scratch, cancellation, !indexed);
            if (!publicationDefinition(decoded, format).equals(publicationDefinition(map, format))) {
                throw new LobbyArtifactIntegrityException("Lobby descriptor differs from H2 publication " + id);
            }
            if (!manifest.artifacts().containsKey(PublicationRepository.ArtifactKind.NAVIGATION)) {
                throw new LobbyArtifactIntegrityException("H2 lobby publication " + id + " is missing navigation");
            }
            PackageNavigation.stage(worlds, decoded, manifest, pin, scratch, PackageLimits.deployment(), cancellation);
            CartographyArchiveRef cartography = indexed
                ? CartographyArchiveRef.read(StrictJson.read(metadata, MapDefinitionPublication.MAX_DOCUMENT_BYTES)) : null;
            if (cartography != null) {
                var target = cartography.path(worlds);
                Files.createDirectories(target.getParent());
                Files.move(cartography.path(staging), target);
            }
            return new LobbyReleaseStore.Assets(worlds, staging, cartography);
        } catch (IOException | RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(() -> FileTreeOps.deleteTree(staging), failure);
            throw failure;
        }
    }

    private static Manifest exact(PublicationRepository repository, UUID id) throws IOException {
        try {
            var checked = repository.manifest(id).orElseThrow(
                () -> new LobbyArtifactIntegrityException("H2 lobby publication is missing: " + id));
            if (checked.unavailableReason().isPresent()) {
                throw new LobbyArtifactIntegrityException("H2 lobby publication " + id + " is unavailable. "
                    + checked.unavailableReason().orElseThrow());
            }
            return checked.manifest();
        } catch (SQLException failure) {
            throw new IOException("Could not read H2 lobby publication " + id, failure);
        }
    }
}
