package net.methanium.veiled.map.packageio;

import net.methanium.veiled.hosting.catalogue.archive.PackageFile;
import net.methanium.veiled.hosting.catalogue.archive.PackageArchive;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.hosting.catalogue.archive.PackageManifest;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.archive.PackagePreview;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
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
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.template.TemplateManifest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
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
        var cancellation = new IoCancellation(cancelled);
        var limits = PackageLimits.deployment();
        Path sourceMetadata = maps.resolve(map.id()).resolve("map.json");
        requireCommitted(map, sourceMetadata, transactions, limits);
        String metadataHash = inspect(sourceMetadata, cancellation).sha256();
        Files.createDirectories(config.outputDirectory());
        try (var scratch = PackageScratch.track(config.outputDirectory())) {
            return stage(map, sourceMetadata, worlds, panoramas, transactions, config, minecraftVersion, cancellation, limits,
                metadataHash, scratch);
        }
    }

    private static Path stage(MapDefinition map, Path sourceMetadata, Path worlds, PanoramaStore panoramas,
            MapSaveTransactionStore transactions, PackageExportConfiguration config, String minecraftVersion,
            IoCancellation cancellation, PackageLimits limits, String metadataHash, PackageScratch scratch) throws IOException {
        Path staging = Files.createTempDirectory(config.outputDirectory(), ".export-");
        try {
            Path root = Files.createDirectory(staging.resolve("package"));
            Path metadata = root.resolve("payload/maps/" + map.id() + "/map.json");
            Files.createDirectories(metadata.getParent());
            scratch.copy(sourceMetadata, metadata, cancellation::check);
            String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(map.worldTemplateId().getBytes(StandardCharsets.UTF_8));
            String revision = encoded + "/revisions/" + map.artifactRevision();
            var stems = new TreeSet<String>();
            for (String kind : List.of("templates", "match-templates")) {
                Path source = worlds.resolve(kind).resolve(revision);
                Path target = root.resolve("payload/worlds/" + kind + "/" + revision);
                FileTreeOps.copyTree(source, target, cancellation::requested, scratch::open);
                String stem = Files.readString(target.resolve("stem")).trim();
                stems.add(stem);
                // Regenerate only in publisher staging, never mutate the committed source.
                TemplateManifest.makePortable(target, map.worldTemplateId(), map.artifactRevision(), scratch);
            }
            for (String kind : List.of("acoustics", "navigation")) {
                Path target = root.resolve("payload/worlds/" + kind + "/" + revision + ".bin");
                Files.createDirectories(target.getParent());
                scratch.copy(worlds.resolve(kind).resolve(revision + ".bin"), target, cancellation::check);
            }
            PackagePreview preview = null;
            if (map.cartography() != null && !map.cartography().pages().isEmpty()) {
                preview = new PackagePreview("preview/cartography.bin", PackagePreview.CARTOGRAPHY, map.cartography().basePageId());
                Files.createDirectories(root.resolve("preview"));
                scratch.write(root.resolve(preview.path()), CartographyCodec.encode(map.cartography()));
            }
            long sourceSchema = StrictJson.integer(StrictJson.read(metadata,
                limits.maximumJsonBytes()), "schemaVersion");
            var compatibility = new MapCompatibility(minecraftVersion, Math.toIntExact(sourceSchema),
                AcousticArtifactStore.format(root.resolve("payload/worlds/acoustics/" + revision + ".bin")),
                NavigationArtifactStore.format(root.resolve("payload/worlds/navigation/" + revision + ".bin")),
                NavigationGraph.STANDARD_PLAYER,
                config.veiledBuildFingerprint(), config.registryProfileFingerprint(), List.copyOf(stems));
            PanoramaDescriptor panorama = null;
            if (map.panorama() != null) {
                var media = panoramas.require(map.panorama().contentDigest());
                String prefix = "payload/media/panoramas/" + media.contentDigest() + "/";
                FileTreeOps.copyTree(media.root(), root.resolve(prefix), cancellation::requested, scratch::open);
                Path mediaManifest = root.resolve(prefix + "manifest.json");
                panorama = new PanoramaDescriptor(map.panorama(), new PackageFile(prefix + "manifest.json", Files.size(mediaManifest), media.contentDigest()));
            }
            boolean streamed = config.streamedArchive();
            int version = streamed ? 3 : panorama == null ? 1 : 2;
            String format = streamed ? PackageManifest.FORMAT_V3 : version == 1 ? PackageManifest.FORMAT : PackageManifest.FORMAT_V2;
            var streamedInventory = streamed ? PackageArchive.prepareInventory(root, limits, scratch, cancellation::check) : null;
            var files = streamed ? List.<PackageFile>of() : inventory(root, limits, cancellation);
            var manifest = new PackageManifest(format,
                map.id(), map.revision(), map.artifactRevision(), map.worldTemplateId(),
                PackagePaths.relative(root, metadata), PackageManifest.READINESS, compatibility, files, preview, panorama, streamedInventory);
            scratch.write(root.resolve("package.json"),
                StrictJson.GSON.toJson(VersionedCatalogueJson.packageJson(manifest)).getBytes(StandardCharsets.UTF_8));
            String archiveName = PackageArchive.filename(version);
            Path archive = staging.resolve(archiveName);
            var content = streamed ? PackageArchive.writeStreamed(root, manifest, archive, limits, scratch, cancellation::check)
                : writeZip(root, files, archive, limits, cancellation, scratch);
            String digest = content.sha256();
            var selection = new InstalledMapSelection(digest, map.id(), map.revision(), map.worldTemplateId(), map.artifactRevision());
            PackageFile previewFile = null;
            if (preview != null) {
                var inspected = inspect(root.resolve(preview.path()), cancellation);
                previewFile = new PackageFile(preview.path(), inspected.byteLength(), inspected.sha256());
            }
            var release = new MapRelease(digest, map.displayName(), "", map.capacity(), selection,
                content.byteLength(), compatibility, previewFile, panorama, version);
            MapPackageValidator.validate(root, release, compatibility, limits);
            scratch.write(staging.resolve("release.json"),
                StrictJson.GSON.toJson(VersionedCatalogueJson.releaseJson(release)).getBytes(StandardCharsets.UTF_8));
            if (previewFile != null) scratch.copy(root.resolve(previewFile.path()), staging.resolve("cartography.bin"), cancellation::check);
            requireCommitted(map, sourceMetadata, transactions, limits);
            if (!metadataHash.equals(inspect(sourceMetadata, cancellation).sha256())) throw new IOException("Published map changed during export");
            FileTreeOps.deleteTree(root);
            cancellation.check();
            DurableFiles.forceTree(staging);
            Path target = config.outputDirectory().resolve(release.releaseId());
            if (Files.exists(target)) {
                if (Files.mismatch(staging.resolve("release.json"), target.resolve("release.json")) != -1
                        || !inspect(target.resolve(archiveName), cancellation).sha256().equals(digest)) throw new IOException("Export release conflict");
            } else {
                Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE);
                DurableFiles.forceDirectory(config.outputDirectory());
            }
            return target;
        } finally { FileTreeOps.deleteTree(staging); }
    }

    private static PackageHashes.Content writeZip(Path root, List<PackageFile> files, Path archive, PackageLimits limits,
            IoCancellation cancellation, PackageScratch scratch) throws IOException {
        try (var destination = scratch.open(archive, limits.maximumArchiveBytes());
                var output = new ZipOutputStream(new java.io.BufferedOutputStream(destination, 64 * 1024))) {
            byte[] buffer = new byte[64 * 1024];
            writeEntry(root, "package.json", output, buffer, cancellation);
            for (var file : files) writeEntry(root, file.path(), output, buffer, cancellation);
        }
        if (Files.size(archive) > limits.maximumArchiveBytes()) throw new IOException("Archive size exceeds deployment limit");
        return inspect(archive, cancellation);
    }

    private static List<PackageFile> inventory(Path root, PackageLimits limits, IoCancellation cancellation) throws IOException {
        var files = new ArrayList<PackageFile>();
        long total = 0;
        try (var paths = Files.walk(root)) {
            for (Path path : (Iterable<Path>) paths::iterator) {
                cancellation.check();
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) continue;
                if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Nonregular package entry");
                if (files.size() >= limits.maximumFiles() - 1) throw new IOException("Package file count limit");
                long bytes = Files.size(path);
                if (bytes > limits.maximumFileBytes() || bytes > limits.maximumExpandedBytes() - total) {
                    throw new IOException("Package size limit");
                }
                var content = inspect(path, cancellation);
                if (content.byteLength() != bytes) throw new IOException("Package entry changed during export");
                files.add(new PackageFile(PackagePaths.relative(root, path), bytes, content.sha256()));
                total += bytes;
            }
        }
        files.sort(Comparator.comparing(PackageFile::path));
        return files;
    }

    private static PackageHashes.Content inspect(Path path, IoCancellation cancellation) throws IOException {
        try (var input = Files.newInputStream(path)) {
            return PackageHashes.inspect(input, cancellation::check);
        }
    }

    private static void writeEntry(Path root, String name, ZipOutputStream output, byte[] buffer,
            IoCancellation cancellation) throws IOException {
        cancellation.check();
        var entry = new ZipEntry(name);
        entry.setTime(0);
        output.putNextEntry(entry);
        try (var input = Files.newInputStream(PackagePaths.resolve(root, name))) {
            FileTreeOps.copyBytes(input, output, buffer, cancellation);
        }
        output.closeEntry();
    }

    private static void requireCommitted(MapDefinition expected, Path metadata, MapSaveTransactionStore transactions,
            PackageLimits limits) throws IOException {
        if (transactions.hasTransactionForMap(expected.id()) || transactions.hasTransactionForTemplate(expected.worldTemplateId())
                || Files.exists(metadata.resolveSibling("draft.json"))) throw new IOException("Map has an unresolved publication or draft");
        var json = StrictJson.read(metadata, limits.maximumJsonBytes());
        if (!expected.equals(MapStore.decodeInstalled(json))) throw new IOException("Published map identity changed");
    }
}
