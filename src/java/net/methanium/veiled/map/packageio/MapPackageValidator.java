package net.methanium.veiled.map.packageio;

import net.methanium.veiled.hosting.catalogue.archive.PackageArchive;
import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.hosting.catalogue.archive.PackageManifest;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.publication.MapValidationService;

import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.PagedAcousticFile;
import net.methanium.veiled.infrastructure.world.compilation.RuntimePreparationCompiler;
import net.methanium.veiled.infrastructure.world.compilation.RuntimePreparationPlanCodec;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.network.codec.cartography.CartographyCodec;
import net.methanium.veiled.network.codec.cartography.CartographyArchive;
import net.methanium.veiled.map.cartography.model.CartographyReadLease;
import net.methanium.veiled.position.*;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;

final class MapPackageValidator {
    private MapPackageValidator() {}

    record ValidatedSource(MapDefinition definition, PublishedNavigationInput navigation, long navigationRevision,
            RuntimePreparationCompiler.Plan runtimePreparation, CartographyReadLease cartography) {}

    static void validate(Path root, MapRelease release, MapCompatibility expected, PackageLimits limits,
            IoCancellation cancellation, Consumer<CompletableFuture<Void>> retainCleanup) throws IOException {
        validate(root, release, expected, limits, cancellation, new PackageCartographyRead(), retainCleanup);
    }

    static void validate(Path root, MapRelease release, MapCompatibility expected, PackageLimits limits,
            IoCancellation cancellation, PackageCartographyRead read, Consumer<CompletableFuture<Void>> retainCleanup)
            throws IOException {
        read.validateAndRelease(() -> validateSource(root, release, expected, limits, cancellation, read), retainCleanup);
    }

    static ValidatedSource validateSource(Path root, MapRelease release, MapCompatibility expected, PackageLimits limits,
            IoCancellation cancellation, PackageCartographyRead read) throws IOException {
        if (!release.compatibility().canLoadOn(expected)) throw new IOException("Incompatible host profile");
        PackageManifest manifest = PackageArchive.validate(root, release, limits, cancellation::requested);
        if (!MapDefinition.supportsInstalledSchema(expected.mapSchema()) || !PagedAcousticFile.supports(expected.acousticFormat())
                || !PagedNavigationFile.supports(expected.navigationFormat())
                    && expected.navigationFormat() != NavigationArtifactCodec.FORMAT_VERSION
                || !expected.movementProfile().equals(PagedNavigationFile.movement(expected.navigationFormat()).id()))
            throw new IOException("Unsupported artifact contract");
        try {
            Path metadata = PackagePaths.resolve(root, manifest.definitionPath());
            var json = StrictJson.read(metadata, limits.maximumJsonBytes());
            long schema = StrictJson.integer(json, "schemaVersion");
            long revision = StrictJson.integer(json, "revision");
            long artifactRevision = StrictJson.integer(json, "artifactRevision");
            if (schema != release.compatibility().mapSchema() || revision != manifest.metadataRevision()
                    || artifactRevision != manifest.artifactRevision()) throw new IOException("Map revision mismatch");
            var map = read.open(json, manifest.mapId(), metadata.getParent());
            if (map == null || map.kind() != MapKind.MATCH || !map.id().equals(manifest.mapId()) || !map.worldTemplateId().equals(manifest.worldTemplateId())
                    || map.capacity() != release.capacity() || !new MapValidationService().validateDefinition(map).valid()) {
                throw new IOException("Invalid published map");
            }
            CartographyArchive.validateDerived(map.cartography(), cancellation::check);
            Path worlds = root.resolve("payload/worlds");
            var templates = WorldTemplateStore.readOnly(worlds.resolve("templates"));
            String template = map.worldTemplateId();
            if (!templates.validate(template, artifactRevision, true).valid()
                    || !templates.matchVariants().validate(template, artifactRevision, true).valid()) throw new IOException("Invalid world templates");
            for (var store : java.util.List.of(templates, templates.matchVariants())) {
                if (!expected.requiredStemIds().contains(store.require(template, artifactRevision).stemSourceId())) {
                    throw new IOException("Undeclared dimension stem");
                }
            }
            var acoustics = AcousticArtifactStore.readOnly(worlds.resolve("acoustics"));
            if (AcousticArtifactStore.format(acoustics.path(template, artifactRevision)) != release.compatibility().acousticFormat())
                throw new IOException("Acoustic format differs from the published package contract");
            RuntimePreparationCompiler.Plan runtimePreparation = null;
            try (var topology = acoustics.load(template, artifactRevision, cancellation)) {
                if (!topology.requiresNavigation() || !topology.requiresMatchTemplate()) throw new IOException("Package is not precompiled");
                if (manifest.hasRuntimePreparation()) {
                    runtimePreparation = validateRuntimePreparation(root, map, topology, manifest.compatibility().runtimePreparationFormat(),
                        cancellation);
                } else {
                    new RuntimePositionPlanBuilder().build(map, topology);
                }
            }
            var navigationStore = acoustics.navigationArtifacts();
            PublishedNavigationInput pinned = null;
            if (manifest.hasPinnedNavigation()) {
                pinned = PackageNavigation.validate(root, map, manifest.encodedNavigationRevision(), release.compatibility().navigationFormat(),
                    release.compatibility().movementProfile(), navigationStore, cancellation);
            } else {
                var navigation = navigationStore.validate(template, artifactRevision, NavigationValidationInput.from(map), cancellation::check);
                if (navigation.formatVersion() != release.compatibility().navigationFormat()) {
                    throw new IOException("Navigation format differs from the published package contract");
                }
                if (!navigation.movementProfile().equals(release.compatibility().movementProfile()))
                    throw new IOException("Incompatible movement profile");
            }
            if ((manifest.preview() == null) != (map.cartography() == null)) throw new IOException("Map cartography preview is missing or unexpected");
            if (manifest.preview() != null) {
                var preview = release.preview();
                if (!manifest.preview().initialPageId().equals(map.cartography().basePageId())
                        || !manifest.preview().path().equals(preview.path())) {
                    throw new IOException("Preview does not match map");
                }
                if (!manifest.preview().paged()) {
                    var content = CartographyCodec.inspect(map.cartography(), limits.maximumFileBytes());
                    if (content.bytes() != preview.bytes() || !content.sha256().equals(preview.sha256())) {
                        throw new IOException("Preview does not match map");
                    }
                }
            }
            return new ValidatedSource(map, pinned, manifest.encodedNavigationRevision(), runtimePreparation, read.cartography());
        } catch (java.util.concurrent.CancellationException cancelled) {
            throw cancelled;
        } catch (RuntimeException malformed) { throw new IOException("Invalid map package payload", malformed); }
    }

    private static RuntimePreparationCompiler.Plan validateRuntimePreparation(Path root, MapDefinition map, AcousticTopology topology,
            int format, IoCancellation cancellation) throws IOException {
        if (format != RuntimePreparationPlanCodec.FORMAT_VERSION) throw new IOException("Unsupported runtime preparation format");
        try (var input = Files.newInputStream(root.resolve(PackageManifest.RUNTIME_PREPARATION_PATH), LinkOption.NOFOLLOW_LINKS)) {
            return RuntimePreparationPlanCodec.validate(input, map, topology, cancellation::check);
        } catch (java.util.concurrent.CancellationException | IOException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new IOException("Invalid packaged runtime preparation", failure);
        }
    }
}
