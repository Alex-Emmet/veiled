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
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.publication.MapValidationService;

import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.acoustic.geometry.PagedAcousticFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.network.codec.cartography.CartographyCodec;
import net.methanium.veiled.position.*;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;

public final class MapPackageValidator {
    private MapPackageValidator() {}

    public static MapDefinition validate(Path root, MapRelease release, MapCompatibility expected) throws IOException {
        return validate(root, release, expected, PackageLimits.deployment());
    }

    static MapDefinition validate(Path root, MapRelease release, MapCompatibility expected, PackageLimits limits) throws IOException {
        if (!release.compatibility().canLoadOn(expected)) throw new IOException("Incompatible host profile");
        PackageManifest manifest = PackageArchive.validate(root, release, limits);
        if (!MapDefinition.supportsInstalledSchema(expected.mapSchema()) || !PagedAcousticFile.supports(expected.acousticFormat())
                || !PagedNavigationFile.supports(expected.navigationFormat())
                    && expected.navigationFormat() != NavigationArtifactCodec.FORMAT_VERSION
                || !expected.movementProfile().equals(NavigationGraph.STANDARD_PLAYER)) throw new IOException("Unsupported artifact contract");
        try {
            Path metadata = PackagePaths.resolve(root, manifest.definitionPath());
            var json = StrictJson.read(metadata, limits.maximumJsonBytes());
            long schema = StrictJson.integer(json, "schemaVersion");
            long revision = StrictJson.integer(json, "revision");
            long artifactRevision = StrictJson.integer(json, "artifactRevision");
            if (schema != release.compatibility().mapSchema() || revision != manifest.metadataRevision()
                    || artifactRevision != manifest.artifactRevision()) throw new IOException("Map revision mismatch");
            var map = MapStore.decodeInstalled(json);
            if (map == null || map.kind() != MapKind.MATCH || !map.id().equals(manifest.mapId()) || !map.worldTemplateId().equals(manifest.worldTemplateId())
                    || map.capacity() != release.capacity() || !new MapValidationService().validateDefinition(map).valid()) {
                throw new IOException("Invalid published map");
            }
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
            try (var topology = acoustics.load(template, artifactRevision, new net.methanium.veiled.infrastructure.world.storage.IoCancellation())) {
                if (!topology.requiresNavigation() || !topology.requiresMatchTemplate()) throw new IOException("Package is not precompiled");
                new RuntimePositionPlanBuilder().build(map, topology);
            }
            var navigation = acoustics.navigationArtifacts().validate(template, artifactRevision,
                NavigationValidationInput.from(map), () -> {});
            if (navigation.formatVersion() != release.compatibility().navigationFormat())
                throw new IOException("Navigation format differs from the published package contract");
            if (!navigation.movementProfile().equals(expected.movementProfile())) throw new IOException("Incompatible movement profile");
            if (manifest.preview() != null) {
                byte[] preview = Files.readAllBytes(PackagePaths.resolve(root, manifest.preview().path()));
                if (!manifest.preview().initialPageId().equals(map.cartography().basePageId())
                        || !Arrays.equals(preview, CartographyCodec.encode(map.cartography()))) throw new IOException("Preview does not match map");
            }
            return map;
        } catch (RuntimeException malformed) { throw new IOException("Invalid map package payload", malformed); }
    }
}
