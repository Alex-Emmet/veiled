package net.methanium.veiled.server.lobby;

import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.persistence.MapJson;
import net.methanium.veiled.map.publication.MapValidationService;

import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.map.spatial.SpatialDestinations;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;
import net.methanium.veiled.infrastructure.world.*;

public final class LobbyReleaseStore {
    private final Path directory, worldRoot;
    private final WorldTemplateStore templates;
    private final AcousticArtifactStore acoustics;
    private final SpatialArtifactPins pins;
    private static final com.google.gson.Gson JSON = MapJson.create();

    public LobbyReleaseStore(Path directory, Path worldRoot, WorldTemplateStore templates,
            AcousticArtifactStore acoustics, SpatialArtifactPins pins) {
        this.directory = directory;
        this.worldRoot = worldRoot.toAbsolutePath().normalize();
        this.templates = templates; this.acoustics = acoustics; this.pins = pins;
        try {
            if (Files.isDirectory(directory)) try (var files = Files.list(directory)) {
                for (var file : files.filter(value -> value.toString().endsWith(".json")).toList()) {
                    var release = read(file.getFileName().toString().replaceFirst("\\.json$", ""));
                    pins.pin(release.definition().worldTemplateId(), release.definition().artifactRevision());
                }
            }
        } catch (IOException | RuntimeException failure) {
            pins.unreadable();
            net.methanium.veiled.Veiled.LOGGER.error("Lobby release inventory is unreadable; pruning and deletion are blocked", failure);
        }
    }

    private Path path(String id) {
        if (id == null || !id.matches("[a-z0-9][a-z0-9._-]*")) throw new IllegalArgumentException("Invalid lobby release ID");
        return directory.resolve(id + ".json");
    }
    public LobbyRelease read(String id) throws IOException {
        return decodeManifest(id, readManifest(id));
    }

    public byte[] readManifest(String id) throws IOException {
        try (var input = Files.newInputStream(path(id))) {
            var bytes = input.readNBytes(16 * 1024 * 1024 + 1);
            if (bytes.length > 16 * 1024 * 1024) throw new IOException("Lobby release metadata is too large");
            return bytes;
        }
    }

    public static LobbyRelease decodeManifest(String id, byte[] bytes) throws IOException {
        if (bytes.length > 16 * 1024 * 1024) throw new IOException("Lobby release metadata is too large");
        try {
            var manifest = java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                .decode(java.nio.ByteBuffer.wrap(bytes)).toString();
            var release = JSON.fromJson(manifest, LobbyRelease.class);
            if (release == null || !release.releaseId().equals(id)) throw new IOException("Lobby release identity mismatch");
            return release;
        } catch (RuntimeException failure) {
            throw new IOException("Invalid lobby release metadata", failure);
        }
    }

    public LobbyRelease seal(String id, MapDefinition definition) throws IOException {
        path(id);
        var release = snapshot(id, definition);
        DurableFiles.createDirectories(directory);
        var staged = directory.resolve(id + ".staged-" + UUID.randomUUID());
        try {
            Files.writeString(staged, JSON.toJson(release), StandardOpenOption.CREATE_NEW);
            DurableFiles.forceFile(staged);
            Files.createLink(path(id), staged);
            pins.pin(definition.worldTemplateId(), definition.artifactRevision());
            DurableFiles.forceDirectory(directory);
        } finally { Files.deleteIfExists(staged); }
        return release;
    }

    public LobbyRelease snapshot(String id, MapDefinition definition) throws IOException {
        if (definition.kind() != MapKind.LOBBY) throw new IllegalArgumentException("Lobby map required");
        verifyDefinition(definition);
        return new LobbyRelease(id, LobbyRelease.FORMAT, NavigationGraph.STANDARD_PLAYER, definition, inventory(definition));
    }

