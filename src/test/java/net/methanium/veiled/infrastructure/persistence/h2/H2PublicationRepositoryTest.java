package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.publication.PublicationRepository.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.PathSourceRepository;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class H2PublicationRepositoryTest {
    private static final UUID MAP = id(1);
    private static final UUID ACTOR = id(2);
    private static final Compatibility COMPATIBILITY = new Compatibility(1, "test-compiler", digest("inputs"), "test-validator");

    @TempDir Path directory;

    @Test
    void migrationPreservesLegacyReceiptAndEnablesRuntimePreparation() throws Exception {
        var storage = Files.createDirectory(directory.resolve("source"));
        var predecessor = Files.createDirectory(storage.resolve("database"));
        var bytes = Files.writeString(directory.resolve("artifact.bin"), "publication product");
        Intent legacy;
        try (var db = H2SourceDatabase.create(predecessor, 1, 2)) {
            var repo = db.publications();
            var source = db.repository().createMap(MAP);
            assertFalse(repo.supports(ArtifactKind.RUNTIME_PREP));
            legacy = new Intent(id(10), ACTOR, source, digest("world"), Optional.empty(), Policy.CURRENT_DRAFT,
                Map.of(ArtifactKind.ACOUSTIC, COMPATIBILITY));
            repo.begin(legacy);
            install(repo, legacy, ArtifactKind.ACOUSTIC, bytes);
            assertEquals(State.COMMITTED, confirmed(repo.publish(legacy)).state());
        }

        var selection = SourceSchemaMigration.activate(storage, id(20));
        var selectedDatabase = storage.resolve("generations").resolve(selection.generation()).resolve("database");
        try (var db = H2SourceDatabase.open(selectedDatabase, 1)) {
            var repo = db.publications();
            assertTrue(repo.supports(ArtifactKind.RUNTIME_PREP));
            assertEquals(legacy, repo.head(MAP).orElseThrow().manifest().intent());
            var intent = new Intent(id(11), ACTOR, legacy.source(), digest("world"), Optional.of(legacy.id()),
                Policy.CURRENT_DRAFT, Map.of(ArtifactKind.RUNTIME_PREP, COMPATIBILITY));
            repo.begin(intent);
            install(repo, intent, ArtifactKind.RUNTIME_PREP, bytes);
            assertEquals(State.COMMITTED, confirmed(repo.publish(intent)).state());
            var published = repo.head(MAP).orElseThrow().manifest();
            assertEquals(Map.of(ArtifactKind.RUNTIME_PREP, receipt(Files.readString(bytes), intent, ArtifactKind.RUNTIME_PREP)),
                published.artifacts());
        }
    }

    @Test
    void requiresEveryExactReceiptAndRejectsIdentityReuseOrStaleHead() throws Exception {
        try (var db = H2SourceDatabase.create(databasePath(), 3)) {
            var repo = db.publications();
            var source = db.repository().createMap(MAP);
            var older = intent(10, source, null, Policy.CURRENT_DRAFT);
            var contender = intent(11, source, null, Policy.CURRENT_DRAFT);
            assertEquals(State.PENDING, repo.begin(older).state());
            assertEquals(State.PENDING, repo.begin(contender).state());
            assertThrows(SQLException.class, () -> repo.begin(new Intent(older.id(), id(3), source, older.worldSnapshot(),
                older.expectedHead(), older.policy(), older.required())));

            var path = Files.writeString(directory.resolve("acoustic.bin"), "acoustic bytes");
            install(repo, older, ArtifactKind.ACOUSTIC, path);
            assertEquals(State.PENDING, confirmed(repo.publish(older)).state());
            assertTrue(repo.head(MAP).isEmpty());
            assertThrows(IOException.class, () -> repo.install(older, ArtifactKind.NAVIGATION, path, file ->
                validated("stale bytes")));
            assertThrows(IOException.class, () -> repo.install(older, ArtifactKind.NAVIGATION, path, file ->
                new ValidatedArtifact(blob("acoustic bytes"), new Compatibility(2, "test-compiler", digest("inputs"), "test-validator"),
                    digest("validated"))));

            var navigation = Files.writeString(directory.resolve("navigation.bin"), "navigation bytes");
            install(repo, older, ArtifactKind.NAVIGATION, navigation);
            assertEquals(State.COMMITTED, confirmed(repo.publish(older)).state());
            assertEquals(repo.outcome(older).orElseThrow(), confirmed(repo.publish(older)));
            assertEquals(older, repo.head(MAP).orElseThrow().manifest().intent());
            assertEquals(State.HEAD_CONFLICT, confirmed(repo.publish(contender)).state());
            assertEquals(Optional.of(older.id()), repo.outcome(contender).orElseThrow().observedHead());
        }
    }

    @Test
    void commitsReadyRequiredArtifactsWhenOptionalNavigationIsAbsent() throws Exception {
        try (var db = H2SourceDatabase.create(databasePath(), 2)) {
            var source = db.repository().createMap(MAP);
            var intent = new Intent(id(10), ACTOR, source, digest("world"), Optional.empty(), Policy.CURRENT_DRAFT,
                Map.of(ArtifactKind.ACOUSTIC, COMPATIBILITY), Map.of(ArtifactKind.NAVIGATION, COMPATIBILITY));
            var repo = db.publications();
            repo.begin(intent);
            install(repo, intent, ArtifactKind.ACOUSTIC, Files.writeString(directory.resolve("acoustic.bin"), "release"));
            assertEquals(State.COMMITTED, confirmed(repo.publish(intent)).state());
            assertEquals(intent.required().keySet(), repo.head(MAP).orElseThrow().manifest().artifacts().keySet());
        }
    }

    @Test
    void retainsCapturedSourceAndRequiresExplicitHistoricalPolicy() throws Exception {
        try (var db = H2SourceDatabase.create(databasePath(), 3)) {
            var source = db.repository().createMap(MAP);
            var current = intent(10, source, null, Policy.CURRENT_DRAFT);
            var historical = intent(11, source, null, Policy.HISTORICAL);
            var repo = db.publications();
            repo.begin(current);
            repo.begin(historical);
            var edit = edit(source);
            var next = ((PathSourceRepository.Confirmed) db.repository().edit(edit, 1)).outcome().committed().orElseThrow();
            assertFalse(db.repository().retire(source));

            assertEquals(State.SOURCE_CONFLICT, confirmed(repo.publish(current)).state());
            assertEquals(next, repo.outcome(current).orElseThrow().observedDraft());
            assertFalse(db.repository().retire(source));

            var encoded = Files.writeString(directory.resolve("historical.bin"), "historical");
            install(repo, historical, ArtifactKind.ACOUSTIC, encoded);
            install(repo, historical, ArtifactKind.NAVIGATION, encoded);
            assertEquals(State.COMMITTED, confirmed(repo.publish(historical)).state());
            assertFalse(db.repository().retire(source));
            assertEquals(source, repo.head(MAP).orElseThrow().manifest().intent().source());

            var artifact = repo.head(MAP).orElseThrow().manifest().artifacts().get(ArtifactKind.ACOUSTIC).blob();
            for (int root = 20; root < 25; root++) repo.storeRetained(H2PublicationRepository.RootKind.EXPORT, id(root), artifact, encoded);
            var photograph = repo.photographs().publish(id(30), id(31), ACTOR, 1, 1, new byte[]{1, 2, 3});
            var unrooted = blob("unused object");
            repo.storeRetained(H2PublicationRepository.RootKind.EXPORT, id(32), unrooted,
                Files.writeString(directory.resolve("unused.bin"), "unused object"));
            repo.release(H2PublicationRepository.RootKind.EXPORT, id(32), unrooted.digest());

            try (var pinned = db.repository().pin(source); var lease = repo.leasePublication(historical.id());
                    var stream = lease.open(ArtifactKind.ACOUSTIC)) {
                var observed = new java.util.ArrayList<SourceRetentionService.Observation>();
                for (int page = 0; page < 8; page++) {
                    var report = db.retention().observe();
                    assertFalse(report.deferred(), report.detail());
                    observed.addAll(report.observations());
                    if (report.sweepCompleted()) break;
                }
                assertTrue(observed.stream().anyMatch(row -> row.identity().equals(historical.id().toString())
                    && row.blockedReasons().contains("active_publication_lease")));
                assertTrue(observed.stream().anyMatch(row -> row.blockedReasons().contains("active_source_reader")
                    && row.blockedReasons().contains("source_root:PUBLICATION/" + historical.id())));
                var retained = observed.stream().filter(row -> row.identity().equals(artifact.digest().hex())).findFirst().orElseThrow();
                assertTrue(retained.blockedReasons().containsAll(Set.of("active_blob_pin", "durable_blob_reference",
                    "publication_artifact_owner:" + historical.id() + "/ACOUSTIC",
                    "publication_artifact_owner:" + historical.id() + "/NAVIGATION",
                    "blob_root:EXPORT/" + id(20), "additional_blob_roots", "retention_policy_unselected")));
                assertFalse(retained.blockedReasons().contains("blob_root:EXPORT/" + id(24)));
                assertNull(retained.estimatedReclaimableBytes());
                assertTrue(observed.stream().anyMatch(row -> row.identity().equals(photograph.digest().hex())
                    && row.blockedReasons().contains("photograph_owner:" + id(30) + "/" + id(31))));
                var candidate = observed.stream().filter(row -> row.identity().equals(unrooted.digest().hex())).findFirst().orElseThrow();
                assertTrue(candidate.historicalCandidate());
                assertEquals("unreferenced_live_blob", candidate.candidateReason());
                assertEquals(unrooted.byteLength(), candidate.estimatedReclaimableBytes());
                assertTrue(candidate.blockedReasons().contains("retention_policy_unselected"));
                assertEquals('h', stream.read());
            }
        }
    }

    @Test
    void reopeningAndCancellingOnePendingPublicationPreservesAnotherPublicationsBlob() throws Exception {
        var path = databasePath();
        var payload = Files.writeString(directory.resolve("shared.bin"), "shared bytes");
        Intent cancelled;
        Intent retained;
        try (var db = H2SourceDatabase.create(path, 2)) {
            var source = db.repository().createMap(MAP);
            cancelled = intent(10, source, null, Policy.HISTORICAL);
            retained = intent(11, source, null, Policy.HISTORICAL);
            db.publications().begin(cancelled);
            db.publications().begin(retained);
            install(db.publications(), cancelled, ArtifactKind.ACOUSTIC, payload);
            install(db.publications(), retained, ArtifactKind.ACOUSTIC, payload);
            var edit = assertInstanceOf(PathSourceRepository.Confirmed.class, db.repository().edit(edit(source), 1));
            assertNotEquals(source, edit.outcome().committed().orElseThrow());
        }

        try (var db = H2SourceDatabase.open(path, 2)) {
            var repo = db.publications();
            assertFalse(db.repository().retire(cancelled.source()));
            assertEquals(State.CANCELLED, repo.cancel(cancelled).state());
            assertFalse(db.repository().retire(retained.source()));
            assertFalse(repo.collect(blob("shared bytes").digest()));
            install(repo, retained, ArtifactKind.NAVIGATION, payload);
            assertEquals(State.COMMITTED, confirmed(repo.publish(retained)).state());
            try (var lease = repo.leasePublication(retained.id()); var stream = lease.open(ArtifactKind.ACOUSTIC)) {
                assertEquals('s', stream.read());
            }
        }
    }

    @Test
    void settlesLostAcknowledgementAndPreservesAcknowledgedOutcomeAfterCloseFailure() throws Exception {
        Path path = databasePath();
        Intent lost;
        try (var db = H2SourceDatabase.create(path, 2)) {
            var source = db.repository().createMap(MAP);
            lost = intent(10, source, null, Policy.CURRENT_DRAFT);
            prepare(db.publications(), lost, Files.writeString(directory.resolve("first.bin"), "first"));
            var uncertain = assertInstanceOf(Uncertain.class, publishWithFailure(db, lost, "commit"));
            assertEquals(lost.id(), uncertain.operationId());
        }

        try (var db = H2SourceDatabase.open(path, 2)) {
            var repo = db.publications();
            assertEquals(State.COMMITTED, repo.outcome(lost).orElseThrow().state());
            assertEquals(lost, repo.head(MAP).orElseThrow().manifest().intent());

            var later = intent(11, lost.source(), lost.id(), Policy.CURRENT_DRAFT);
            prepare(repo, later, Files.writeString(directory.resolve("second.bin"), "second"));
            var confirmed = assertInstanceOf(Confirmed.class, publishWithFailure(db, later, "close"));
            assertTrue(confirmed.cleanupFailure().isPresent());
            assertEquals(State.COMMITTED, confirmed.outcome().state());
            assertEquals(confirmed.outcome(), repo.outcome(later).orElseThrow());
            assertEquals(later, repo.head(MAP).orElseThrow().manifest().intent());
            assertEquals(lost, repo.manifest(lost.id()).orElseThrow().manifest().intent());
        }
    }

    @Test
    void cancelledRuntimeReaderKeepsItsLeaseThroughWorkerCompletion() throws Exception {
        try (var db = H2SourceDatabase.create(databasePath(), 2); var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var repo = db.publications();
            var blob = blob("retained bytes");
            var path = Files.writeString(directory.resolve("content.bin"), "retained bytes");
            var kind = H2PublicationRepository.RootKind.PACKAGE;
            repo.storeRetained(kind, id(20), blob, path);
            repo.storeRetained(H2PublicationRepository.RootKind.EXPORT, id(21), blob, path);
            var opened = new CountDownLatch(1);
            var finish = new CountDownLatch(1);
            var workerExited = new CountDownLatch(1);
            var reader = workers.submit(() -> {
                try (var stream = repo.open(blob)) {
                    opened.countDown();
                    if (!finish.await(10, TimeUnit.SECONDS)) throw new AssertionError("Reader was not released");
                    return stream.read();
                } finally {
                    workerExited.countDown();
                }
            });
            try {
                assertTrue(opened.await(10, TimeUnit.SECONDS));
                assertTrue(reader.cancel(false));
                repo.release(kind, id(20), blob.digest());
                repo.release(H2PublicationRepository.RootKind.EXPORT, id(21), blob.digest());
                assertFalse(repo.collect(blob.digest()));
            } finally {
                finish.countDown();
            }
            assertTrue(workerExited.await(10, TimeUnit.SECONDS));
            assertEquals(1, repo.collect(Optional.empty(), 1).collected());
            assertThrows(IOException.class, () -> repo.open(blob));
            repo.storeRetained(kind, id(20), blob, path);
            try (var stream = repo.open(blob)) {
                assertEquals("retained bytes", new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            }
        }
    }

    @Test
    void backupRestoresSourceReceiptsPublishedAndPendingBlobsAndRejectsCorruption() throws Exception {
        var path = databasePath();
        var backup = Files.createDirectory(directory.resolve("backup"));
        var restored = Files.createDirectory(directory.resolve("restore"));
        Intent intent;
        Intent pending;
        PathSourceRepository.Edit edit;
        var encoded = Files.writeString(directory.resolve("bytes.bin"), "release bytes");
        var pendingEncoded = Files.writeString(directory.resolve("pending.bin"), "pending bytes");
        var exportEncoded = Files.writeString(directory.resolve("export.bin"), "export bytes");
        try (var db = H2SourceDatabase.create(path, 2)) {
            var source = db.repository().createMap(MAP);
            edit = edit(source);
            var revision = ((PathSourceRepository.Confirmed) db.repository().edit(edit, 1)).outcome().committed().orElseThrow();
            intent = intent(10, revision, null, Policy.CURRENT_DRAFT);
            pending = intent(11, revision, intent.id(), Policy.CURRENT_DRAFT);
            var repo = db.publications();
            prepare(repo, intent, encoded);
            assertEquals(State.COMMITTED, confirmed(repo.publish(intent)).state());
            repo.begin(pending);
            install(repo, pending, ArtifactKind.ACOUSTIC, pendingEncoded);
            repo.storeRetained(H2PublicationRepository.RootKind.EXPORT, id(29), blob("export bytes"), exportEncoded);
            repo.backup(backup);
        }

        H2PublicationRepository.restore(backup, restored);
        try (var db = H2SourceDatabase.open(restored, 2)) {
            assertEquals(intent.source(), db.repository().outcome(edit).orElseThrow().committed().orElseThrow());
            try (var view = db.repository().pin(intent.source())) {
                assertTrue(view.point(id(30)).isPresent());
            }
            assertEquals(intent, db.publications().head(MAP).orElseThrow().manifest().intent());
            assertEquals(State.PENDING, db.publications().outcome(pending).orElseThrow().state());
            try (var stream = db.publications().open(blob("export bytes"))) {
                assertEquals('e', stream.read());
            }
            install(db.publications(), pending, ArtifactKind.NAVIGATION, encoded);
            assertEquals(State.COMMITTED, confirmed(db.publications().publish(pending)).state());
        }

        var stored = new PublicationFiles(backup.resolve("publication-blobs")).path(blob("release bytes").digest());
        Files.writeString(stored, "damaged bytes");
        var bad = Files.createDirectory(directory.resolve("bad-restore"));
        assertThrows(IOException.class, () -> H2PublicationRepository.restore(backup, bad));
        assertThrows(IOException.class, () -> H2SourceDatabase.open(bad, 2));
    }

    @Test
    void backupBarrierDrainsAdmittedWorkAndRejectsNewTransactionsUntilSnapshotFinishes() throws Exception {
        try (var db = H2SourceDatabase.create(databasePath(), 2); var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var admitted = db.acquire(false);
            var entered = new CountDownLatch(1);
            var finish = new CountDownLatch(1);
            var backup = workers.submit(() -> db.backupBarrier(connection -> {
                entered.countDown();
                try {
                    if (!finish.await(10, TimeUnit.SECONDS)) throw new AssertionError("Snapshot was not released");
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(failure);
                }
                return true;
            }));

            try {
                try (admitted) {
                    assertFalse(entered.await(100, TimeUnit.MILLISECONDS));
                } finally {
                    db.release(false);
                }
                assertTrue(entered.await(10, TimeUnit.SECONDS));
                assertThrows(SQLException.class, () -> db.read(connection -> true));
            } finally {
                finish.countDown();
            }
            assertTrue(backup.get(10, TimeUnit.SECONDS));
            boolean admittedAgain = db.read(connection -> true);
            assertTrue(admittedAgain);
        }
    }

    @Test
    void backupWaitsForRegisteredPublicationArtifactToBeInstalled() throws Exception {
        backupWaitsForInstall(false);
    }

    @Test
    void backupWaitsForRegisteredRetainedBlobToBeInstalled() throws Exception {
        backupWaitsForInstall(true);
    }

    private void backupWaitsForInstall(boolean retained) throws Exception {
        var path = databasePath();
        var backup = Files.createDirectory(directory.resolve("concurrent-backup"));
        var restored = Files.createDirectory(directory.resolve("restore"));
        var encoded = Files.writeString(directory.resolve("encoded.bin"), "new blob");
        var prior = Files.writeString(directory.resolve("prior.bin"), "reader blob");
        var blob = blob("new blob");
        var readerBlob = blob("reader blob");
        var entered = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        var files = new PublicationFiles(path.resolve("publication-blobs")) {
            @Override void install(Path staged, Blob installed) throws IOException {
                if (installed.equals(blob)) {
                    entered.countDown();
                    try {
                        if (!finish.await(10, TimeUnit.SECONDS)) throw new AssertionError("Install was not released");
                    } catch (InterruptedException failure) {
                        Thread.currentThread().interrupt();
                        var interrupted = new InterruptedIOException("Interrupted while waiting to install the test blob");
                        interrupted.initCause(failure);
                        throw interrupted;
                    }
                }
                super.install(staged, installed);
            }
        };
        try (var db = H2SourceDatabase.create(path, 2); var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var repo = new H2PublicationRepository(db, files);
            var intent = intent(10, db.repository().createMap(MAP), null, Policy.CURRENT_DRAFT);
            repo.begin(intent);
            repo.storeRetained(H2PublicationRepository.RootKind.EXPORT, id(20), readerBlob, prior);
            try (var reader = repo.open(readerBlob)) {
                var installing = workers.submit(() -> {
                    if (retained) repo.storeRetained(H2PublicationRepository.RootKind.EXPORT, id(21), blob, encoded);
                    else install(repo, intent, ArtifactKind.ACOUSTIC, encoded);
                    return null;
                });
                try {
                    assertTrue(entered.await(10, TimeUnit.SECONDS));
                    assertTrue(db.read(PublicationBlobReferences::reachable).contains(blob));
                    assertFalse(Files.exists(files.path(blob.digest())));
                    var copying = workers.submit(() -> {
                        repo.backup(backup);
                        return null;
                    });
                    awaitBackupBarrier(db);
                    assertThrows(TimeoutException.class, () -> copying.get(200, TimeUnit.MILLISECONDS));
                    assertFalse(Files.exists(backup.resolve("database.zip")));
                    finish.countDown();
                    installing.get(10, TimeUnit.SECONDS);
                    copying.get(10, TimeUnit.SECONDS);
                    assertEquals('r', reader.read());
                } finally {
                    finish.countDown();
                }
            }
        }
        H2PublicationRepository.restore(backup, restored);
        try (var db = H2SourceDatabase.open(restored, 2); var stream = db.publications().open(blob)) {
            assertEquals("new blob", new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    private static void awaitBackupBarrier(H2SourceDatabase db) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            try {
                db.read(connection -> true);
            } catch (SQLException failure) {
                assertEquals("Source database is preparing a backup", failure.getMessage());
                return;
            }
            Thread.sleep(10);
        }
        fail("Backup did not close database admission");
    }

    @Test
    void reportsDamagedCommittedHeadWithoutReplacingIt() throws Exception {
        var path = databasePath();
        var bytes = Files.writeString(directory.resolve("encoded.bin"), "acoustic bytes");
        try (var db = H2SourceDatabase.create(path, 2)) {
            var intent = intent(10, db.repository().createMap(MAP), null, Policy.CURRENT_DRAFT);
            var repo = db.publications();
            prepare(repo, intent, bytes);
            assertEquals(State.COMMITTED, confirmed(repo.publish(intent)).state());
            var blob = blob("acoustic bytes");
            var stored = new PublicationFiles(path.resolve("publication-blobs")).path(blob.digest());
            Files.writeString(stored, "incorrect byte");
            assertEquals(intent, repo.committedManifest(intent.id()).orElseThrow().intent());
            assertEquals(Optional.of(intent.id()), repo.retainedHeadId(MAP));
            assertNull(db.read(connection -> Jdbc.one(connection,
                "SELECT unavailable_reason FROM publication_manifest WHERE publication_id = ?", row -> row.getString(1), intent.id())));
            var head = repo.head(MAP).orElseThrow();
            assertEquals(intent, head.manifest().intent());
            assertTrue(head.unavailableReason().isPresent());
            assertThrows(IOException.class, () -> repo.open(blob));
            assertFalse(repo.collect(blob.digest()));
        }
    }

    private static Attempt publishWithFailure(H2SourceDatabase db, Intent intent, String failAfter) throws SQLException {
        var connection = db.acquire(true);
        try {
            var receipts = db.read(tx -> PublicationRows.artifacts(tx, intent));
            return H2PublicationRepository.commit(H2PathSourceRepositoryTest.failAfter(connection, failAfter), intent, receipts);
        } finally {
            db.release(true);
        }
    }

    private Path databasePath() throws IOException {
        return Files.createDirectory(directory.resolve("db"));
    }

    static void prepare(H2PublicationRepository repo, Intent intent, Path encoded) throws Exception {
        repo.begin(intent);
        install(repo, intent, ArtifactKind.ACOUSTIC, encoded);
        install(repo, intent, ArtifactKind.NAVIGATION, encoded);
    }

    static void install(H2PublicationRepository repo, Intent intent, ArtifactKind kind, Path encoded) throws Exception {
        repo.install(intent, kind, encoded, persisted -> validated(Files.readString(persisted)));
    }

    static Intent intent(int operation, Revision source, UUID head, Policy policy) {
        return new Intent(id(operation), ACTOR, source, digest("world"), Optional.ofNullable(head), policy,
            Map.of(ArtifactKind.ACOUSTIC, COMPATIBILITY, ArtifactKind.NAVIGATION, COMPATIBILITY));
    }

    static Receipt receipt(String value, Intent intent, ArtifactKind kind) {
        return PublicationReceiptBinding.receipt(intent, kind, validated(value));
    }

    private static ValidatedArtifact validated(String value) {
        return new ValidatedArtifact(blob(value), COMPATIBILITY, digest("validated"));
    }

    static Blob blob(String value) {
        return new Blob(digest(value), value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length, "application/test");
    }

    private static Digest digest(String value) {
        return new Digest(PackageHashes.sha256(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    private static PathSourceRepository.Edit edit(Revision source) {
        var point = new PathSourceRepository.Point(new PathPoint(id(30), 3, 4, 5));
        return new PathSourceRepository.Edit(source, id(31), ACTOR, java.util.List.of(new PathSourceRepository.Put(point)));
    }

    static UUID id(int value) {
        return new UUID(0, value);
    }

    static Outcome confirmed(Attempt attempt) {
        return assertInstanceOf(Confirmed.class, attempt).outcome();
    }
}
