package net.methanium.veiled.server.lobby;

import net.methanium.veiled.server.lobby.inventory.LobbyArtifactIntegrityException;
import net.methanium.veiled.server.lobby.inventory.LobbyPagedInventoryWriter;
import net.methanium.veiled.server.lobby.inventory.LobbyArtifactInventoryReader;
import net.methanium.veiled.server.lobby.inventory.LobbyArtifactInventory;
import net.methanium.veiled.hosting.catalogue.archive.PackageManifest;
import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.hosting.catalogue.archive.CartographyArchiveRef;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.packageio.PackageNavigation;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.publication.MapValidationService;

import net.methanium.veiled.infrastructure.persistence.DurableWriteResult;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.CancellationInputStream;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.template.TemplateManifest;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationMetadata;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.infrastructure.navigation.storage.PublishedNavigationInput;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.server.lobby.content.HostContentSnapshot;
import net.methanium.veiled.server.lobby.content.PublicationContentScanner;

public final class LobbyReleaseStore {
    public enum InventoryStartup { SCAN, DEFER, IGNORE }

    private final Path directory, worldRoot;
    private final WorldTemplateStore templates;
    private final AcousticArtifactStore acoustics;
    private final SpatialArtifactPins pins;
    private final LobbyReleaseInventory inventory;
    private final LobbySealOperations seals;
    private final LobbyPublication publication;

    public LobbyReleaseStore(Path directory, Path worldRoot, WorldTemplateStore templates,
            AcousticArtifactStore acoustics, SpatialArtifactPins pins) {
        this(directory, worldRoot, templates, acoustics, pins, new IoCancellation());
    }

    public LobbyReleaseStore(Path directory, Path worldRoot, WorldTemplateStore templates,
            AcousticArtifactStore acoustics, SpatialArtifactPins pins, IoCancellation cancellation) {
        this(directory, worldRoot, templates, acoustics, pins, cancellation, InventoryStartup.SCAN);
    }

    public LobbyReleaseStore(Path directory, Path worldRoot, WorldTemplateStore templates,
            AcousticArtifactStore acoustics, SpatialArtifactPins pins, boolean scanInventory) {
        this(directory, worldRoot, templates, acoustics, pins, scanInventory ? InventoryStartup.SCAN : InventoryStartup.IGNORE);
    }

    public LobbyReleaseStore(Path directory, Path worldRoot, WorldTemplateStore templates,
            AcousticArtifactStore acoustics, SpatialArtifactPins pins, InventoryStartup startup) {
        this(directory, worldRoot, templates, acoustics, pins, new IoCancellation(), startup);
    }

    private LobbyReleaseStore(Path directory, Path worldRoot, WorldTemplateStore templates,
            AcousticArtifactStore acoustics, SpatialArtifactPins pins, IoCancellation cancellation, InventoryStartup startup) {
        this(directory, worldRoot, templates, acoustics, pins, cancellation, startup, null);
    }

    public LobbyReleaseStore(Path directory, Path worldRoot, WorldTemplateStore templates, AcousticArtifactStore acoustics,
            SpatialArtifactPins pins, InventoryStartup startup, MapRepository maps, Path sourceDirectory) {
        this(directory, worldRoot, templates, acoustics, pins, new IoCancellation(), startup,
            new LobbyPublication(maps, sourceDirectory));
    }

    private LobbyReleaseStore(Path directory, Path worldRoot, WorldTemplateStore templates,
            AcousticArtifactStore acoustics, SpatialArtifactPins pins, IoCancellation cancellation, InventoryStartup startup,
            LobbyPublication publication) {
        cancellation.check();
        this.directory = directory.toAbsolutePath().normalize();
        this.worldRoot = worldRoot.toAbsolutePath().normalize();
        this.templates = templates;
        this.acoustics = acoustics;
        this.publication = publication;
        this.pins = pins;
        inventory = new LobbyReleaseInventory(this, this.directory, pins);
        seals = new LobbySealOperations(this, pins);
        switch (startup) {
            case SCAN -> inventory.rebuild(cancellation);
            case DEFER -> inventory.defer();
            case IGNORE -> {}
        }
    }

    Path path(String id) {
        if (!LobbyRelease.validId(id)) throw new IllegalArgumentException("Invalid lobby release ID");
        return directory.resolve(id + ".json");
    }