    public void verify(LobbyRelease release) throws IOException {
        verifyDefinition(release.definition());
        if (!inventoryByPath(inventory(release.definition())).equals(inventoryByPath(release.artifacts())))
            throw new IOException("Lobby release artifact inventory or digest mismatch");
    }

    private static Map<String, LobbyRelease.Artifact> inventoryByPath(List<LobbyRelease.Artifact> artifacts) {
        return artifacts.stream().collect(java.util.stream.Collectors.toMap(LobbyRelease.Artifact::path, artifact -> artifact));
    }

    private void verifyDefinition(MapDefinition map) throws IOException {
        var report = new MapValidationService().validateDefinition(map);
        if (map.schemaVersion() != MapDefinition.CURRENT_SCHEMA || map.kind() != MapKind.LOBBY
                || !report.valid()) throw new IOException("Invalid lobby definition: " + report.issues());
        net.methanium.veiled.tutorial.TutorialLessonRegistry.validate(map);
        String template = map.worldTemplateId(); long revision = map.artifactRevision();
        for (var store : List.of(templates, templates.matchVariants())) {
            var validation = store.validate(template, revision, true);
            if (!validation.valid()) throw new IOException(validation.reason());
        }
        var topology = acoustics.load(template, revision);
        var graph = acoustics.navigationArtifacts().load(template, revision);
        if (!topology.requiresNavigation() || !topology.requiresMatchTemplate()
                || !new net.methanium.veiled.infrastructure.acoustic.compilation.AcousticMapValidator().validate(map, topology).valid())
            throw new IOException("Lobby compiled capabilities are invalid");
        NavigationGraphValidator.validateDestinations(graph, SpatialDestinations.required(map));
    }

    private List<LobbyRelease.Artifact> inventory(MapDefinition map) throws IOException {
        var files = new ArrayList<Path>();
        for (var store : List.of(templates, templates.matchVariants())) {
            var revision = store.revisionPath(map.worldTemplateId(), map.artifactRevision());
            try (var paths = Files.walk(revision)) {
                for (var path : paths.toList()) {
                    if (Files.isSymbolicLink(path)) throw new IOException("Symbolic link in lobby artifacts");
                    if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) files.add(path);
                }
            }
        }
        files.add(acoustics.path(map.worldTemplateId(), map.artifactRevision()));
        files.add(acoustics.navigationArtifacts().path(map.worldTemplateId(), map.artifactRevision()));
        var inventory = new ArrayList<LobbyRelease.Artifact>();
        for (var file : files) {
            var absolute = file.toAbsolutePath().normalize();
            if (!absolute.startsWith(worldRoot) || Files.isSymbolicLink(file)) throw new IOException("Artifact outside world storage");
            inventory.add(new LobbyRelease.Artifact(PackagePaths.relative(worldRoot, absolute), Files.size(absolute), digest(absolute)));
        }
        inventory.sort(Comparator.comparing(LobbyRelease.Artifact::path));
        return List.copyOf(inventory);
    }

    public static void verifyFiles(Path root, LobbyRelease release) throws IOException {
        var canonical = root.toRealPath();
        for (var artifact : release.artifacts()) {
            var path = PackagePaths.resolve(canonical, artifact.path()).normalize();
            if (!path.startsWith(canonical) || !path.toRealPath().equals(path)
                    || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) != artifact.length()
                    || !digest(path).equals(artifact.sha256())) throw new IOException("Lobby artifact mismatch: " + artifact.path());
        }
    }

    private static String digest(Path file) throws IOException {
        try {
            var hash = java.security.MessageDigest.getInstance("SHA-256");
            try (var input = Files.newInputStream(file)) {
                byte[] buffer = new byte[65536];
                for (int count; (count = input.read(buffer)) != -1;) hash.update(buffer, 0, count);
            }
            return HexFormat.of().formatHex(hash.digest());
        } catch (java.security.NoSuchAlgorithmException failure) { throw new AssertionError(failure); }
    }
}
