package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.fixtures.MapFixtures.map;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.persistence.PathSourceRepository.Allowance;
import net.methanium.veiled.map.persistence.PathSourceRepository.RepositoryFailure;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class PathSourceRetentionTest {
    @TempDir Path root;

    @Test
    void shutdownKeepsHistoryReadableUntilTheLastPinCloses() throws Exception {
        var storage = PathSourceStorage.open(root.resolve("path-source"), 2, 4);
        try {
            var definition = map("village", 1);
            var actor = UUID.randomUUID();
            storage.persistDraft(definition, null, UUID.randomUUID(), actor);
            var revision = storage.head(definition.id()).orElseThrow();
            var allowance = new Allowance(4, 4096, 8);
            try (var current = storage.current(revision)) {
                try (var source = storage.pin(revision)) {
                    assertFalse(storage.close().isDone());
                    assertEquals(revision, source.destinations(-1, allowance).revision());
                }
                assertFalse(storage.close().isDone());
                assertEquals(revision, current.destinations(-1, allowance).revision());
            }
        } finally {
            storage.close().get(10, TimeUnit.SECONDS);
        }
    }

    @Test
    void drainingPinsClosesBothReaderAdmissionsWhileAnExistingViewRemainsUsable() throws Exception {
        try (var db = H2SourceDatabase.create(root, 2)) {
            var repository = db.repository();
            var revision = repository.createMap(UUID.randomUUID());
            try (var source = repository.pin(revision)) {
                assertFalse(repository.drainPins().isDone());
                assertThrows(RepositoryFailure.class, () -> repository.pin(revision));
                assertThrows(RepositoryFailure.class, () -> repository.current(revision));
                assertTrue(source.points(-1, new Allowance(4, 4096, 8)).values().isEmpty());
            }
            assertTrue(repository.drainPins().isDone());
        }
    }

    @Test
    void draftCheckpointProtectsSourceBeforeAnnouncingRecoveryEvidence() throws Exception {
        var storage = PathSourceStorage.open(root.resolve("path-source"), 2, 4);
        try {
            var initial = map("village", 1);
            var draft = MapDraft.from(initial);
            draft.setDaySpawn(new PositionRegion(10, 64, 0, 0, 0, 1));
            var actor = UUID.randomUUID();
            var operation = UUID.randomUUID();
            storage.persistDraft(initial, null, UUID.randomUUID(), actor);
            var expected = storage.head(initial.id()).orElseThrow();
            var rejected = new IllegalStateException("Journal rejected the checkpoint");
            var reason = "source_root:RECOVERY/" + operation;

            assertSame(rejected, assertThrows(IllegalStateException.class, () -> storage.persistDraft(draft.build(2),
                expected, operation, actor, new IoCancellation(), evidence -> {
                    assertEquals(expected, evidence.expected());
                    var report = storage.observeRetention().completion().join();
                    assertTrue(report.observations().stream().anyMatch(row -> row.blockedReasons().contains(reason)));
                    throw rejected;
                })));
            assertEquals(expected, storage.head(initial.id()).orElseThrow());
            boolean completed = false;
            for (int page = 0; page < 8 && !completed; page++) {
                completed = storage.observeRetention().completion().join().sweepCompleted();
            }
            assertTrue(completed);
            var report = storage.observeRetention().completion().join();
            assertTrue(report.observations().stream().anyMatch(row -> row.identity().equals(expected.mapId() + "/" + expected.ordinal())));
            assertFalse(report.observations().stream().anyMatch(row -> row.blockedReasons().contains(reason)));
        } finally {
            storage.close().get(10, TimeUnit.SECONDS);
        }
    }
}
