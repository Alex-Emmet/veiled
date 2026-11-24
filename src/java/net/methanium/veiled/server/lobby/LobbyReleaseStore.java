package net.methanium.veiled.server.lobby;

import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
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
import net.methanium.veiled.infrastructure.navigation.storage.NavigationMetadata;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.server.lobby.content.HostContentSnapshot;
import net.methanium.veiled.server.lobby.content.PublicationContentScanner;

public final class LobbyReleaseStore {
    public enum InventoryStartup { SCAN, DEFER, IGNORE }

    private final Path directory, worldRoot;
    private final WorldTemplateStore templates;
    private final AcousticArtifactStore acoustics;
    private final LobbyReleaseInventory inventory;
    private final LobbySealOperations seals;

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
        cancellation.check();
        this.directory = directory.toAbsolutePath().normalize();
        this.worldRoot = worldRoot.toAbsolutePath().normalize();
        this.templates = templates;
        this.acoustics = acoustics;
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

    public LobbyRelease previewSnapshot(String id, MapDefinition definition) throws IOException {
        var cancellation = new IoCancellation();
        verifyDefinition(definition, cancellation);
        return new LobbyRelease(id, LobbyRelease.LEGACY_FORMAT, NavigationGraph.STANDARD_PLAYER, definition,
            inventory(definition, cancellation));
    }

    LobbyRelease snapshot(String id, MapDefinition definition, PrimaryLobbyHostContract host,
            HostContentSnapshot content) throws IOException {
        Objects.requireNonNull(host);
        Objects.requireNonNull(content);
        var cancellation = new IoCancellation();
        var navigation = verifyDefinition(definition, cancellation);
        var artifacts = inventory(definition, cancellation);
        var authoring = templates.revisionPath(definition.worldTemplateId(), definition.artifactRevision());
        var runtime = templates.matchVariants().revisionPath(definition.worldTemplateId(), definition.artifactRevision());
        var requirements = new PublicationContentScanner(content, cancellation).scan(authoring, runtime, navigation.compilationSemantics());
        return new LobbyRelease(id, LobbyRelease.FORMAT, NavigationGraph.STANDARD_PLAYER, definition, artifacts,
            host.mapCompatibility().withAcousticFormat(acousticFormat(definition)).withNavigationFormat(navigation.formatVersion()),
            host.adapterContract(), requirements);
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
        var navigation = verifyDefinition(release.definition(), cancellation);
        if (release.compatibility() != null && release.compatibility().acousticFormat() != acousticFormat(release.definition()))
            throw new LobbyArtifactIntegrityException("Lobby acoustic format differs from its published contract");
        if (release.compatibility() != null && release.compatibility().navigationFormat() != navigation.formatVersion())
            throw new LobbyArtifactIntegrityException("Lobby navigation format differs from its published contract");
        if (release.contentRequirements() != null
                && !release.contentRequirements().navigationSemantics().equals(navigation.compilationSemantics()))
            throw new LobbyArtifactIntegrityException("Lobby navigation semantics differ from its published contract");
        if (!inventoryByPath(inventory(release.definition(), cancellation)).equals(inventoryByPath(release.artifacts())))
            throw new LobbyArtifactIntegrityException("Lobby release artifact inventory or digest mismatch");
    }

    private static Map<String, LobbyRelease.Artifact> inventoryByPath(List<LobbyRelease.Artifact> artifacts) {
        return artifacts.stream().collect(java.util.stream.Collectors.toMap(LobbyRelease.Artifact::path, artifact -> artifact));
    }

    private int acousticFormat(MapDefinition map) throws IOException {
        return AcousticArtifactStore.format(acoustics.path(map.worldTemplateId(), map.artifactRevision()));
    }

    private NavigationMetadata verifyDefinition(MapDefinition map, IoCancellation cancellation) throws IOException {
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
            var navigation = acoustics.navigationArtifacts().validate(template, revision, NavigationValidationInput.from(map), cancellation::check);
            cancellation.check();
            return navigation;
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

    private List<LobbyRelease.Artifact> inventory(MapDefinition map, IoCancellation cancellation) throws IOException {
        var files = new ArrayList<Path>();
        for (var store : List.of(templates, templates.matchVariants())) {
            var revision = store.revisionPath(map.worldTemplateId(), map.artifactRevision());
            try (var paths = Files.walk(revision)) {
                var entries = paths.iterator();
                while (entries.hasNext()) {
                    var path = entries.next();
                    cancellation.check();
                    if (Files.isSymbolicLink(path)) throw new IOException("Symbolic link in lobby artifacts");
                    if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) files.add(path);
                }
            }
        }
        files.add(acoustics.path(map.worldTemplateId(), map.artifactRevision()));
        files.add(acoustics.navigationArtifacts().path(map.worldTemplateId(), map.artifactRevision()));
        var inventory = new ArrayList<LobbyRelease.Artifact>();
        for (var file : files) {
            cancellation.check();
            var absolute = file.toAbsolutePath().normalize();
            if (!absolute.startsWith(worldRoot) || Files.isSymbolicLink(file)) throw new IOException("Artifact outside world storage");
            inventory.add(new LobbyRelease.Artifact(PackagePaths.relative(worldRoot, absolute), Files.size(absolute), digest(absolute, cancellation)));
        }
        cancellation.check();
        inventory.sort(Comparator.comparing(LobbyRelease.Artifact::path));
        cancellation.check();
        return List.copyOf(inventory);
    }

    public static void verifyFiles(Path root, LobbyRelease release) throws IOException {
        verifyFiles(root, release, new IoCancellation());
    }

    public static void verifyFiles(Path root, LobbyRelease release, IoCancellation cancellation) throws IOException {
        cancellation.check();
        var canonical = root.toRealPath();
        for (var artifact : release.artifacts()) {
            cancellation.check();
            var path = PackagePaths.resolve(canonical, artifact.path()).normalize();
            if (!path.startsWith(canonical) || !path.toRealPath().equals(path)
                    || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) != artifact.length()
                    || !digest(path, cancellation).equals(artifact.sha256())) throw new LobbyArtifactIntegrityException("Lobby artifact mismatch: " + artifact.path());
        }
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
