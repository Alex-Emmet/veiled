package net.methanium.veiled.map.packageio;

import net.methanium.veiled.hosting.catalogue.archive.PackageFile;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.hosting.catalogue.archive.PackageManifest;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.archive.PackagePreview;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.json.VersionedCatalogueJson;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaDescriptor;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.map.persistence.PanoramaStore;

import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.template.TemplateManifest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyCodec;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;
import net.methanium.veiled.network.codec.cartography.CartographyCodec;
import net.methanium.veiled.infrastructure.world.*;

/** Runs under the manager's exclusive publication lease on its bounded content worker. */
public final class MapPackageExporter {
    private MapPackageExporter() {}

    public static Path export(MapDefinition map, Path maps, Path worlds, PanoramaStore panoramas, MapSaveTransactionStore transactions,
            PackageExportConfiguration config, String minecraftVersion, BooleanSupplier cancelled) throws IOException {
        if (map.kind() != MapKind.MATCH) throw new IOException("Only match maps can be exported as private-host packages");
        Path sourceMetadata = maps.resolve(map.id()).resolve("map.json");
        requireCommitted(map, sourceMetadata, transactions);
        String metadataHash = PackageHashes.sha256(sourceMetadata);
        Files.createDirectories(config.outputDirectory());
        Path staging = Files.createTempDirectory(config.outputDirectory(), ".export-");
        try {
            Path root = Files.createDirectory(staging.resolve("package"));
            Path metadata = root.resolve("payload/maps/" + map.id() + "/map.json");
            Files.createDirectories(metadata.getParent());
            Files.copy(sourceMetadata, metadata);
            String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(map.worldTemplateId().getBytes(StandardCharsets.UTF_8));
            String revision = encoded + "/revisions/" + map.artifactRevision();
            var stems = new TreeSet<String>();
            for (String kind : List.of("templates", "match-templates")) {
                Path source = worlds.resolve(kind).resolve(revision);
                Path target = root.resolve("payload/worlds/" + kind + "/" + revision);
                try (var paths = Files.walk(source)) {
                    for (Path path : (Iterable<Path>) paths::iterator) {
                        if (Files.isSymbolicLink(path)) throw new IOException("Symlink in published template");
                    }
                }
                FileTreeOps.copyTree(source, target, cancelled);
                String stem = Files.readString(target.resolve("stem")).trim();
                stems.add(stem);
                // Regenerate only in publisher staging, never mutate the committed source.
                TemplateManifest.makePortable(target, map.worldTemplateId(), map.artifactRevision());
            }
            for (String kind : List.of("acoustics", "navigation")) {
                Path target = root.resolve("payload/worlds/" + kind + "/" + revision + ".bin");
                Files.createDirectories(target.getParent());
                Files.copy(worlds.resolve(kind).resolve(revision + ".bin"), target);
            }
            PackagePreview preview = null;
            if (map.cartography() != null && !map.cartography().pages().isEmpty()) {
                preview = new PackagePreview("preview/cartography.bin", PackagePreview.CARTOGRAPHY, map.cartography().basePageId());
                Files.createDirectories(root.resolve("preview"));
                Files.write(root.resolve(preview.path()), CartographyCodec.encode(map.cartography()));
            }
            long sourceSchema = StrictJson.integer(StrictJson.read(metadata,
                PackageLimits.DEFAULT.maximumJsonBytes()), "schemaVersion");
            var compatibility = new MapCompatibility(minecraftVersion, Math.toIntExact(sourceSchema),
                AcousticTopologyCodec.FORMAT_VERSION,
                NavigationArtifactStore.format(root.resolve("payload/worlds/navigation/" + revision + ".bin")),
                NavigationGraph.STANDARD_PLAYER,
                config.veiledBuildFingerprint(), config.registryProfileFingerprint(), List.copyOf(stems));
            PanoramaDescriptor panorama = null;
            if (map.panorama() != null) {
                var media = panoramas.require(map.panorama().contentDigest());
                String prefix = "payload/media/panoramas/" + media.contentDigest() + "/";
                FileTreeOps.copyTree(media.root(), root.resolve(prefix), cancelled);
                Path mediaManifest = root.resolve(prefix + "manifest.json");
                panorama = new PanoramaDescriptor(map.panorama(), new PackageFile(prefix + "manifest.json", Files.size(mediaManifest), media.contentDigest()));
            }
            var files = new ArrayList<PackageFile>();
            try (var paths = Files.walk(root)) {
                for (Path path : paths.filter(Files::isRegularFile).sorted().toList()) {
                    if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException("Export cancelled");
                    files.add(new PackageFile(PackagePaths.relative(root, path), Files.size(path), PackageHashes.sha256(path)));
                }
            }
            var manifest = new PackageManifest(panorama == null ? PackageManifest.FORMAT : PackageManifest.FORMAT_V2,
                map.id(), map.revision(), map.artifactRevision(), map.worldTemplateId(),
                PackagePaths.relative(root, metadata), PackageManifest.READINESS, compatibility, files, preview, panorama);
            Files.writeString(root.resolve("package.json"), StrictJson.GSON.toJson(VersionedCatalogueJson.packageJson(manifest)));
            Path archive = staging.resolve("package.zip");
            try (var output = new ZipOutputStream(Files.newOutputStream(archive))) {
                try (var paths = Files.walk(root)) {
                    for (Path path : paths.filter(Files::isRegularFile).sorted().toList()) {
                        if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException("Export cancelled");
                        ZipEntry entry = new ZipEntry(PackagePaths.relative(root, path));
                        entry.setTime(0);
                        output.putNextEntry(entry);
                        Files.copy(path, output);
                        output.closeEntry();
                    }
                }
            }
            String digest = PackageHashes.sha256(archive);
            var selection = new InstalledMapSelection(digest, map.id(), map.revision(), map.worldTemplateId(), map.artifactRevision());
            PackageFile previewFile = preview == null ? null : files.stream().filter(file -> file.path().equals("preview/cartography.bin")).findFirst().orElseThrow();
            var release = new MapRelease(digest, map.displayName(), "", map.capacity(), selection,
                Files.size(archive), compatibility, previewFile, panorama, panorama == null ? 1 : 2);
            MapPackageValidator.validate(root, release, compatibility);
            Files.writeString(staging.resolve("release.json"), StrictJson.GSON.toJson(VersionedCatalogueJson.releaseJson(release)));
            if (previewFile != null) Files.copy(root.resolve(previewFile.path()), staging.resolve("cartography.bin"));
            requireCommitted(map, sourceMetadata, transactions);
            if (!metadataHash.equals(PackageHashes.sha256(sourceMetadata))) throw new IOException("Published map changed during export");
            FileTreeOps.deleteTree(root);
            if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException("Export cancelled");
            DurableFiles.forceTree(staging);
            Path target = config.outputDirectory().resolve(release.releaseId());
            if (Files.exists(target)) {
                if (Files.mismatch(staging.resolve("release.json"), target.resolve("release.json")) != -1
                        || !PackageHashes.sha256(target.resolve("package.zip")).equals(digest)) throw new IOException("Export release conflict");
            } else {
                Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE);
                DurableFiles.forceDirectory(config.outputDirectory());
            }
            return target;
        } finally { FileTreeOps.deleteTree(staging); }
    }

    private static void requireCommitted(MapDefinition expected, Path metadata, MapSaveTransactionStore transactions) throws IOException {
        if (transactions.hasTransactionForMap(expected.id()) || transactions.hasTransactionForTemplate(expected.worldTemplateId())
                || Files.exists(metadata.resolveSibling("draft.json"))) throw new IOException("Map has an unresolved publication or draft");
        var json = StrictJson.read(metadata, PackageLimits.DEFAULT.maximumJsonBytes());
        if (!expected.equals(MapStore.decodeInstalled(json))) throw new IOException("Published map identity changed");
    }
}
