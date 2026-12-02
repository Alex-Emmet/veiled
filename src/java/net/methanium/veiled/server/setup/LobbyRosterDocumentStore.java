package net.methanium.veiled.server.setup;

import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import net.methanium.veiled.infrastructure.persistence.VersionedJsonEnvelope;
import net.methanium.veiled.connection.JoinState;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public final class LobbyRosterDocumentStore implements AutoCloseable {
    private static final int MAX_DOCUMENT_BYTES = 16 * 1024 * 1024;
    private static final String RECOVERY_TYPE = "veiled-lobby-roster-recovery";
    private static final Set<String> RECOVERY_FIELDS = Set.of("prior", "candidate");
    private static final int MAX_RECOVERY_BYTES = 2 * MAX_DOCUMENT_BYTES + recoveryDocument(new JsonObject(), new JsonObject()).toString().length() - 4;

    public sealed interface WriteResult {
        record Committed(UUID commitId) implements WriteResult {}
        record PriorRetained(UUID commitId) implements WriteResult {}
        record NotCommitted(IOException cause) implements WriteResult {}
        record Uncertain(IOException cause) implements WriteResult {}
    }

    record Recovery(LobbyRosterDocument prior, LobbyRosterDocument candidate) {
        Recovery {
            Objects.requireNonNull(prior);
            Objects.requireNonNull(candidate);
            requireNext(prior, candidate);
        }
    }

    private record Snapshot(byte[] bytes, JsonObject wire, LobbyRosterDocument value) {}
    private record RecoveryDocument(Recovery value, JsonObject prior, JsonObject candidate) {}

    public record Opened(LobbyRosterDocumentStore store, LobbyRosterDocument committed,
            KnownPlayerDirectory.Store names, List<KnownPlayerDirectory.Identity> identities) {}

    private final Path file;
    private final Path previous;
    private final Path recovery;
    private FileChannel ownership;
    private KnownPlayerDirectory.Store names;

    LobbyRosterDocumentStore(Path file) {
        this.file = file.toAbsolutePath().normalize();
        this.previous = this.file.resolveSibling(this.file.getFileName() + ".previous");
        this.recovery = this.file.resolveSibling(this.file.getFileName() + ".recovery");
    }

    public static Opened open(WaitingRosterStore legacy) throws IOException {
        Path folder = legacy.path().toAbsolutePath().normalize().getParent();
        var store = new LobbyRosterDocumentStore(folder.resolve("roster-preferences.json"));
        try {
            store.claimOwnership();
            return store.openFiles(legacy, folder.resolve("known-players.json"));
        } catch (IOException | RuntimeException failure) {
            try { store.close(); }
            catch (IOException releaseFailure) { failure.addSuppressed(releaseFailure); }
            throw failure;
        }
    }

    private Opened openFiles(WaitingRosterStore legacy, Path namesPath) throws IOException {
        if (!exists(file) && !exists(recovery) && !exists(previous)) {
            var entries = legacy.load().entries();
            var legacyNames = entries.stream().map(entry ->
                new KnownPlayerDirectory.Identity(entry.playerId(), entry.lastKnownName(), 0)).toList();
            var identities = openNames(namesPath, legacyNames);
            var migrated = new LobbyRosterDocument(UUID.randomUUID(), 0, UUID.randomUUID(),
                "0".repeat(64), entries.stream().filter(entry -> entry.state() != JoinState.UNDECIDED).toList());
            replace(file, LobbyRosterDocumentCodec.encode(migrated).toString());
            if (!migrated.equals(load())) throw new IOException("Migrated roster preferences failed validation");
            return new Opened(this, recover(), names, identities);
        }
        var current = recover();
        var identities = openNames(namesPath, List.of());
        return new Opened(this, current, names, identities);
    }

    private List<KnownPlayerDirectory.Identity> openNames(Path path, List<KnownPlayerDirectory.Identity> legacyNames) {
        try {
            names = new KnownPlayerDirectory.Store(path, legacyNames);
            return names.load();
        } catch (IOException failure) {
            try { if (names != null) names.close(); }
            catch (IOException closeFailure) { failure.addSuppressed(closeFailure); }
            names = new KnownPlayerDirectory.Store(failure);
            net.methanium.veiled.Veiled.LOGGER.warn("Known player directory could not be loaded; existing data will be retained", failure);
            return List.of();
        }
    }

    private void claimOwnership() throws IOException {
        DurableFiles.createDirectories(file.getParent());
        var lock = file.resolveSibling(file.getFileName() + ".lock");
        ownership = FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        try {
            FileLock held = ownership.tryLock();
            if (held == null) throw new IOException("Another server owns these roster preferences");
        } catch (OverlappingFileLockException failure) {
            throw new IOException("Another server owns these roster preferences", failure);
        }
    }

    @Override
    public void close() throws IOException {
        try (var lock = ownership; var knownPlayers = names) {
            ownership = null;
            names = null;
        }
    }

    public LobbyRosterDocument recover() throws IOException {
        if (!exists(recovery)) return load();
        var intent = readRecovery();
        var result = reconcile(intent.value(), intent);
        if (result instanceof WriteResult.Uncertain uncertain) {
            throw new IOException("Roster preferences require storage repair before startup", uncertain.cause());
        }
        return result instanceof WriteResult.Committed ? intent.value().candidate() : intent.value().prior();
    }

    public WriteResult write(LobbyRosterDocument prior, LobbyRosterDocument candidate) {
        requireNext(prior, candidate);
        Snapshot observed;
        try {
            recover();
            observed = snapshot();
            if (!prior.equals(observed.value())) {
                return new WriteResult.Uncertain(new IOException("Unexpected roster preferences before write"));
            }
        } catch (IOException failure) {
            return new WriteResult.Uncertain(failure);
        }
        boolean intentEstablished = false;
        Path staging = null;
        try {
            var candidateWire = LobbyRosterDocumentCodec.encode(candidate);
            staging = stage(file, candidateWire.toString().getBytes(StandardCharsets.UTF_8));
            replace(previous, observed.bytes());
            intentEstablished = true;
            replace(recovery, recoveryDocument(observed.wire(), candidateWire).toString());
            Files.move(staging, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            DurableFiles.forceDirectory(file.getParent());
            clearRecovery();
            return new WriteResult.Committed(candidate.commitId());
        } catch (IOException failure) {
            return intentEstablished ? new WriteResult.Uncertain(failure) : new WriteResult.NotCommitted(failure);
        } finally {
            cleanup(staging);
        }
    }

    public WriteResult reconcile(LobbyRosterDocument prior, LobbyRosterDocument candidate) {
        try {
            return reconcile(new Recovery(prior, candidate), exists(recovery) ? readRecovery() : null);
        } catch (IOException failure) {
            return new WriteResult.Uncertain(failure);
        }
    }

    private WriteResult reconcile(Recovery expected, RecoveryDocument intent) {
        try {
            if (intent != null && !intent.value().equals(expected)) {
                throw new IOException("Roster recovery record differs from accepted operation");
            }
            var observed = snapshot();
            boolean committed = intent == null ? observed.value().equals(expected.candidate()) : observed.wire().equals(intent.candidate());
            boolean retained = intent == null ? observed.value().equals(expected.prior()) : observed.wire().equals(intent.prior());
            if (!committed && !retained) throw new IOException("Unrecognized roster preferences");

            DurableFiles.forceFile(file);
            DurableFiles.forceDirectory(file.getParent());
            clearRecovery();
            return committed ? new WriteResult.Committed(expected.candidate().commitId())
                : new WriteResult.PriorRetained(expected.prior().commitId());
        } catch (IOException failure) {
            return new WriteResult.Uncertain(failure);
        }
    }

    private LobbyRosterDocument load() throws IOException {
        return snapshot().value();
    }

    private Snapshot snapshot() throws IOException {
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(MAX_DOCUMENT_BYTES + 1);
            if (bytes.length > MAX_DOCUMENT_BYTES) throw new IOException("Roster document is too large");
            var wire = StrictJson.parse(bytes);
            return new Snapshot(bytes, wire, LobbyRosterDocumentCodec.decode(wire));
        }
    }

    private RecoveryDocument readRecovery() throws IOException {
        byte[] bytes = net.methanium.veiled.infrastructure.persistence.AtomicDocumentStore.readBytes(recovery, MAX_RECOVERY_BYTES)
            .orElseThrow(() -> new IOException("Roster recovery record disappeared"));
        var source = StrictJson.parse(bytes);
        var object = VersionedJsonEnvelope.unwrapOrLegacy(source, RECOVERY_TYPE, RECOVERY_FIELDS);
        if (!object.keySet().equals(RECOVERY_FIELDS) || !object.get("prior").isJsonObject()
                || !object.get("candidate").isJsonObject()) {
            throw new IOException("Invalid roster recovery record");
        }

        try {
            var prior = object.getAsJsonObject("prior");
            var candidate = object.getAsJsonObject("candidate");
            return new RecoveryDocument(new Recovery(LobbyRosterDocumentCodec.decode(prior),
                LobbyRosterDocumentCodec.decode(candidate)), prior, candidate);
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid roster recovery record", invalid);
        }
    }

    private static JsonObject recoveryDocument(JsonObject prior, JsonObject candidate) {
        var payload = new JsonObject();
        payload.add("prior", prior);
        payload.add("candidate", candidate);
        return VersionedJsonEnvelope.wrap(RECOVERY_TYPE, payload);
    }

    private void clearRecovery() {
        try {
            if (Files.deleteIfExists(recovery)) DurableFiles.forceDirectory(recovery.getParent());
        } catch (IOException failure) {
            net.methanium.veiled.Veiled.LOGGER.warn("Could not clean up resolved roster recovery record", failure);
        }
    }

    private static void requireNext(LobbyRosterDocument prior, LobbyRosterDocument candidate) {
        if (candidate.preferenceRevision() != Math.incrementExact(prior.preferenceRevision())
                || candidate.commitId().equals(prior.commitId())) {
            throw new IllegalArgumentException("Invalid next roster commit identity");
        }
    }

    static boolean exists(Path path) {
        return Files.exists(path, LinkOption.NOFOLLOW_LINKS);
    }

    static void replace(Path path, String content) throws IOException {
        replace(path, content.getBytes(StandardCharsets.UTF_8));
    }

    private static void replace(Path path, byte[] content) throws IOException {
        Path staging = stage(path, content);
        try {
            Files.move(staging, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            DurableFiles.forceDirectory(path.getParent());
        } finally {
            cleanup(staging);
        }
    }

    private static Path stage(Path path, byte[] content) throws IOException {
        int limit = path.getFileName().toString().endsWith(".recovery") ? MAX_RECOVERY_BYTES : MAX_DOCUMENT_BYTES;
        if (content.length > limit) throw new IOException("Roster document is too large");
        DurableFiles.createDirectories(path.getParent());
        Path staging = Files.createTempFile(path.getParent(), ".roster-", ".part");
        try {
            Files.write(staging, content);
            DurableFiles.forceFile(staging);
            return staging;
        } catch (IOException failure) {
            cleanup(staging);
            throw failure;
        }
    }

    private static void cleanup(Path staging) {
        if (staging == null) return;
        try {
            Files.deleteIfExists(staging);
        } catch (IOException failure) {
            net.methanium.veiled.Veiled.LOGGER.warn("Could not clean up roster staging file", failure);
        }
    }
}