    void requireDirectory() throws IOException {
        if (!directory.toRealPath().equals(directory) || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Invalid lobby release directory: " + directory);
        }
    }

    @FunctionalInterface
    public interface IoOperation<T> {
        T run() throws IOException;
    }

    synchronized <T> T writeLocked(IoOperation<T> operation) throws IOException {
        Path ancestor = directory;
        while (ancestor != null && Files.notExists(ancestor, LinkOption.NOFOLLOW_LINKS)) ancestor = ancestor.getParent();
        if (ancestor == null || !ancestor.toRealPath().equals(ancestor)) {
            throw new IOException("Lobby release directory has an invalid ancestor: " + directory);
        }
        DurableFiles.createDirectories(directory);
        requireDirectory();
        T value = null;
        boolean completed = false;
        try (var channel = FileChannel.open(directory.resolve(".release.lock"), StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS); var lock = channel.tryLock()) {
            if (lock == null) throw new IOException("Lobby release directory is busy");
            value = operation.run();
            completed = true;
        } catch (OverlappingFileLockException busy) {
            throw new IOException("Lobby release directory is busy", busy);
        } catch (IOException failure) {
            if (!completed) throw failure;
            net.methanium.veiled.Veiled.LOGGER.warn("Could not close the lobby release directory lock", failure);
        }
        return value;
    }

    public <T> T withCurrentDocument(LobbyReleaseCodec.Document expected, IoOperation<T> operation) throws IOException {
        return writeLocked(() -> {
            var current = readDocument(expected.release().releaseId());
            if (!current.identity().equals(expected.identity())) throw new LobbyArtifactIntegrityException("Lobby release manifest changed");
            return operation.run();
        });
    }

    public LobbyReleaseInventory inventory() { return inventory; }
    LobbySealOperations seals() { return seals; }

    public LobbyRelease read(String id) throws IOException {
        return readDocument(id).release();
    }

    public LobbyReleaseCodec.Document readDocument(String id) throws IOException {
        return readDocument(id, new IoCancellation());
    }

    public LobbyReleaseCodec.Document readDocument(String id, IoCancellation cancellation) throws IOException {
        return LobbyReleaseCodec.decode(id, readManifest(id, cancellation));
    }

    public byte[] readManifest(String id) throws IOException {
        return readManifest(id, new IoCancellation());
    }

    public byte[] readManifest(String id, IoCancellation cancellation) throws IOException {
        requireDirectory();
        return readManifestFile(path(id), cancellation);
    }

