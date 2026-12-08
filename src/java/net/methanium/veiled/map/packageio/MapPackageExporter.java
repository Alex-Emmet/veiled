package net.methanium.veiled.map.packageio;

import net.methanium.veiled.hosting.catalogue.archive.PackageFile;
import net.methanium.veiled.hosting.catalogue.archive.CartographyArchiveRef;
import net.methanium.veiled.hosting.catalogue.archive.CartographyPreviewPages;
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
import net.methanium.veiled.map.model.MapIds;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.persistence.MapCartographyFiles;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.map.persistence.PanoramaStore;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind;
import net.methanium.veiled.map.publication.PublicationRepository.PublicationLease;
import net.methanium.veiled.map.publication.PublishedMapFiles;

import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.template.TemplateManifest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.DigestInputStream;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;
import net.methanium.veiled.network.codec.cartography.CartographyCodec;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;
import net.methanium.veiled.infrastructure.world.*;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;

/** Runs under the manager's exclusive publication lease on its bounded content worker. */
public final class MapPackageExporter {
    private MapPackageExporter() {}

    public static Path export(MapDefinition map, Path maps, Path worlds, PanoramaStore panoramas, MapSaveTransactionStore transactions,
            PackageExportConfiguration config, String minecraftVersion, BooleanSupplier cancelled) throws IOException {
        try (var staging = new StagingCleanup()) {
            return export(map, maps, worlds, panoramas, transactions, config, minecraftVersion, cancelled, staging);
        }
    }

    public static Path export(MapDefinition map, Path maps, Path worlds, PanoramaStore panoramas, MapSaveTransactionStore transactions,
            PackageExportConfiguration config, String minecraftVersion, BooleanSupplier cancelled, StagingCleanup staging)
            throws IOException {
        if (map.kind() != MapKind.MATCH) throw new IOException("Only match maps can be exported as private-host packages");
        var cancellation = new IoCancellation(cancelled);
        var limits = PackageLimits.deployment();
        Path sourceMetadata = maps.resolve(map.id()).resolve("map.json");
        requireCommitted(map, sourceMetadata, transactions, limits, staging);
        String metadataHash = inspect(sourceMetadata, cancellation).sha256();
        return export(map.id(), panoramas, config, minecraftVersion, cancellation, limits, staging, (root, metadata, targetWorlds, scratch) -> {
            scratch.copy(sourceMetadata, metadata, cancellation::check);
            var reference = MapCartographyFiles.reference(StrictJson.read(metadata, limits.maximumJsonBytes()));
            if (reference != null) {
                if (reference.bytes() > limits.maximumFileBytes()) throw new IOException("Map cartography exceeds the package file limit");
                Path archive = reference.path(metadata.getParent());
                Files.createDirectories(archive.getParent());
                scratch.copy(reference.path(sourceMetadata.getParent()), archive, reference.bytes(), cancellation::check);
            }
            copyCommittedWorlds(map, worlds, targetWorlds, cancellation, scratch);
            return new StagedRelease(map, false, null, null);
        }, () -> {
            requireCommitted(map, sourceMetadata, transactions, limits, staging);
            if (!metadataHash.equals(inspect(sourceMetadata, cancellation).sha256())) throw new IOException("Published map changed during export");
        });
    }

    public static Path export(String mapId, UUID sourceMapId, PublicationRepository repository, PanoramaStore panoramas,
            PackageExportConfiguration config, String minecraftVersion, BooleanSupplier cancelled) throws IOException {
        return export(mapId, sourceMapId, repository, null, panoramas, config, minecraftVersion, cancelled);
    }

    public static Path export(String mapId, UUID sourceMapId, PublicationRepository repository, Function<Revision, View> pin,
            PanoramaStore panoramas, PackageExportConfiguration config, String minecraftVersion, BooleanSupplier cancelled)
            throws IOException {
        try (var staging = new StagingCleanup()) {
            var selected = repository.headId(sourceMapId).orElseThrow(() -> new IOException("Map has no immutable publication"));
            return exportPublication(mapId, sourceMapId, selected, repository, pin, panoramas, config, minecraftVersion,
                cancelled, staging);
        } catch (java.sql.SQLException failure) {
            throw new IOException("Could not select the exported publication", failure);
        }
    }

