package net.methanium.veiled.server.hosting;

import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;

import java.io.IOException;
import java.nio.file.*;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.config.validation.ConfigValidator;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.hosting.catalogue.*;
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
    public sealed interface WriteResult {
        record Committed(UUID commitId) implements WriteResult {}
        record NotCommitted(IOException cause) implements WriteResult {}
        record Uncertain(UUID commitId, IOException cause) implements WriteResult {}
    }

    private final Path path;
    public HostedRoomStateStore(Path path) { this.path = path.toAbsolutePath().normalize(); }
    public boolean exists() { return Files.exists(path); }

    public Snapshot load() throws IOException {
        var object = StrictJson.read(path, 2 * 1024 * 1024);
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

    private static final com.google.gson.Gson JSON = net.methanium.veiled.config.json.ExactIntegers.configure(new com.google.gson.GsonBuilder()).serializeNulls().create();

    public WriteResult write(Snapshot snapshot) {
        Path temporary = null;
        boolean replacementAttempted = false;
        try {
            DurableFiles.createDirectories(path.getParent());
            temporary = Files.createTempFile(path.getParent(), ".room-", ".part");
            Files.writeString(temporary, JSON.toJson(snapshot));
            DurableFiles.forceFile(temporary);
            if (Files.exists(path)) {
                // Keep the last readable state for explicit recovery, never silently adopt it.
                load();
                Path previous = Files.createTempFile(path.getParent(), ".room-previous-", ".part");
                try {
                    Files.copy(path, previous, StandardCopyOption.REPLACE_EXISTING);
                    DurableFiles.forceFile(previous);
                    Files.move(previous, path.resolveSibling(path.getFileName() + ".previous"),
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    DurableFiles.forceDirectory(path.getParent());
                } finally { Files.deleteIfExists(previous); }
            }
            replacementAttempted = true;
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            DurableFiles.forceDirectory(path.getParent());
            return new WriteResult.Committed(snapshot.commitId());
        } catch (AtomicMoveNotSupportedException unsupported) {
            return new WriteResult.NotCommitted(unsupported);
        } catch (IOException failure) {
            return replacementAttempted ? new WriteResult.Uncertain(snapshot.commitId(), failure) : new WriteResult.NotCommitted(failure);
        } finally {
            if (temporary != null) try { Files.deleteIfExists(temporary); }
            catch (IOException failure) { net.methanium.veiled.Veiled.LOGGER.warn("Room snapshot staging cleanup failed", failure); }
        }
    }

    public WriteResult reconcile(Snapshot expected) {
        try {
            if (!load().equals(expected)) throw new IOException("Room snapshot reconciliation identity mismatch");
            DurableFiles.forceFile(path);
            DurableFiles.forceDirectory(path.getParent());
            return new WriteResult.Committed(expected.commitId());
        } catch (IOException failure) { return new WriteResult.Uncertain(expected.commitId(), failure); }
    }
}
