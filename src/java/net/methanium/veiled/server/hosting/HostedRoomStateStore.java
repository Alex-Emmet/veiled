package net.methanium.veiled.server.hosting;

import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.config.validation.ConfigValidator;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;

/** One authoritative private-room snapshot. There is deliberately no non-atomic move fallback. */
public final class HostedRoomStateStore {
    public record Snapshot(int schema, UUID commitId, String releaseId, InstalledMapSelection selection,
            WaitingConfig config, long configRevision, long selectionRevision, UUID operationId, String operationDigest) {
        public Snapshot {
            Objects.requireNonNull(commitId);
            Objects.requireNonNull(config);
            ConfigValidator.validate(config);
            if (schema != 1 || configRevision < 0 || selectionRevision < 0
                    || (releaseId == null) != (selection == null)
                    || !Objects.equals(config.mapId(), selection == null ? null : selection.mapId())
                    || (operationId == null) != (operationDigest == null)) throw new IllegalArgumentException("Invalid room snapshot");
            if (releaseId != null) PackagePaths.requireId(releaseId);
            if (operationDigest != null) PackagePaths.requireHash(operationDigest);
        }
    }
    public record WriteAttempt(Optional<Snapshot> prior, Snapshot candidate) {
        public WriteAttempt {
            Objects.requireNonNull(prior);
            Objects.requireNonNull(candidate);
            if (prior.isPresent()) {
                var previous = prior.orElseThrow();
                long selectionRevision = Objects.equals(previous.selection(), candidate.selection())
                    ? previous.selectionRevision() : Math.incrementExact(previous.selectionRevision());
                if (previous.commitId().equals(candidate.commitId())
                        || candidate.configRevision() != Math.incrementExact(previous.configRevision())
                        || candidate.selectionRevision() != selectionRevision)
                    throw new IllegalArgumentException("Invalid room snapshot transition");
            }
        }

        public WriteResult.Identity identity() {
            return new WriteResult.Identity(candidate.commitId(), prior.map(Snapshot::commitId));
        }
    }

    public sealed interface WriteResult {
        Identity identity();

        record Identity(UUID candidateCommitId, Optional<UUID> priorCommitId) {
            public Identity {
                Objects.requireNonNull(candidateCommitId);
                Objects.requireNonNull(priorCommitId);
                if (priorCommitId.filter(candidateCommitId::equals).isPresent())
                    throw new IllegalArgumentException("A write needs a new commit identity");
            }
        }

        record CandidateCommitted(Identity identity) implements WriteResult {
            public CandidateCommitted { Objects.requireNonNull(identity); }
        }

        record PriorRetained(Identity identity) implements WriteResult {
            public PriorRetained { Objects.requireNonNull(identity); }
        }

        record NotCommitted(Identity identity, IOException cause) implements WriteResult {
            public NotCommitted {
                Objects.requireNonNull(identity);
                Objects.requireNonNull(cause);
            }
        }

        record Unresolved(Identity identity, IOException cause) implements WriteResult {
            public Unresolved {
                Objects.requireNonNull(identity);
                Objects.requireNonNull(cause);
            }
        }
    }

    interface FileOperations {
        default void replace(Path staged, Path target) throws IOException {
            Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        }

        default void forceFile(Path file) throws IOException { DurableFiles.forceFile(file); }
        default void forceDirectory(Path directory) throws IOException { DurableFiles.forceDirectory(directory); }
    }

    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private final Path path;
    private final FileOperations files;

    public HostedRoomStateStore(Path path) { this(path, new FileOperations() {}); }

    HostedRoomStateStore(Path path, FileOperations files) {
        this.path = path.toAbsolutePath().normalize();
        this.files = Objects.requireNonNull(files);
    }

    public boolean exists() { return Files.exists(path); }

    public Snapshot load() throws IOException {
        var object = StrictJson.read(path, MAX_BYTES);
        if (!object.keySet().equals(java.util.Set.of("schema", "commitId", "releaseId", "selection", "config",
                "configRevision", "selectionRevision", "operationId", "operationDigest"))) throw new IOException("Invalid room snapshot fields");
        try {
            for (String field : java.util.List.of("schema", "configRevision", "selectionRevision")) StrictJson.integer(object, field);
            if (!object.get("selection").isJsonNull()) StrictJson.decode(object.getAsJsonObject("selection"), InstalledMapSelection.class);
            var config = object.getAsJsonObject("config");
            if (config == null || !config.keySet().equals(java.util.Set.of("mapId", "roster", "gameOverrides"))
                    || !config.get("roster").isJsonObject() || !config.get("gameOverrides").isJsonObject())
                throw new IOException("Incomplete room configuration");
            return Objects.requireNonNull(JSON.fromJson(object, Snapshot.class));
        } catch (RuntimeException invalid) { throw new IOException("Invalid room snapshot", invalid); }
    }