    public static Path exportPublication(String mapId, UUID sourceMapId, UUID selected, PublicationRepository repository,
            Function<Revision, View> pin, PanoramaStore panoramas, PackageExportConfiguration config, String minecraftVersion,
            BooleanSupplier cancelled, StagingCleanup staging) throws IOException {
        MapIds.require(mapId);
        var cancellation = new IoCancellation(cancelled);
        var limits = PackageLimits.deployment();
        try (var lease = repository.leasePublication(selected)) {
            var manifest = lease.checked().manifest();
            if (!manifest.intent().source().mapId().equals(sourceMapId)) throw new IOException("Selected publication identity differs");
            return export(mapId, panoramas, config, minecraftVersion, cancellation, limits, staging,
                (root, metadata, targetWorlds, scratch) -> {
                    var materialized = PublishedMapFiles.materializePackage(repository, manifest, mapId, metadata, targetWorlds, scratch,
                        cancellation, limits.maximumJsonBytes(), limits.maximumFileBytes());
                    var map = materialized.definition();
                    var products = materialized.products();
                    if (products.require(ArtifactKind.MATCH_TEMPLATE).encodedRevision() != map.artifactRevision()
                            || products.require(ArtifactKind.ACOUSTIC).encodedRevision() != map.artifactRevision()) {
                        throw new IOException("Package world and acoustic products must share the map artifact revision");
                    }
                    long navigationRevision = products.require(ArtifactKind.NAVIGATION).encodedRevision();
                    boolean pinned = PackageNavigation.stage(root, map, manifest, pin, scratch, limits, cancellation);
                    var preparation = stageRuntimePreparation(root, lease, scratch, limits, cancellation);
                    // Imported maps use runtime optical capture with the existing package inventory.
                    return new StagedRelease(map, pinned, preparation,
                        navigationRevision == map.artifactRevision() ? null : navigationRevision);
                }, () -> {});
        } catch (java.sql.SQLException failure) {
            throw new IOException("Could not lease the exported publication", failure);
        }
    }

    public static final class StagingCleanup implements AutoCloseable {
        private Path directory;
        private CompletableFuture<Void> backingReleased;
        private CompletableFuture<Void> cleanupReceipt;

        private Path create(Path output) throws IOException {
            if (directory != null) throw new IllegalStateException("Export staging is already owned");
            directory = Files.createTempDirectory(output, ".export-");
            return directory;
        }

        private void retainBacking(CompletableFuture<Void> released) {
            backingReleased = released;
        }

        public CompletableFuture<Void> requestRelease() {
            if (cleanupReceipt == null) {
                var backing = backingReleased == null ? CompletableFuture.<Void>completedFuture(null) : backingReleased;
                var owned = directory;
                directory = null;
                cleanupReceipt = owned == null ? backing
                    : DetachedStorageDrain.releaseAfterRetrying("package export staging", backing,
                        () -> FileTreeOps.deleteTree(owned)).settled();
            }
            return cleanupReceipt.copy();
        }

        @Override public void close() throws IOException {
            if (directory == null) return;
            if (backingReleased != null) {
                requestRelease();
                return;
            }
            try {
                FileTreeOps.deleteTree(directory);
                directory = null;
            } catch (IOException | RuntimeException failure) {
                requestRelease();
                throw failure;
            }
        }
    }

    private record StagedRelease(MapDefinition map, boolean pinnedNavigation, Integer runtimePreparationFormat,
            Long navigationRevision) {
        String readiness() {
            if (runtimePreparationFormat != null) {
                return pinnedNavigation ? PackageManifest.PINNED_PREPARATION_READINESS : PackageManifest.PREPARATION_READINESS;
            }
            return pinnedNavigation ? PackageManifest.PINNED_READINESS : PackageManifest.READINESS;
        }
    }

    private static Integer stageRuntimePreparation(Path root, PublicationLease lease, PackageScratch scratch,
            PackageLimits limits, IoCancellation cancellation) throws IOException {
        var receipt = lease.checked().manifest().artifacts().get(ArtifactKind.RUNTIME_PREP);
        if (receipt == null) return null;

        var path = root.resolve(PackageManifest.RUNTIME_PREPARATION_PATH);
        Files.createDirectories(path.getParent());
        var digest = PackageHashes.sha256Digest();
        try (var input = new DigestInputStream(lease.open(ArtifactKind.RUNTIME_PREP), digest);
                var output = scratch.open(path, Math.min(receipt.blob().byteLength(), limits.maximumFileBytes()))) {
            FileTreeOps.copyBytes(input, output, new byte[64 * 1024], cancellation);
        } catch (java.sql.SQLException failure) {
            throw new IOException("Could not export the published runtime preparation", failure);
        }
        if (!HexFormat.of().formatHex(digest.digest()).equals(receipt.blob().digest().hex())) {
            throw new IOException("Runtime preparation bytes differ from the admitted publication");
        }
        return receipt.compatibility().formatVersion();
    }

