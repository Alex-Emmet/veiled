package net.methanium.veiled.server.setup;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.methanium.veiled.config.json.ExactIntegers;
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
    private static final Gson JSON = ExactIntegers.configure(new GsonBuilder()).create();
    private static final int MAX_DOCUMENT_BYTES = 16 * 1024 * 1024;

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

    public record Opened(LobbyRosterDocumentStore store, LobbyRosterDocument committed,
            KnownPlayerDirectory.Store names, List<KnownPlayerDirectory.Identity> identities) {}

    private final Path file;
    private final Path previous;
    private final Path recovery;
    private FileChannel ownership;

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
            return store.openFiles(legacy, new KnownPlayerDirectory.Store(folder.resolve("known-players.json")));
        } catch (IOException | RuntimeException failure) {
            try { store.close(); }
            catch (IOException releaseFailure) { failure.addSuppressed(releaseFailure); }
            throw failure;
        }
    }

    private Opened openFiles(WaitingRosterStore legacy, KnownPlayerDirectory.Store names) throws IOException {
        if (!exists(file) && !exists(recovery) && !exists(previous)) {
            var entries = legacy.load().entries();
            var identities = new java.util.LinkedHashMap<UUID, KnownPlayerDirectory.Identity>();
            for (var entry : names.load()) identities.put(entry.playerId(), entry);
            for (var entry : entries) identities.putIfAbsent(entry.playerId(),
                new KnownPlayerDirectory.Identity(entry.playerId(), entry.lastKnownName(), 0));
            names.write(List.copyOf(identities.values()));
            names.load();
            var migrated = new LobbyRosterDocument(UUID.randomUUID(), 0, UUID.randomUUID(),
                "0".repeat(64), entries.stream().filter(entry -> entry.state() != JoinState.UNDECIDED).toList());
            replace(file, JSON.toJson(migrated));
            if (!migrated.equals(load())) throw new IOException("Migrated roster preferences failed validation");
        }
        var current = recover();
        List<KnownPlayerDirectory.Identity> identities;
        try {
            identities = names.load();
        } catch (IOException failure) {
            net.methanium.veiled.Veiled.LOGGER.warn("Known player directory could not be loaded; existing data will be retained", failure);
            identities = List.of();
        }
        return new Opened(this, current, names, identities);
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
        if (ownership != null) {
            ownership.close();
            ownership = null;
        }
    }

    public LobbyRosterDocument recover() throws IOException {
        if (!exists(recovery)) return load();
        var intent = readRecovery();
        var result = reconcile(intent.prior(), intent.candidate());
        if (result instanceof WriteResult.Uncertain uncertain) {
            throw new IOException("Roster preferences require storage repair before startup", uncertain.cause());
        }
        return result instanceof WriteResult.Committed ? intent.candidate() : intent.prior();
    }

    public WriteResult write(LobbyRosterDocument prior, LobbyRosterDocument candidate) {
        requireNext(prior, candidate);
        try {
            if (!prior.equals(recover())) {
                return new WriteResult.Uncertain(new IOException("Unexpected roster preferences before write"));
            }
        } catch (IOException failure) {
            return new WriteResult.Uncertain(failure);
        }
        boolean intentEstablished = false;
        Path staging = null;
        try {
            staging = stage(file, JSON.toJson(candidate));
            replace(previous, JSON.toJson(prior));
            intentEstablished = true;
            replace(recovery, JSON.toJson(new Recovery(prior, candidate)));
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
            if (exists(recovery) && !readRecovery().equals(new Recovery(prior, candidate))) {
                throw new IOException("Roster recovery record differs from accepted operation");
            }
            var observed = load();
            if (!observed.equals(candidate) && !observed.equals(prior)) throw new IOException("Unrecognized roster preferences");
            DurableFiles.forceFile(file);
            DurableFiles.forceDirectory(file.getParent());
            clearRecovery();
            return observed.equals(candidate) ? new WriteResult.Committed(candidate.commitId())
                : new WriteResult.PriorRetained(prior.commitId());
        } catch (IOException failure) {
            return new WriteResult.Uncertain(failure);
        }
    }

    private LobbyRosterDocument load() throws IOException {
        return decode(StrictJson.read(file, MAX_DOCUMENT_BYTES));
    }

    private Recovery readRecovery() throws IOException {
        var object = StrictJson.read(recovery, 2 * MAX_DOCUMENT_BYTES + 64);
        if (!object.keySet().equals(Set.of("prior", "candidate"))
                || !object.get("prior").isJsonObject() || !object.get("candidate").isJsonObject()) {
            throw new IOException("Invalid roster recovery record");
        }
        try {
            return new Recovery(decode(object.getAsJsonObject("prior")), decode(object.getAsJsonObject("candidate")));
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid roster recovery record", invalid);
        }
    }

    private static LobbyRosterDocument decode(com.google.gson.JsonObject object) throws IOException {
        if (!object.keySet().equals(Set.of("commitId", "preferenceRevision", "operationId", "operationDigest", "preferences"))) {
            throw new IOException("Invalid roster preferences fields");
        }
        StrictJson.integer(object, "preferenceRevision");
        try {
            var document = JSON.fromJson(object, LobbyRosterDocument.class);
            if (!JSON.toJsonTree(document).equals(object)) throw new IOException("Noncanonical roster preferences");
            return document;
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid roster preferences", invalid);
        }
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
        Path staging = stage(path, content);
        try {
            Files.move(staging, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            DurableFiles.forceDirectory(path.getParent());
        } finally {
            cleanup(staging);
        }
    }

    private static Path stage(Path path, String content) throws IOException {
        DurableFiles.createDirectories(path.getParent());
        Path staging = Files.createTempFile(path.getParent(), ".roster-", ".part");
        try {
            Files.writeString(staging, content);
            if (Files.size(staging) > (path.getFileName().toString().endsWith(".recovery")
                    ? 2 * MAX_DOCUMENT_BYTES + 64 : MAX_DOCUMENT_BYTES)) {
                throw new IOException("Roster document is too large");
            }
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