    private static final com.google.gson.Gson JSON = net.methanium.veiled.config.json.ExactIntegers
        .configure(new com.google.gson.GsonBuilder())
        .registerTypeAdapter(net.methanium.veiled.game.items.economy.ShopPricePolicy.class,
            (com.google.gson.JsonDeserializer<net.methanium.veiled.game.items.economy.ShopPricePolicy>)
                net.methanium.veiled.config.json.ShopPricePolicyJson::decode)
        .serializeNulls().create();

    public WriteResult write(WriteAttempt attempt) {
        var identity = attempt.identity();
        try {
            if (!loadIfPresent().equals(attempt.prior()))
                throw new IOException("Room snapshot differs from the accepted prior");
        } catch (IOException failure) {
            return new WriteResult.Unresolved(identity, failure);
        }

        Path temporary = null;
        boolean replacementAttempted = false;
        try {
            byte[] encoded = JSON.toJson(attempt.candidate()).getBytes(StandardCharsets.UTF_8);
            if (encoded.length > MAX_BYTES) throw new IOException("Room snapshot exceeds its size limit");

            DurableFiles.createDirectories(path.getParent());
            temporary = Files.createTempFile(path.getParent(), ".room-", ".part");
            Files.write(temporary, encoded);
            files.forceFile(temporary);
            if (attempt.prior().isPresent()) retainPrevious();

            replacementAttempted = true;
            files.replace(temporary, path);
            files.forceDirectory(path.getParent());
            return new WriteResult.CandidateCommitted(identity);
        } catch (IOException failure) {
            return replacementAttempted
                ? new WriteResult.Unresolved(identity, failure)
                : new WriteResult.NotCommitted(identity, failure);
        } finally {
            deleteStaging(temporary);
        }
    }

    private void retainPrevious() throws IOException {
        Path previous = Files.createTempFile(path.getParent(), ".room-previous-", ".part");
        try {
            Files.copy(path, previous, StandardCopyOption.REPLACE_EXISTING);
            files.forceFile(previous);
            files.replace(previous, path.resolveSibling(path.getFileName() + ".previous"));
            files.forceDirectory(path.getParent());
        } finally {
            deleteStaging(previous);
        }
    }

    private static void deleteStaging(Path staged) {
        if (staged == null) return;
        try {
            Files.deleteIfExists(staged);
        } catch (IOException failure) {
            net.methanium.veiled.Veiled.LOGGER.warn("Room snapshot staging cleanup failed", failure);
        }
    }

    public WriteResult reconcile(WriteAttempt attempt) {
        var identity = attempt.identity();
        try {
            var observed = loadIfPresent();
            boolean candidate = observed.filter(attempt.candidate()::equals).isPresent();
            if (!candidate && !observed.equals(attempt.prior()))
                throw new IOException("Room snapshot is neither accepted version");

            forceObserved(observed);
            return candidate ? new WriteResult.CandidateCommitted(identity) : new WriteResult.PriorRetained(identity);
        } catch (IOException failure) {
            return new WriteResult.Unresolved(identity, failure);
        }
    }

    public void verify(Snapshot expected) throws IOException {
        var observed = loadIfPresent();
        if (observed.filter(expected::equals).isEmpty())
            throw new IOException("Room snapshot differs from the expected version");
        forceObserved(observed);
    }

    private void forceObserved(Optional<Snapshot> observed) throws IOException {
        if (observed.isPresent()) files.forceFile(path);
        files.forceDirectory(path.getParent());
    }

    Optional<Snapshot> loadIfPresent() throws IOException {
        final BasicFileAttributes attributes;
        try {
            attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException absent) {
            return Optional.empty();
        }

        if (!attributes.isRegularFile()) throw new IOException("Room snapshot is not a regular file");
        return Optional.of(load());
    }
}