    @FunctionalInterface
    private interface ReleaseFiles {
        StagedRelease stage(Path root, Path metadata, Path worlds, PackageScratch scratch) throws IOException;
    }

    private static Path export(String mapId, PanoramaStore panoramas, PackageExportConfiguration config,
            String minecraftVersion, IoCancellation cancellation, PackageLimits limits, StagingCleanup staging, ReleaseFiles source,
            PackageHashes.Checkpoint checkSource) throws IOException {
        Files.createDirectories(config.outputDirectory());
        try (var scratch = PackageScratch.track(config.outputDirectory())) {
            return stage(mapId, panoramas, config, minecraftVersion, cancellation, limits, source, checkSource, scratch, staging);
        }
    }

    private static String worldRevision(MapDefinition map, long revision) {
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(map.worldTemplateId().getBytes(StandardCharsets.UTF_8));
        return encoded + "/revisions/" + revision;
    }

    private static void copyCommittedWorlds(MapDefinition map, Path worlds, Path targetWorlds, IoCancellation cancellation,
            PackageScratch scratch) throws IOException {
        String revision = worldRevision(map, map.artifactRevision());
        for (String kind : List.of("templates", "match-templates")) {
            Path source = worlds.resolve(kind).resolve(revision);
            Path target = targetWorlds.resolve(kind).resolve(revision);
            FileTreeOps.copyTree(source, target, cancellation::requested, scratch::open);
            TemplateManifest.makePortable(target, map.worldTemplateId(), map.artifactRevision(), scratch);
        }
        for (String kind : List.of("acoustics", "navigation")) {
            Path target = targetWorlds.resolve(kind).resolve(revision + ".bin");
            Files.createDirectories(target.getParent());
            scratch.copy(worlds.resolve(kind).resolve(revision + ".bin"), target, cancellation::check);
        }
    }

    private static Path stage(String mapId, PanoramaStore panoramas, PackageExportConfiguration config, String minecraftVersion,
            IoCancellation cancellation, PackageLimits limits, ReleaseFiles source, PackageHashes.Checkpoint checkSource,
            PackageScratch scratch, StagingCleanup cleanup) throws IOException {
        try (cleanup) {
            Path staging = cleanup.create(config.outputDirectory());
            Path root = Files.createDirectory(staging.resolve("package"));
            Path metadata = root.resolve("payload/maps/" + mapId + "/map.json");
            Files.createDirectories(metadata.getParent());
            Path worlds = root.resolve("payload/worlds");
            var staged = source.stage(root, metadata, worlds, scratch);
            var map = staged.map();
            if (map.kind() != MapKind.MATCH) throw new IOException("Only match maps can be exported as private-host packages");
            String revision = worldRevision(map, map.artifactRevision());
            var stems = new TreeSet<String>();
            for (String kind : List.of("templates", "match-templates")) {
                String stem = Files.readString(worlds.resolve(kind).resolve(revision).resolve("stem")).trim();
                stems.add(stem);
            }
            boolean streamed = staged.pinnedNavigation() || staged.runtimePreparationFormat() != null || config.streamedArchive();
            var mapMetadata = StrictJson.read(metadata, limits.maximumJsonBytes());
            var preview = writePreview(root, mapId, metadata.getParent(), mapMetadata, streamed, scratch, limits, cancellation, cleanup);
            long sourceSchema = StrictJson.integer(mapMetadata, "schemaVersion");
            Long navigationRevision = staged.navigationRevision();
            String navigationPath = navigationRevision == null ? revision : worldRevision(map, navigationRevision);
            int navigationFormat = NavigationArtifactStore.format(root.resolve("payload/worlds/navigation/" + navigationPath + ".bin"));
            var compatibility = new MapCompatibility(minecraftVersion, Math.toIntExact(sourceSchema),
                AcousticArtifactStore.format(root.resolve("payload/worlds/acoustics/" + revision + ".bin")),
                navigationFormat, PagedNavigationFile.movement(navigationFormat).id(),
                config.veiledBuildFingerprint(), config.registryProfileFingerprint(), List.copyOf(stems), staged.runtimePreparationFormat(),
                navigationRevision == null ? null : MapCompatibility.PRODUCT_REVISION_FORMAT);
            PanoramaDescriptor panorama = null;
            if (map.panorama() != null) {
                var media = panoramas.require(map.panorama().contentDigest());
                String prefix = "payload/media/panoramas/" + media.contentDigest() + "/";
                FileTreeOps.copyTree(media.root(), root.resolve(prefix), cancellation::requested, scratch::open);
                Path mediaManifest = root.resolve(prefix + "manifest.json");
                panorama = new PanoramaDescriptor(map.panorama(), new PackageFile(prefix + "manifest.json", Files.size(mediaManifest), media.contentDigest()));
            }
            int version = streamed ? 3 : panorama == null ? 1 : 2;
            String format = streamed ? PackageManifest.FORMAT_V3 : version == 1 ? PackageManifest.FORMAT : PackageManifest.FORMAT_V2;
            var streamedInventory = streamed ? PackageArchive.prepareInventory(root, limits, scratch, cancellation::check) : null;
            var files = streamed ? List.<PackageFile>of() : inventory(root, limits, cancellation);
            var manifest = new PackageManifest(format,
                map.id(), map.revision(), map.artifactRevision(), map.worldTemplateId(),
                PackagePaths.relative(root, metadata), staged.readiness(),
                compatibility, files, preview, panorama, streamedInventory, navigationRevision);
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
            MapPackageValidator.validate(root, release, compatibility, limits, cancellation, cleanup::retainBacking);
            scratch.write(staging.resolve("release.json"),
                StrictJson.GSON.toJson(VersionedCatalogueJson.releaseJson(release)).getBytes(StandardCharsets.UTF_8));
            if (previewFile != null && !preview.paged()) {
                scratch.copy(root.resolve(previewFile.path()), staging.resolve("cartography.bin"), cancellation::check);
            }
            FileTreeOps.deleteTree(root);
            Files.createDirectory(root);
            try {
                PackageArchive.extract(archive, root, release, limits, cancellation::requested, ignored -> {}, scratch);
            } finally {
                FileTreeOps.deleteTree(root);
            }
            checkSource.check();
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
        }
    }

