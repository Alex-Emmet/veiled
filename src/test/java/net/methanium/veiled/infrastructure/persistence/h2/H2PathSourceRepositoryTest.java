package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.persistence.PathSourceRepository.*;
import static net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind.OPTICAL;
import static net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind.RUNTIME_PREP;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class H2PathSourceRepositoryTest {
    private static final UUID MAP = id(1);
    private static final UUID ACTOR = id(2);
    private static final PathPoint FIRST = new PathPoint(id(10), -0.25, 0, 0);
    private static final PathPoint SECOND = new PathPoint(id(11), 3, 0, 0);
    private static final PathLink ROAD = new PathLink(id(12), FIRST.id(), SECOND.id(), PathLink.Direction.FORWARD);
    private static final PositionRegion MEETING = new PositionRegion(new PositionTarget(new PositionAnchor(-0.0, 0, 17, -0.0f, 0), 7, 2));
    private static final Destination DESTINATION = new Destination(id(20), DestinationKind.MEETING, MEETING);
    private static final Approach APPROACH = new Approach(id(21), DESTINATION.id(), FIRST.id());
    private static final Policy POLICY = new Policy(DESTINATION.id(), Configuration.EXPLICIT);
    private static final Allowance ONE = new Allowance(1, 256, 2);
    private static final Allowance PAGE = new Allowance(20, 8_192, 40);

    @TempDir Path directory;

    @Test
    void migratesRegisteredPredecessorWithHistoryAndReceipts() throws Exception {
        Path predecessor = Files.createDirectory(directory.resolve("database"));
        Edit edit;
        Revision revision;
        try (var db = H2SourceDatabase.create(predecessor, 2, 1)) {
            var repo = db.repository();
            var original = repo.createMap(MAP);
            edit = initial(original);
            revision = apply(repo, edit);
            repo.retain(revision, H2PathSourceRepository.RetentionKind.UNDO, ACTOR);
            apply(repo, edit(revision, 40, new Put(new Point(new PathPoint(FIRST.id(), 40, 0, 0)))));
        }

        var operation = id(90);
        var selected = SourceSchemaMigration.activate(directory, operation, 2);
        assertEquals(selected, SourceSchemaMigration.activate(directory, operation));
        PathSourceStorage.open(directory, 2, 1).close().get(10, TimeUnit.SECONDS);
        try (var old = H2SourceDatabase.open(predecessor, 1);
                var successor = H2SourceDatabase.open(directory.resolve("generations").resolve(selected.generation()).resolve("database"), 1);
                var history = successor.repository().pin(revision)) {
            assertEquals(1, old.sourceSchemaVersion());
            assertEquals(2, successor.sourceSchemaVersion());
            assertTrue(history.routingSettings().isEmpty());
            assertEquals(FIRST, history.point(FIRST.id()).orElseThrow());
            assertEquals(revision, successor.repository().outcome(edit).orElseThrow().committed().orElseThrow());
            assertFalse(successor.repository().retire(revision));
        }

        var selector = directory.resolve("selected.json");
        var authoredSelection = Files.readString(selector);
        var runtimeOperation = id(91);
        var migrated = SourceSchemaMigration.activate(directory, runtimeOperation, 3);
        // Recreate the state after the target was forced and before the selector was replaced.
        Files.writeString(selector, authoredSelection);
        assertEquals(migrated, SourceSchemaMigration.activate(directory, runtimeOperation));
        assertEquals(migrated, SourceSchemaMigration.activate(directory, runtimeOperation));
        var storage = PathSourceStorage.open(directory, 2, 1);
        try {
            assertTrue(storage.publications().supports(RUNTIME_PREP));
        } finally {
            storage.close().get(10, TimeUnit.SECONDS);
        }

        var aged = SourceSchemaMigration.activate(directory, id(92), 4);
        try (var successor = H2SourceDatabase.open(directory.resolve("generations").resolve(aged.generation()).resolve("database"), 1)) {
            assertEquals(4, successor.sourceSchemaVersion());
            assertNull(successor.read(connection -> Jdbc.one(connection, """
                SELECT created_at FROM source_revision WHERE map_id = ? AND ordinal = ?
                """, row -> row.getObject(1, java.time.OffsetDateTime.class), MAP, revision.ordinal())));
            var next = apply(successor.repository(), edit(successor.repository().draftHead(MAP), 43,
                new Put(new Point(new PathPoint(id(100), 0, 0, 30)))));
            assertNotNull(successor.read(connection -> Jdbc.one(connection, """
                SELECT created_at FROM source_revision WHERE map_id = ? AND ordinal = ?
                """, row -> row.getObject(1, java.time.OffsetDateTime.class), MAP, next.ordinal())));
        }
        var optical = SourceSchemaMigration.activate(directory, id(93));
        try (var successor = H2SourceDatabase.open(directory.resolve("generations").resolve(optical.generation()).resolve("database"), 1)) {
            assertEquals(6, successor.sourceSchemaVersion());
            assertTrue(successor.publications().supports(OPTICAL));
            var repository = successor.repository();
            var road = new PathLink(id(120), id(100), id(121), PathLink.Direction.FORWARD, PathLink.Preference.STRONG);
            var saved = apply(repository, edit(repository.draftHead(MAP), 44,
                new Put(new Point(new PathPoint(id(121), 4, 0, 30))), new Put(new Link(road))));
            try (var view = repository.pin(saved)) {
                var links = view.links(-1, new Allowance(4096, 1 << 20, 8192)).values();
                assertTrue(links.contains(road));
                assertTrue(links.stream().filter(link -> !link.equals(road)).allMatch(link -> link.preference() == PathLink.Preference.NORMAL));
            }
        }
    }

    @Test
    void observesOnlySourceRevisionsOlderThanThirtyDaysOutsideTheMostRecentTen() throws Exception {
        withSeededDatabase((db, seeded) -> {
            var repo = db.repository();
            var head = seeded;
            for (int i = 0; i < 10; i++) {
                head = apply(repo, edit(head, 40 + i, new Put(new Point(new PathPoint(id(100), i, 0, 30)))));
            }
            db.read(connection -> Jdbc.update(connection, """
                UPDATE source_revision SET created_at = DATEADD('DAY', -31, CURRENT_TIMESTAMP)
                WHERE map_id = ? AND ordinal IN (1, 2)
                """, MAP));

            var observations = db.retention().observe().observations();
            var revisions = observations.stream().filter(row -> row.phase() == SourceRetentionService.Phase.REVISIONS).toList();
            assertFalse(revisions.get(0).historicalCandidate());
            assertTrue(revisions.get(0).blockedReasons().contains("source_revision_at_most_thirty_days_old"));
            assertTrue(revisions.get(1).historicalCandidate());
            assertEquals("unrooted_revision_outside_observation_window", revisions.get(1).candidateReason());
            assertTrue(revisions.get(1).blockedReasons().contains("retention_policy_unselected"));
            assertFalse(revisions.get(2).historicalCandidate());
            assertTrue(revisions.get(2).blockedReasons().contains("last_ten_source_revisions"));
            try (var retained = repo.pin(seeded)) {
                assertEquals(seeded, retained.revision());
            }

            var next = db.retention().observe().next();
            db.retention().stopAdmission();
            var disabled = db.retention().observe();
            assertTrue(disabled.deferred());
            assertTrue(disabled.observations().isEmpty());
            assertEquals(next, disabled.next());
        });
    }

    @Test
    void checksOwnershipAndRecoversOriginalReceiptFromDisk() throws Exception {
        Edit edit;
        Revision revision;
        try (var db = H2SourceDatabase.create(directory, 2)) {
            var repo = db.repository();
            edit = initial(repo.createMap(MAP));
            revision = apply(repo, edit);
            assertThrows(IOException.class, () -> H2SourceDatabase.open(directory, 2));
        }

        try (var db = H2SourceDatabase.open(directory, 2)) {
            var repo = db.repository();
            var receipt = repo.outcome(edit).orElseThrow();
            assertEquals(revision, receipt.committed().orElseThrow());
            assertEquals(receipt, ((Confirmed) repo.edit(edit, 10)).outcome());
            assertEquals(revision, repo.draftHead(MAP));
            assertThrows(OperationIdConflict.class, () -> repo.edit(new Edit(edit.expected(), edit.operationId(), id(3), edit.changes()), 10));
            assertThrows(OperationIdConflict.class, () -> repo.edit(new Edit(edit.expected(), edit.operationId(), ACTOR,
                List.of(new Put(new Point(FIRST)))), 10));
            try (var current = repo.current(revision)) {
                assertEquals(DESTINATION, current.destination(DESTINATION.id()).orElseThrow());
            }
        }
    }

    @Test
    void distinguishesLostAcknowledgementFromFailedPostCommitCleanup() throws Exception {
        Edit lost;
        try (var db = H2SourceDatabase.create(directory, 2)) {
            var repo = db.repository();
            lost = initial(repo.createMap(MAP));
            var uncertain = assertInstanceOf(Uncertain.class, editWithFailure(db, lost, "commit"));
            assertEquals(lost.operationId(), uncertain.operationId());
        }

        try (var db = H2SourceDatabase.open(directory, 2)) {
            var repo = db.repository();
            var committed = repo.outcome(lost).orElseThrow().committed().orElseThrow();
            assertEquals(1, committed.ordinal());
            assertEquals(committed, apply(repo, lost));

            var next = edit(committed, 26, new Put(new Point(new PathPoint(id(91), 3, 4, 5))));
            var confirmed = assertInstanceOf(Confirmed.class, editWithFailure(db, next, "close"));
            assertTrue(confirmed.cleanupFailure().isPresent());
            assertEquals(confirmed.outcome(), repo.outcome(next).orElseThrow());
            assertEquals(2, repo.draftHead(MAP).ordinal());
        }
    }

    private static Attempt editWithFailure(H2SourceDatabase db, Edit edit, String failureAfter) throws SQLException {
        var connection = db.acquire(false);
        try {
            return H2PathSourceRepository.commitEdit(failAfter(connection, failureAfter), SourceEdits.prepare(edit, 20), 20);
        } finally {
            db.release(false);
        }
    }

    static Connection failAfter(Connection connection, String operation) {
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class},
            (proxy, method, arguments) -> {
                try {
                    var result = method.invoke(connection, arguments);
                    if (operation.equals(method.getName())) throw new SQLException("Simulated failure after " + operation);
                    return result;
                } catch (InvocationTargetException failure) {
                    throw failure.getCause();
                }
            });
    }

    @Test
    void conflictsUnderConcurrentWritersAndRejectsStaleCurrentViews() throws Exception {
        try (var db = H2SourceDatabase.create(directory, 3);
                var workers = Executors.newFixedThreadPool(2)) {
            var repo = db.repository();
            var initial = repo.createMap(MAP);
            var first = edit(initial, 30, new Put(new Point(FIRST)));
            var second = edit(initial, 31, new Put(new Point(SECOND)));
            var start = new CountDownLatch(1);
            var a = workers.submit(() -> { start.await(); return ((Confirmed) repo.edit(first, 4)).outcome(); });
            var b = workers.submit(() -> { start.await(); return ((Confirmed) repo.edit(second, 4)).outcome(); });
            start.countDown();

            var aOutcome = a.get(10, TimeUnit.SECONDS);
            var bOutcome = b.get(10, TimeUnit.SECONDS);
            assertEquals(1, List.of(aOutcome, bOutcome).stream().filter(outcome -> outcome.kind() == OutcomeKind.APPLIED).count());
            assertEquals(1, List.of(aOutcome, bOutcome).stream().filter(outcome -> outcome.kind() == OutcomeKind.HEAD_CONFLICT).count());
            assertEquals(aOutcome, repo.outcome(first).orElseThrow());
            assertEquals(bOutcome, repo.outcome(second).orElseThrow());
            try (var stale = repo.current(initial)) {
                assertEquals(new Revision(MAP, 1), assertThrows(HeadConflict.class, () -> stale.points(-1, PAGE)).observed());
            }
        }
    }

    @Test
    void retainsMovesAndBrokenApproachesWithoutResurrectingDeletedRoads() throws Exception {
        withSeededDatabase((db, seeded) -> {
            var repo = db.repository();
            var moved = new PathPoint(FIRST.id(), 2, 0, 0);
            try (var original = repo.pin(seeded)) {
                var move = apply(repo, edit(seeded, 32, new Put(new Point(moved))));
                long pointVersions = db.read(connection -> Jdbc.one(connection,
                    "SELECT COUNT(*) FROM source_point_version WHERE map_id = ? AND ordinal = ?", row -> row.getLong(1), MAP, move.ordinal()));
                long linkVersions = db.read(connection -> Jdbc.one(connection,
                    "SELECT COUNT(*) FROM source_link_version WHERE map_id = ? AND ordinal = ?", row -> row.getLong(1), MAP, move.ordinal()));
                assertEquals(1L, pointVersions);
                assertEquals(0L, linkVersions);
                try (var current = repo.current(move)) {
                    assertEquals(List.of(), current.points(Cell.containing(FIRST), -1, PAGE).values());
                    assertEquals(List.of(moved, SECOND), current.points(Cell.containing(moved), -1, PAGE).values());
                    assertEquals(List.of(ROAD), current.incidentLinks(FIRST.id(), -1, PAGE).values());
                }
                var delete = edit(move, 33, new Delete(Kind.POINT, FIRST.id()));
                assertThrows(EditAllowanceExceeded.class, () -> repo.edit(delete, 1));
                assertTrue(repo.outcome(delete).isEmpty());
                var deleted = apply(repo, delete);
                try (var current = repo.current(deleted); var deletedHistory = repo.pin(deleted)) {
                    assertTrue(current.point(FIRST.id()).isEmpty());
                    assertTrue(current.incidentLinks(FIRST.id(), -1, PAGE).values().isEmpty());
                    assertEquals(List.of(APPROACH), current.approaches(DESTINATION.id(), -1, PAGE).values());
                    assertEquals(POLICY, current.policy(DESTINATION.id()).orElseThrow());
                    var skipped = deletedHistory.points(-1, ONE);
                    assertTrue(skipped.values().isEmpty());
                    assertFalse(skipped.exhausted());
                    assertEquals(List.of(SECOND), deletedHistory.points(skipped.scannedThrough(), ONE).values());
                }
                var restored = apply(repo, edit(deleted, 34, new Put(new Point(FIRST)), new Delete(Kind.APPROACH, APPROACH.id())));
                try (var current = repo.current(restored)) {
                    assertTrue(current.links(-1, PAGE).values().isEmpty());
                    assertTrue(current.approaches(DESTINATION.id(), -1, PAGE).values().isEmpty());
                    assertEquals(POLICY, current.policy(DESTINATION.id()).orElseThrow());
                }
                assertEquals(List.of(FIRST), original.points(Cell.containing(FIRST), -1, PAGE).values());
                assertEquals(List.of(ROAD), original.incidentLinks(FIRST.id(), -1, PAGE).values());
                assertEquals(DESTINATION, original.destination(DESTINATION.id()).orElseThrow());
            }
        });
    }

    @Test
    void retargetsRelationshipsAndPreservesOldDirectionalSplit() throws Exception {
        withSeededDatabase((db, seeded) -> {
            var repo = db.repository();
            var middle = new PathPoint(id(13), 1, 0, 0);
            var firstHalf = new PathLink(id(14), FIRST.id(), middle.id(), ROAD.direction());
            var secondHalf = new PathLink(id(15), middle.id(), SECOND.id(), ROAD.direction());
            var newDestination = new Destination(id(22), DestinationKind.HOME, MEETING);
            var movedApproach = new Approach(APPROACH.id(), newDestination.id(), middle.id());
            var split = apply(repo, edit(seeded, 35, new Put(new Point(middle)), new Delete(Kind.LINK, ROAD.id()),
                new Put(new Link(firstHalf)), new Put(new Link(secondHalf)), new Put(newDestination), new Put(movedApproach)));
            try (var old = repo.pin(seeded); var current = repo.current(split); var splitSource = repo.pin(split)) {
                assertEquals(List.of(ROAD), old.links(-1, PAGE).values());
                assertEquals(List.of(firstHalf, secondHalf), current.incidentLinks(middle.id(), -1, PAGE).values());
                assertEquals(List.of(APPROACH), old.approaches(DESTINATION.id(), -1, PAGE).values());
                assertEquals(List.of(movedApproach), splitSource.approaches(newDestination.id(), -1, PAGE).values());
                var filtered = splitSource.approaches(DESTINATION.id(), -1, ONE);
                assertTrue(filtered.values().isEmpty());
                assertFalse(filtered.exhausted());
            }
        });
    }

    @Test
    void sweepsUnneededPayloadsAndKeepsPinnedPredecessors() throws Exception {
        withSeededDatabase((db, seeded) -> {
            var repo = db.repository();
            var moved = apply(repo, edit(seeded, 40, new Put(new Point(new PathPoint(FIRST.id(), 1, 0, 0)))));
            var deleted = apply(repo, edit(moved, 41, new Delete(Kind.POINT, FIRST.id())));
            var restored = apply(repo, edit(deleted, 42, new Put(new Point(FIRST))));
            var recoveryRoot = H2PathSourceRepository.RetentionKind.RECOVERY;
            repo.retain(seeded, recoveryRoot, id(45));
            try (var pin = repo.pin(seeded)) {
                var observed = db.retention().observe().observations().stream()
                    .filter(row -> row.phase() == SourceRetentionService.Phase.REVISIONS
                        && row.identity().equals(MAP + "/" + seeded.ordinal())).findFirst().orElseThrow();
                assertFalse(observed.historicalCandidate());
                assertTrue(observed.blockedReasons().containsAll(java.util.Set.of(
                    "source_root:RECOVERY/" + id(45), "active_source_reader")));
            }
            assertFalse(repo.retire(seeded));
            assertTrue(repo.release(MAP, recoveryRoot, id(45)));
            assertTrue(repo.retire(seeded));
            assertTrue(repo.retire(moved));
            assertFalse(repo.retire(restored));

            try (var pin = repo.pin(deleted)) {
                assertFalse(repo.retire(deleted));
                assertEquals(2, compact(repo, Kind.POINT));
                assertTrue(pin.point(FIRST.id()).isEmpty());
                assertEquals(SECOND, pin.point(SECOND.id()).orElseThrow());
            }
            assertTrue(repo.retire(deleted));
            assertThrows(RepositoryFailure.class, () -> repo.pin(deleted));
            assertEquals(1, compact(repo, Kind.POINT));
            assertEquals(0, compact(repo, Kind.POINT));
            try (var pin = repo.pin(restored)) {
                assertEquals(FIRST, pin.point(FIRST.id()).orElseThrow());
                assertEquals(SECOND, pin.point(SECOND.id()).orElseThrow());
            }
        });
    }

    @Test
    void preservesAnOlderRevisionUntilEachDurableSourceRootIsReleased() throws Exception {
        withSeededDatabase((db, historical) -> {
            var repo = db.repository();
            var head = apply(repo, edit(historical, 40, new Put(new Point(new PathPoint(FIRST.id(), 1, 0, 0)))));
            for (var kind : H2PathSourceRepository.RetentionKind.values()) {
                repo.retain(historical, kind, ACTOR);
                assertFalse(repo.retire(historical), kind.name());
                assertTrue(repo.release(MAP, kind, ACTOR), kind.name());
            }
            assertTrue(repo.retire(historical));
            assertFalse(repo.retire(head));
        });
    }

    @Test
    void racingRetirementAndPinCannotAdmitBoth() throws Exception {
        withSeededDatabase((db, historical) -> {
            var repo = db.repository();
            apply(repo, edit(historical, 40, new Put(new Point(new PathPoint(FIRST.id(), 1, 0, 0)))));
            var start = new CountDownLatch(1);
            try (var worker = Executors.newSingleThreadExecutor()) {
                var retirement = worker.submit(() -> {
                    assertTrue(start.await(10, TimeUnit.SECONDS));
                    return repo.retire(historical);
                });
                start.countDown();
                var view = assertDoesNotThrow(() -> {
                    try {
                        return repo.pin(historical);
                    } catch (RepositoryFailure retired) {
                        return null;
                    }
                });
                try (view) {
                    assertEquals(view == null, retirement.get(10, TimeUnit.SECONDS));
                    if (view != null) assertEquals(FIRST, view.point(FIRST.id()).orElseThrow());
                }
            }
        });
    }

    @Test
    void rejectsChangedSchemaAndMissingFilesOnReopen() throws Exception {
        try (var db = H2SourceDatabase.create(directory, 2)) {
            db.read(connection -> Jdbc.update(connection, "DROP INDEX source_point_cell"));
        }
        assertThrows(SQLException.class, () -> H2SourceDatabase.open(directory, 2));

        Files.delete(directory.resolve("map-source.mv.db"));
        assertThrows(IOException.class, () -> H2SourceDatabase.open(directory, 2));
        assertFalse(Files.exists(directory.resolve("map-source.mv.db")));
    }

    @Test
    void readsDestinationGeometryAtTheRequestedRevision() throws Exception {
        withSeededDatabase((db, seeded) -> {
            var repo = db.repository();
            var newShape = new PositionRegion(1, 2, 3, 10, 90, 4);
            var newDestination = new Destination(DESTINATION.id(), DESTINATION.destinationKind(), newShape);
            var moved = apply(repo, edit(seeded, 85, new Put(newDestination)));
            try (var old = repo.pin(seeded); var current = repo.current(moved)) {
                assertEquals(DestinationKey.of(MEETING), DestinationKey.of(old.destination(DESTINATION.id()).orElseThrow().target()));
                assertEquals(DestinationKey.of(newShape), DestinationKey.of(current.destination(DESTINATION.id()).orElseThrow().target()));
                assertEquals(List.of(APPROACH), current.approaches(DESTINATION.id(), -1, PAGE).values());
            }
        });
    }

    @Test
    void exercisesRelationshipCellAndPredecessorIndexes() throws Exception {
        withSeededDatabase((db, seeded) -> {
            var repo = db.repository();
            var unrelated = new ArrayList<Change>();
            for (int i = 0; i < 96; i++) {
                var point = new PathPoint(id(1_000 + i), 64 + i, 0, 0);
                var area = new Destination(id(2_000 + i), DestinationKind.EXECUTION, MEETING);
                unrelated.add(new Put(new Point(point)));
                unrelated.add(new Put(area));
                unrelated.add(new Put(new Approach(id(3_000 + i), area.id(), point.id())));
            }
            var bulk = new Edit(seeded, id(86), ACTOR, unrelated);
            assertEquals(OutcomeKind.APPLIED, assertInstanceOf(Confirmed.class, repo.edit(bulk, unrelated.size())).outcome().kind());
            db.read(connection -> {
                assertPlan(connection, """
                    SELECT object_id, identity_order FROM source_approach_current USE INDEX (source_approach_destination)
                    WHERE map_id = ? AND destination_id = ? AND identity_order > ?
                    ORDER BY map_id, destination_id, identity_order FETCH FIRST ? ROWS ONLY
                    """, "SOURCE_APPROACH_DESTINATION", MAP, DESTINATION.id(), -1L, 3);
                assertPlan(connection, """
                    SELECT object_id, identity_order FROM source_point_current USE INDEX (source_point_cell)
                    WHERE map_id = ? AND cell_x = ? AND cell_y = ? AND cell_z = ? AND identity_order > ?
                    ORDER BY map_id, cell_x, cell_y, cell_z, identity_order FETCH FIRST ? ROWS ONLY
                    """, "SOURCE_POINT_CELL", MAP, -1L, 0L, 0L, -1L, 3);
                assertPlan(connection, SourceView.predecessorSql(SourceTable.POINT),
                    "SOURCE_POINT_VERSION_PREDECESSOR", MAP, FIRST.id(), seeded.ordinal());
                return null;
            });
        });
    }

    @Test
    void limitsTheExecutedCrossingTileScansInCurrentAndHistoricalIndexes() throws Exception {
        try (var db = H2SourceDatabase.create(directory, 1)) {
            var repository = db.repository();
            var changes = new ArrayList<Change>();
            var bands = new int[]{0, 5_000};
            for (int band : bands) {
                for (int i = 0; i < 48; i++) {
                    int key = band + i * 3;
                    var from = new PathPoint(id(key), -400, 4, band + 4);
                    var to = new PathPoint(id(key + 1), 400, 4, band + 4);
                    changes.add(new Put(new Point(from)));
                    changes.add(new Put(new Point(to)));
                    changes.add(new Put(new Link(new PathLink(id(key + 2), from.id(), to.id(), PathLink.Direction.BOTH))));
                }
            }
            var initial = repository.createMap(MAP);
            var seed = new Edit(initial, id(10_000), ACTOR, changes);
            var result = assertInstanceOf(Confirmed.class, repository.edit(seed, changes.size())).outcome();
            assertEquals(OutcomeKind.APPLIED, result.kind());
            var revision = result.committed().orElseThrow();
            UUID pointId = id(9_000);
            for (int i = 0; i < 48; i++) {
                revision = apply(repository, edit(revision, 11_000 + i, new Put(new Point(new PathPoint(pointId, i, 4, 4)))));
            }
            long captured = revision.ordinal() - 10;

            db.read(connection -> {
                for (boolean historical : new boolean[]{false, true}) {
                    String query = SourceLinkCells.scanSql(historical);
                    String plan = Jdbc.one(connection, "EXPLAIN ANALYZE " + query, row -> row.getString(1),
                        MAP, 2, 0L, 0L, 0L, -1L, Long.MAX_VALUE, 3);
                    assertTrue(plan.contains(historical ? "SOURCE_LINK_CELL_HISTORY_SCAN" : "SOURCE_LINK_CELL_CURRENT_SCAN"), plan);
                    var count = Pattern.compile("scanCount: (\\d+)").matcher(plan);
                    assertTrue(count.find(), plan);
                    int examined = Integer.parseInt(count.group(1));
                    assertTrue(examined >= 3 && examined <= 4, plan);
                }
                assertPlan(connection, SourceView.predecessorSql(SourceTable.POINT),
                    "SOURCE_POINT_VERSION_PREDECESSOR", MAP, pointId, captured);
                return null;
            });
        }
    }

    @Tag("recovery-process")
    @Test
    void recoversAcknowledgedEditsAcrossRepeatedUncleanExits() throws Exception {
        try (var db = H2SourceDatabase.create(directory, 2)) {
            db.repository().createMap(MAP);
        }

        for (int i = 0; i < 3; i++) {
            var java = Path.of(System.getProperty("java.home"), "bin", "java");
            var log = Files.createTempFile(directory, "crash-worker-", ".log");
            var process = new ProcessBuilder(java.toString(), "-cp", System.getProperty("veiled.test.runtimeClasspath"),
                CrashWorker.class.getName(), directory.toString(), Integer.toString(i))
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
            waitForCrash(process, log);
        }

        try (var db = H2SourceDatabase.open(directory, 2)) {
            var repo = db.repository();
            assertEquals(new Revision(MAP, 3), repo.draftHead(MAP));
            for (int i = 0; i < 3; i++) assertEquals(i + 1L, repo.outcome(crashEdit(i)).orElseThrow().committed().orElseThrow().ordinal());
            try (var view = repo.pin(new Revision(MAP, 3))) {
                assertEquals(3, view.points(-1, PAGE).values().size());
            }
        }
    }

    static void waitForCrash(Process process, Path log) throws IOException, InterruptedException {
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "H2 child did not finish");
            assertEquals(17, process.exitValue(), Files.readString(log));
        } finally {
            if (process.isAlive()) process.destroyForcibly().waitFor();
        }
    }

    public static final class CrashWorker {
        public static void main(String[] args) throws Exception {
            var db = H2SourceDatabase.open(Path.of(args[0]), 2);
            apply(db.repository(), crashEdit(Integer.parseInt(args[1])));
            Runtime.getRuntime().halt(17);
        }
    }

    @FunctionalInterface
    private interface SeededTest {
        void run(H2SourceDatabase db, Revision seeded) throws Exception;
    }

    private void withSeededDatabase(SeededTest test) throws Exception {
        try (var db = H2SourceDatabase.create(directory, 3)) {
            var repo = db.repository();
            test.run(db, apply(repo, initial(repo.createMap(MAP))));
        }
    }

    private static int compact(H2PathSourceRepository repo, Kind kind) throws SQLException {
        var cursor = H2PathSourceRepository.VersionCursor.START;
        int removed = 0;
        for (int i = 0; i < 20; i++) {
            var page = repo.compact(MAP, kind, cursor, 1);
            removed += page.removed();
            if (page.exhausted()) return removed;
            cursor = page.scannedThrough();
        }
        throw new AssertionError("Compaction did not exhaust the cursor");
    }

    private static void assertPlan(java.sql.Connection connection, String query, String expected, Object... arguments) throws SQLException {
        String plan = Jdbc.one(connection, "EXPLAIN ANALYZE " + query, row -> row.getString(1), arguments);
        assertTrue(plan.contains(expected), plan);
        var count = Pattern.compile("scanCount: (\\d+)").matcher(plan);
        assertTrue(count.find(), plan);
        assertTrue(Integer.parseInt(count.group(1)) <= 2, plan);
    }

    private static Edit initial(Revision revision) {
        return edit(revision, 25, new Put(new Point(FIRST)), new Put(new Point(SECOND)), new Put(new Link(ROAD)),
            new Put(DESTINATION), new Put(APPROACH), new Put(POLICY));
    }

    private static Edit crashEdit(int index) {
        return edit(new Revision(MAP, index), 50 + index, new Put(new Point(new PathPoint(id(60 + index), index, 0, 0))));
    }

    private static Revision apply(H2PathSourceRepository repo, Edit edit) throws SQLException {
        var result = assertInstanceOf(Confirmed.class, repo.edit(edit, 20));
        assertTrue(result.cleanupFailure().isEmpty());
        assertEquals(OutcomeKind.APPLIED, result.outcome().kind());
        return result.outcome().committed().orElseThrow();
    }

    private static Edit edit(Revision expected, int operation, Change... changes) {
        return new Edit(expected, id(operation), ACTOR, List.of(changes));
    }

    private static UUID id(int value) { return new UUID(0, value); }
}
