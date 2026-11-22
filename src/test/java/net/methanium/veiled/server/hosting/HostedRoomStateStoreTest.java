package net.methanium.veiled.server.hosting;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.config.model.WaitingRosterConfig;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.server.hosting.HostedRoomStateStore.Snapshot;
import net.methanium.veiled.server.hosting.HostedRoomStateStore.WriteAttempt;
import net.methanium.veiled.server.hosting.HostedRoomStateStore.WriteResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class HostedRoomStateStoreTest {
    @TempDir Path temporary;
    private final Snapshot prior = snapshot("a", 1);
    private final Snapshot candidate = snapshot("b", 2);

    @Test void settingsAndExactReleaseCommitTogetherAndPreviousSnapshotIsRetained() throws Exception {
        var path = temporary.resolve("room.json");
        var store = new HostedRoomStateStore(path);
        var initial = new WriteAttempt(Optional.empty(), prior);
        var attempt = new WriteAttempt(Optional.of(prior), candidate);

        assertEquals(new WriteResult.CandidateCommitted(initial.identity()), store.write(initial));
        assertEquals(new WriteResult.CandidateCommitted(attempt.identity()), store.write(attempt));
        assertEquals(candidate, store.load());
        assertEquals(prior, new HostedRoomStateStore(path.resolveSibling("room.json.previous")).load());
        assertEquals(new WriteResult.CandidateCommitted(attempt.identity()), store.reconcile(attempt));
        assertInstanceOf(WriteResult.Unresolved.class, store.reconcile(initial));
    }

    @Test void atomicReplacementFailureRetainsTheExactPrior() throws Exception {
        assertReplacementFailure(new IOException("move failed"));
    }

    @Test void unsupportedAtomicReplacementRetainsTheExactPrior() throws Exception {
        assertReplacementFailure(new AtomicMoveNotSupportedException("staged", "room.json", "fixture"));
    }

    private void assertReplacementFailure(IOException moveFailure) throws Exception {
        var path = temporary.resolve("room.json");
        var store = new HostedRoomStateStore(path, denyMainReplacement(path, moveFailure));
        var attempt = new WriteAttempt(Optional.of(prior), candidate);
        seed(path, prior);

        assertPriorRetained(store, attempt);
        assertSame(moveFailure, assertThrows(IOException.class, () -> HostedBootstrapResolver.commit(store, attempt)).getCause());
        assertEquals(prior, store.load());
    }

    @Test void replacedMainRemainsUnresolvedUntilBothBarriersSucceed() throws Exception {
        var path = temporary.resolve("room.json");
        var attempt = new WriteAttempt(Optional.of(prior), candidate);
        seed(path, prior);

        class FailingBarriers implements HostedRoomStateStore.FileOperations {
            boolean replaced;
            boolean failFile;
            boolean failDirectory = true;

            @Override public void replace(Path staged, Path target) throws IOException {
                HostedRoomStateStore.FileOperations.super.replace(staged, target);
                replaced |= target.equals(path);
            }

            @Override public void forceDirectory(Path directory) throws IOException {
                if (replaced && failDirectory) throw new IOException("directory barrier failed");
                HostedRoomStateStore.FileOperations.super.forceDirectory(directory);
            }

            @Override public void forceFile(Path file) throws IOException {
                if (file.equals(path) && failFile) throw new IOException("file barrier failed");
                HostedRoomStateStore.FileOperations.super.forceFile(file);
            }
        }
        var barriers = new FailingBarriers();
        var store = new HostedRoomStateStore(path, barriers);

        assertEquals(new WriteResult.PriorRetained(attempt.identity()), store.reconcile(attempt));
        barriers.failFile = true;
        assertInstanceOf(WriteResult.Unresolved.class, store.reconcile(attempt));
        assertInstanceOf(WriteResult.Unresolved.class, store.write(attempt));
        assertEquals(candidate, store.load());
        assertInstanceOf(WriteResult.Unresolved.class, store.reconcile(attempt));
        barriers.failFile = false;
        assertInstanceOf(WriteResult.Unresolved.class, store.reconcile(attempt));
        barriers.failDirectory = false;
        assertEquals(new WriteResult.CandidateCommitted(attempt.identity()), store.reconcile(attempt));
    }

    @Test void foreignCorruptMissingAndNonRegularMainAreNeverReplacedOrRecoveredFromBackup() throws Exception {
        var path = temporary.resolve("room.json");
        var backup = path.resolveSibling("room.json.previous");
        var store = new HostedRoomStateStore(path);
        var attempt = new WriteAttempt(Optional.of(prior), candidate);
        seed(backup, prior);
        seed(path, snapshot("c", 1));

        var foreign = Files.readString(path);
        assertUnresolved(store, attempt);
        assertEquals(foreign, Files.readString(path));
        Files.writeString(path, "{broken");
        assertUnresolved(store, attempt);
        assertEquals("{broken", Files.readString(path));
        Files.delete(path);
        assertUnresolved(store, attempt);
        assertFalse(Files.exists(path));
        Files.createDirectory(path);
        assertUnresolved(store, attempt);
        assertTrue(Files.isDirectory(path));
        assertEquals(prior, new HostedRoomStateStore(backup).load());
    }

    @Test void aSharedCommitIdDoesNotAcceptModifiedConfigurationOrOperation() throws Exception {
        var path = temporary.resolve("room.json");
        var store = new HostedRoomStateStore(path);
        var attempt = new WriteAttempt(Optional.of(prior), candidate);
        var changedRoster = new WaitingRosterConfig(prior.config().roster().configuration(), "different", false);
        seed(path, new Snapshot(1, prior.commitId(), prior.releaseId(), prior.selection(), prior.config().withRoster(changedRoster),
            prior.configRevision(), prior.selectionRevision(), prior.operationId(), prior.operationDigest()));
        assertUnresolved(store, attempt);

        Files.delete(path);
        seed(path, new Snapshot(1, candidate.commitId(), candidate.releaseId(), candidate.selection(), candidate.config(),
            candidate.configRevision(), candidate.selectionRevision(), candidate.operationId(), "c".repeat(64)));
        assertUnresolved(store, attempt);
    }

    @Test void absentPriorRequiresDirectoryDurabilityAndBootstrapCannotAdoptIt() throws Exception {
        var path = temporary.resolve("room.json");
        var store = new HostedRoomStateStore(path, denyMainReplacement(path, new IOException("move failed")));
        var attempt = new WriteAttempt(Optional.empty(), candidate);

        assertEquals(Optional.empty(), attempt.identity().priorCommitId());
        assertPriorRetained(store, attempt);
        assertThrows(IOException.class, () -> HostedBootstrapResolver.commit(store, attempt));
        assertFalse(Files.exists(path));

        var unavailableDirectory = new HostedRoomStateStore(path, new HostedRoomStateStore.FileOperations() {
            @Override public void forceDirectory(Path directory) throws IOException { throw new IOException("directory barrier failed"); }
        });
        assertInstanceOf(WriteResult.Unresolved.class, unavailableDirectory.reconcile(attempt));
    }

    @Test void inconsistentMapIdsAndRoomRevisionsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new Snapshot(1, UUID.randomUUID(), "release", prior.selection(),
            prior.config().withMapId("other"), 0, 0, null, null));
        assertThrows(IllegalArgumentException.class, () -> new WriteAttempt(Optional.of(prior), prior));
        assertThrows(IllegalArgumentException.class, () -> new WriteAttempt(Optional.of(candidate), prior));
        var exhausted = new Snapshot(1, prior.commitId(), prior.releaseId(), prior.selection(), prior.config(),
            Long.MAX_VALUE, prior.selectionRevision(), null, null);
        assertThrows(ArithmeticException.class, () -> new WriteAttempt(Optional.of(exhausted), candidate));
    }

    private static void assertPriorRetained(HostedRoomStateStore store, WriteAttempt attempt) {
        assertInstanceOf(WriteResult.Unresolved.class, store.write(attempt));
        assertEquals(new WriteResult.PriorRetained(attempt.identity()), store.reconcile(attempt));
    }

    private static void assertUnresolved(HostedRoomStateStore store, WriteAttempt attempt) {
        assertInstanceOf(WriteResult.Unresolved.class, store.write(attempt));
        assertInstanceOf(WriteResult.Unresolved.class, store.reconcile(attempt));
    }

    private static HostedRoomStateStore.FileOperations denyMainReplacement(Path path, IOException failure) {
        return new HostedRoomStateStore.FileOperations() {
            @Override public void replace(Path staged, Path target) throws IOException {
                if (target.equals(path)) throw failure;
                HostedRoomStateStore.FileOperations.super.replace(staged, target);
            }
        };
    }

    private static void seed(Path path, Snapshot snapshot) {
        var attempt = new WriteAttempt(Optional.empty(), snapshot);
        assertEquals(new WriteResult.CandidateCommitted(attempt.identity()), new HostedRoomStateStore(path).write(attempt));
    }

    private static Snapshot snapshot(String digest, long revision) {
        var identity = new InstalledMapSelection(digest.repeat(64), "map", revision, "map", revision);
        return new Snapshot(1, UUID.randomUUID(), "release_" + revision, identity,
            new WaitingConfig("map", WaitingRosterConfig.empty(), GameConfigOverrides.none()), revision, revision, UUID.randomUUID(), digest.repeat(64));
    }
}