    private static PackagePreview writePreview(Path root, String mapId, Path metadataDirectory,
            com.google.gson.JsonObject metadata, boolean streamed, PackageScratch scratch, PackageLimits limits,
            IoCancellation cancellation, StagingCleanup cleanup) throws IOException {
        var read = new PackageCartographyRead();
        return read.validateAndRelease(() -> {
            var map = read.open(metadata, mapId, metadataDirectory);
            var cartography = map.cartography();
            PackagePreview preview = null;
            if (cartography != null && !cartography.pages().isEmpty()) {
                Files.createDirectories(root.resolve("preview"));
                var archive = CartographyArchiveRef.read(metadata);
                String initialPage = cartography.basePageId();
                if (streamed && archive != null) {
                    var identity = new CartographyPreviewPages.PackageManifestIdentity(map.id(), map.revision(),
                        map.artifactRevision(), initialPage);
                    var previewRoot = CartographyPreviewPages.build(archive.path(metadataDirectory),
                        root.resolve(CartographyPreviewPages.TREE_PATH), archive, identity, scratch, cancellation::check);
                    preview = new PackagePreview(CartographyPreviewPages.ROOT_PATH, CartographyPreviewPages.FORMAT, initialPage);
                    scratch.write(root.resolve(preview.path()), CartographyPreviewPages.encode(previewRoot));
                } else {
                    if (!CartographyCodec.fitsLegacy(cartography)) {
                        throw new IOException(streamed ? "Save the map with an indexed cartography archive before exporting."
                            : "ZIP previews cannot represent this cartography. Export with archiveFormat=v3.");
                    }
                    preview = new PackagePreview(PackagePreview.LEGACY_PATH, PackagePreview.CARTOGRAPHY, initialPage);
                    try (var output = scratch.open(root.resolve(preview.path()), limits.maximumFileBytes())) {
                        CartographyCodec.write(cartography, output, limits.maximumFileBytes());
                    }
                }
            }
            return preview;
        }, cleanup::retainBacking);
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
            PackageLimits limits, StagingCleanup cleanup) throws IOException {
        if (transactions.hasTransactionForMap(expected.id()) || transactions.hasTransactionForTemplate(expected.worldTemplateId())
                || Files.exists(metadata.resolveSibling("draft.json"))) throw new IOException("Map has an unresolved publication or draft");
        var json = StrictJson.read(metadata, limits.maximumJsonBytes());
        var read = new PackageCartographyRead();
        read.validateAndRelease(() -> {
            if (!expected.equals(read.open(json, expected.id(), metadata.getParent())))
                throw new IOException("Published map identity changed");
            return null;
        }, cleanup::retainBacking);
    }
}