    public static byte[] readManifestFile(Path file, IoCancellation cancellation) throws IOException {
        cancellation.check();
        var attributes = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attributes.isRegularFile() || attributes.size() > LobbyReleaseCodec.MAX_BYTES) {
            throw new LobbyReleaseCodec.InvalidManifest("Invalid lobby release manifest: " + file, null);
        }
        try (var input = new CancellationInputStream(Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS), cancellation::check)) {
            byte[] bytes = input.readNBytes(LobbyReleaseCodec.MAX_BYTES + 1);
            if (bytes.length > LobbyReleaseCodec.MAX_BYTES) {
                throw new LobbyReleaseCodec.InvalidManifest("Lobby release metadata is too large", null);
            }
            return bytes;
        }
    }

    public static LobbyRelease decodeManifest(String id, byte[] bytes) throws IOException {
        return LobbyReleaseCodec.decode(id, bytes).release();
    }

    public LobbyRelease seal(String id, MapDefinition definition, PrimaryLobbyHostContract host,
            HostContentSnapshot content) throws IOException {
        var result = seals.publish(UUID.randomUUID(), seals.prepare(id, definition, host, content));
        return switch (result) {
            case DurableWriteResult.Committed<LobbyReleaseCodec.Document> committed -> committed.value().release();
            case DurableWriteResult.NotCommitted<LobbyReleaseCodec.Document> rejected -> throw rejected.cause();
            case DurableWriteResult.Unresolved<LobbyReleaseCodec.Document> uncertain -> throw uncertain.cause();
        };
    }

    public LobbyArtifactInventory.Paged stagePagedInventory(LobbyReleaseCodec.Document document, Path staging,
            IoCancellation cancellation) throws IOException {
        return seals.stageInventory(document, staging, cancellation);
    }

    LobbyArtifactInventory.Paged stageInventoryAssets(LobbyRelease release, Path staging,
            IoCancellation cancellation) throws IOException {
        try (var assets = openAssets(release, cancellation)) {
            var source = forAssets(assets);
            source.verifyRetained(release, cancellation);
            try (var rows = source.inventoryCursor(release.definition(), release.hasPinnedNavigation(), release.cartographyArchive(), cancellation)) {
                return LobbyPagedInventoryWriter.stage(staging, rows, release.hasPinnedNavigation(),
                    release.cartographyArchive() == null ? null : LobbyRelease.cartographyArtifact(release.cartographyArchive()), cancellation);
            }
        }
    }

    public LobbyRelease previewSnapshot(String id, MapDefinition definition) throws IOException {
        var cancellation = new IoCancellation();
        verifyDefinition(definition, false, null, cancellation);
        return new LobbyRelease(id, LobbyRelease.LEGACY_FORMAT, NavigationGraph.STANDARD_PLAYER, definition,
            inventory(definition, false, null, cancellation));
    }

    public LobbyRelease previewSnapshot(String id, MapDefinition definition, UUID publicationId) throws IOException {
        if (publication == null) throw new IOException("Publication preview source is unavailable");
        try (var assets = publication.materialize(definition, publicationId, LobbyRelease.LEGACY_FORMAT, new IoCancellation())) {
            var store = forAssets(assets);
            var cancellation = new IoCancellation();
            boolean pinned = Files.exists(assets.worldRoot().resolve(PackageManifest.PINNED_SOURCE_PATH));
            store.verifyDefinition(definition, pinned, publicationId, cancellation);
            return new LobbyRelease(id, LobbyRelease.LEGACY_FORMAT, NavigationGraph.STANDARD_PLAYER, definition,
                store.inventory(definition, false, null, cancellation));
        }
    }

    LobbyRelease snapshot(String id, MapDefinition definition, PrimaryLobbyHostContract host,
            HostContentSnapshot content) throws IOException {
        Objects.requireNonNull(host);
        Objects.requireNonNull(content);

        var cancellation = new IoCancellation();
        if (publication == null) return snapshot(id, definition, host, content, null, null, cancellation);

        var publicationId = publication.selected(definition);
        try (var assets = publication.materialize(definition, publicationId, LobbyRelease.FORMAT, cancellation)) {
            return forAssets(assets).snapshot(id, definition.withCartography(null), host, content, publicationId,
                assets.cartography, cancellation);
        }
    }

    private LobbyRelease snapshot(String id, MapDefinition definition, PrimaryLobbyHostContract host,
            HostContentSnapshot content, UUID publicationId, CartographyArchiveRef cartography, IoCancellation cancellation) throws IOException {
        boolean pinned = publicationId != null && Files.exists(worldRoot.resolve(PackageManifest.PINNED_SOURCE_PATH));
        int navigationFormat = verifyDefinition(definition, pinned, publicationId, cancellation);
        LobbyArtifactInventory artifacts;
        if (publicationId == null) artifacts = new LobbyArtifactInventory.Inline(inventory(definition, pinned, cartography, cancellation));
        else try (var rows = inventoryCursor(definition, pinned, cartography, cancellation)) {
            artifacts = LobbyPagedInventoryWriter.stage(directory, rows, pinned,
                cartography == null ? null : LobbyRelease.cartographyArtifact(cartography), cancellation);
        }
        var authoring = templates.revisionPath(definition.worldTemplateId(), definition.artifactRevision());
        var runtime = templates.matchVariants().revisionPath(definition.worldTemplateId(), definition.artifactRevision());
        var requirements = new PublicationContentScanner(content, cancellation, PackageLimits.deployment()).scan(authoring, runtime,
            NavigationMetadata.compilationSemantics(navigationFormat));
        var target = host.mapCompatibility();
        var movement = PagedNavigationFile.movement(navigationFormat).id();
        var compatibility = new MapCompatibility(target.minecraftVersion(), MapDefinition.CURRENT_SCHEMA, acousticFormat(definition),
            navigationFormat, movement, target.veiledBuildFingerprint(), target.registryProfileFingerprint(),
            target.requiredStemIds());
        var release = new LobbyRelease(id, publicationId == null ? LobbyRelease.BOUND_PATH_SOURCE_FORMAT : LobbyRelease.FORMAT,
            movement, definition, artifacts,
            compatibility, host.adapterContract(), requirements, publicationId, cartography);
        PrimaryLobbyCompatibility.require(host, content, release, runtimeStem(release));
        return release;
    }

    public String runtimeStem(LobbyRelease release) throws IOException {
        var map = release.definition();
        var stem = templates.matchVariants().revisionPath(map.worldTemplateId(), map.artifactRevision()).resolve("stem");
        verifySourcePath(stem);
        try (var input = Files.newInputStream(stem, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(257);
            if (bytes.length > 256) throw new LobbyArtifactIntegrityException("Lobby runtime stem identifier is too long");
            var id = java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString().strip();
            if (!id.matches("[a-z0-9_.-]+:[a-z0-9/._-]+")) throw new LobbyArtifactIntegrityException("Invalid lobby runtime stem identifier");
            return id;
        }
    }

    public void verify(LobbyRelease release) throws IOException {
        verify(release, new IoCancellation());
    }

    public void verify(LobbyRelease release, IoCancellation cancellation) throws IOException {
        verifyAndReadStem(release, cancellation);
    }

    public String verifyAndReadStem(LobbyRelease release, IoCancellation cancellation) throws IOException {
        try (var assets = openAssets(release, cancellation)) {
            return verifyAssets(release, assets, cancellation);
        }
    }

    public static final class Assets implements AutoCloseable {
        private final Path worldRoot;
        private final Path staging;
        private final CartographyArchiveRef cartography;

        Assets(Path worldRoot, Path staging, CartographyArchiveRef cartography) {
            this.worldRoot = worldRoot;
            this.staging = staging;
            this.cartography = cartography;
        }

        public Path worldRoot() { return worldRoot; }

        @Override public void close() throws IOException {
            if (staging != null) FileTreeOps.deleteTree(staging);
        }
    }

    public Assets openAssets(LobbyRelease release, IoCancellation cancellation) throws IOException {
        cancellation.check();
        if (release.publicationId() == null) return new Assets(worldRoot, null, null);
        if (publication == null) throw new LobbyArtifactIntegrityException("No H2 source configured for lobby publication " + release.publicationId());
        return publication.materialize(release.definition(), release.publicationId(), release.format(), cancellation);
    }

    void requireCurrentPublication(LobbyRelease release) throws IOException {
        if (release.publicationId() != null && (publication == null || !publication.isSelected(release))) {
            throw new LobbyArtifactIntegrityException("The selected lobby publication changed before sealing");
        }
    }

    private LobbyReleaseStore forAssets(Assets assets) {
        var root = assets.worldRoot();
        if (worldRoot.equals(root)) return this;
        return new LobbyReleaseStore(directory, root, WorldTemplateStore.readOnly(root.resolve("templates")),
            AcousticArtifactStore.readOnly(root.resolve("acoustics")), pins, false);
    }

    public String verifyAssets(LobbyRelease release, Assets assets, IoCancellation cancellation) throws IOException {
        if (!Objects.equals(release.cartographyArchive(), assets.cartography)) {
            throw new LobbyArtifactIntegrityException("Lobby cartography differs from its H2 publication");
        }
        return forAssets(assets).verifyRetained(release, cancellation);
    }

    public String verifyRetained(LobbyRelease release, IoCancellation cancellation) throws IOException {
        int navigationFormat = verifyDefinition(release.definition(), release.hasPinnedNavigation(), release.publicationId(), cancellation);
        if (release.compatibility() != null && release.compatibility().acousticFormat() != acousticFormat(release.definition()))
            throw new LobbyArtifactIntegrityException("Lobby acoustic format differs from its published contract");
        if (release.compatibility() != null && release.compatibility().navigationFormat() != navigationFormat)
            throw new LobbyArtifactIntegrityException("Lobby navigation format differs from its published contract");
        if (!release.movementProfile().equals(PagedNavigationFile.movement(navigationFormat).id()))
            throw new LobbyArtifactIntegrityException("Lobby navigation movement differs from its published contract");
        if (release.contentRequirements() != null
                && !release.contentRequirements().navigationSemantics().equals(NavigationMetadata.compilationSemantics(navigationFormat)))
            throw new LobbyArtifactIntegrityException("Lobby navigation semantics differ from its published contract");
        try (var actual = inventoryCursor(release.definition(), release.hasPinnedNavigation(), release.cartographyArchive(), cancellation);
                var expected = openInventory(release, cancellation)) {
            for (;;) {
                var file = actual.next();
                var sealed = expected.next();
                if (!Objects.equals(file, sealed)) throw new LobbyArtifactIntegrityException("Lobby release artifact inventory or digest mismatch");
                if (file == null) break;
            }
        }
        return runtimeStem(release);
    }

    public Path metadataRoot() { return directory; }

    public LobbyArtifactInventory.Cursor openInventory(LobbyRelease release, IoCancellation cancellation) throws IOException {
        return LobbyArtifactInventoryReader.open(directory, release.inventory(),
            pins.pin(release.definition().worldTemplateId(), release.definition().artifactRevision()), cancellation);
    }

    private int acousticFormat(MapDefinition map) throws IOException {
        return AcousticArtifactStore.format(acoustics.path(map.worldTemplateId(), map.artifactRevision()));
    }

    public static PublishedNavigationInput publishedNavigation(Path root, NavigationArtifactStore store, MapDefinition map,
            boolean pinned, UUID publicationId, String movement, IoCancellation cancellation) throws IOException {
        int format = NavigationArtifactStore.format(store.path(map.worldTemplateId(), map.artifactRevision()));
        if (pinned) {
            try {
                return PackageNavigation.validate(root, map, format, movement, store, cancellation, publicationId);
            } catch (IOException invalid) {
                throw new LobbyArtifactIntegrityException("Invalid pinned lobby navigation for publication " + publicationId, invalid);
            }
        }
        if (PagedNavigationFile.stableDestinations(format)) {
            throw new LobbyReleaseCodec.RepublishingRequired("Lobby navigation format " + format + " requires its exact pinned source");
        }
        return null;
    }

    private int verifyDefinition(MapDefinition map, boolean pinned, UUID publicationId, IoCancellation cancellation) throws IOException {
        cancellation.check();
        var report = new MapValidationService().validateDefinition(map);
        if (map.schemaVersion() != MapDefinition.CURRENT_SCHEMA || map.kind() != MapKind.LOBBY
                || !report.valid()) throw new LobbyArtifactIntegrityException("Invalid lobby definition: " + report.issues());
        try {
            net.methanium.veiled.tutorial.TutorialLessonRegistry.validate(map);
        } catch (IOException invalid) {
            throw new LobbyArtifactIntegrityException(invalid.getMessage(), invalid);
        }
        String template = map.worldTemplateId(); long revision = map.artifactRevision();
        for (var store : List.of(templates, templates.matchVariants())) {
            var root = store.revisionPath(template, revision).toAbsolutePath().normalize();
            verifySourcePath(root.resolve("manifest.json"));
            verifySourcePath(root.resolve("stem"));
            TemplateManifest.validate(root, template, revision, true, cancellation);
        }
        verifySourcePath(acoustics.path(template, revision));
        verifySourcePath(acoustics.navigationArtifacts().path(template, revision));
        try (var topology = acoustics.load(template, revision, cancellation)) {
            cancellation.check();
            if (!topology.requiresNavigation() || !topology.requiresMatchTemplate()
                    || !new net.methanium.veiled.infrastructure.acoustic.compilation.AcousticMapValidator().validate(map, topology, cancellation::check).valid())
                throw new LobbyArtifactIntegrityException("Lobby compiled capabilities are invalid");
        }
        try {
            var store = acoustics.navigationArtifacts();
            int format = NavigationArtifactStore.format(store.path(template, revision));
            var expected = publishedNavigation(worldRoot, store, map, pinned, publicationId, PagedNavigationFile.movement(format).id(), cancellation);
            if (expected != null) return expected.receipt().compatibility().formatVersion();
            var navigation = store.validate(template, revision, NavigationValidationInput.from(map), cancellation::check);
            cancellation.check();
            return navigation.formatVersion();
        } catch (net.methanium.veiled.server.runtime.VeiledOperationException | net.methanium.veiled.map.validation.MapCompilationException invalid) {
            throw new LobbyArtifactIntegrityException("Lobby navigation destinations are invalid", invalid);
        }
    }

    private void verifySourcePath(Path path) throws IOException {
        Path file = path.toAbsolutePath().normalize();
        if (!file.startsWith(worldRoot) || !file.equals(file.toRealPath())
                || !Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isRegularFile()) {
            throw new LobbyArtifactIntegrityException("Invalid lobby artifact path: " + path);
        }
    }

    private List<LobbyRelease.Artifact> inventory(MapDefinition map, boolean pinned,
            CartographyArchiveRef cartography, IoCancellation cancellation) throws IOException {
        var inventory = new ArrayList<LobbyRelease.Artifact>();
        try (var rows = inventoryCursor(map, pinned, cartography, cancellation)) {
            for (LobbyRelease.Artifact row; (row = rows.next()) != null;) inventory.add(row);
        }
        return List.copyOf(inventory);
    }

    LobbyArtifactInventory.Cursor inventoryCursor(MapDefinition map, boolean pinned,
            CartographyArchiveRef cartography, IoCancellation cancellation) throws IOException {
        var names = new net.methanium.veiled.hosting.catalogue.archive.SortedPathInventory(Comparator.naturalOrder(), cancellation::check);
        try {
            for (var store : List.of(templates, templates.matchVariants())) {
                var revision = store.revisionPath(map.worldTemplateId(), map.artifactRevision());
                FileTreeOps.visit(revision, cancellation, path -> {
                    if (Files.isSymbolicLink(path)) throw new IOException("Symbolic link in lobby artifacts");
                    if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) names.add(PackagePaths.relative(worldRoot, path));
                });
            }
            names.add(PackagePaths.relative(worldRoot, acoustics.path(map.worldTemplateId(), map.artifactRevision())));
            names.add(PackagePaths.relative(worldRoot, acoustics.navigationArtifacts().path(map.worldTemplateId(), map.artifactRevision())));
            if (pinned) {
                names.add(PackageManifest.PINNED_SOURCE_PATH);
                names.add(PackageManifest.NAVIGATION_RECEIPT_PATH);
            }
            if (cartography != null) names.add(PackagePaths.relative(worldRoot, cartography.path(worldRoot)));
            var sorted = names.finish();
            return new LobbyArtifactInventory.Cursor() {
                private boolean closed;
                @Override public LobbyRelease.Artifact next() throws IOException {
                    cancellation.check();
                    if (closed) throw new IOException("Lobby inventory cursor is closed");
                    String name = sorted.next();
                    if (name == null) return null;
                    var path = PackagePaths.resolve(worldRoot, name);
                    verifySourcePath(path);
                    return new LobbyRelease.Artifact(name, Files.size(path), digest(path, cancellation));
                }
                @Override public void close() throws IOException {
                    if (closed) return;
                    closed = true;
                    try { sorted.close(); } finally { names.close(); }
                }
            };
        } catch (IOException | RuntimeException | Error failure) {
            try { names.close(); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    public static void verifyFiles(Path root, LobbyRelease release) throws IOException {
        verifyFiles(root, release, new IoCancellation());
    }

    public static void verifyFiles(Path root, LobbyRelease release, IoCancellation cancellation) throws IOException {
        verifyFilesAndCount(root, release, cancellation);
    }

    public static long verifyFilesAndCount(Path root, LobbyRelease release, IoCancellation cancellation) throws IOException {
        return verifyFilesAndCount(root, LobbyArtifactInventoryReader.inline(release.artifacts(), cancellation), cancellation);
    }

    public static long verifyFilesAndCount(Path root, LobbyArtifactInventory.Cursor artifacts, IoCancellation cancellation) throws IOException {
        cancellation.check();
        long count = 0;
        var canonical = root.toRealPath();
        try (artifacts) {
            for (LobbyRelease.Artifact artifact; (artifact = artifacts.next()) != null;) {
                cancellation.check();
                var path = PackagePaths.resolve(canonical, artifact.path()).normalize();
                if (!path.startsWith(canonical) || !path.toRealPath().equals(path)
                        || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) != artifact.length()
                        || !digest(path, cancellation).equals(artifact.sha256())) throw new LobbyArtifactIntegrityException("Lobby artifact mismatch: " + artifact.path());
                count = Math.incrementExact(count);
            }
        }
        return count;
    }

    private static String digest(Path file, IoCancellation cancellation) throws IOException {
        try {
            var hash = java.security.MessageDigest.getInstance("SHA-256");
            try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                byte[] buffer = new byte[65536];
                for (int count; (count = input.read(buffer)) != -1;) {
                    cancellation.check();
                    hash.update(buffer, 0, count);
                }
            }
            cancellation.check();
            return HexFormat.of().formatHex(hash.digest());
        } catch (java.security.NoSuchAlgorithmException failure) { throw new AssertionError(failure); }
    }
}
