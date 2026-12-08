package net.methanium.veiled.map;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.map.persistence.MapCreationAdmission;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.map.persistence.MapStorageCoordinator;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class MapStorageCoordinatorTest {
    @Test
    void unreadableSaveJournalBlocksAnyNewTargetAndStaysOnDisk(@TempDir Path root) throws Exception {
        var journals = Files.createDirectory(root.resolve("journals"));
        var unreadable = Files.writeString(journals.resolve("unreadable.json"), "{");
        try (var storage = new MapStorageCoordinator()) {
            var admission = new MapCreationAdmission(storage, new MapSaveTransactionStore(journals),
                new WorldTemplateStore(root.resolve("templates")), new AcousticArtifactStore(root.resolve("acoustics")));
            var check = admission.begin("other");
            try (var reservation = check.reservation()) {
                var failure = assertThrows(ExecutionException.class, () -> check.verified().get(2, TimeUnit.SECONDS));
                var rejection = assertInstanceOf(VeiledOperationException.class, failure.getCause());
                assertEquals("error.veiled.map.duplicate_id", rejection.translationKey().orElseThrow());
                assertEquals("{", Files.readString(unreadable));
                assertTrue(storage.conflicts("other", "other"));
            }
            assertFalse(storage.busy());
        }
    }

    @Test
    void shutdownStopsNewReservationsWhileAdmittedTransactionsFinish() throws Exception {
        try (var storage = new MapStorageCoordinator()) {
            try (var reservation = storage.reserve("lobby", "lobby")) {
                storage.beginShutdown();
                assertThrows(IllegalStateException.class, () -> storage.reserve("another", "another"));
                assertEquals(1, storage.submit(reservation, () -> 1).get(2, TimeUnit.SECONDS));
                assertTrue(storage.busy());
            }
            assertFalse(storage.busy());
            storage.drain().get(2, TimeUnit.SECONDS);
        }
    }

    @Test void callerCancellationCannotReleaseWorkerOrRepositoryReservation() throws Exception {
        var storage = new MapStorageCoordinator();
        var started = new CountDownLatch(1); var release = new CountDownLatch(1);
        var reservation = storage.reserve();
        try {
            var result = storage.submit(reservation, () -> { started.countDown(); release.await(); return 1; });
            assertTrue(started.await(2, TimeUnit.SECONDS));
            result.cancel(false);
            assertTrue(storage.busy());
            assertThrows(IllegalStateException.class, storage::reserve);
            assertThrows(IllegalStateException.class, reservation::close);
            release.countDown();
            storage.drain().get(2, TimeUnit.SECONDS);
            reservation.close();
            assertFalse(storage.busy());
        } finally { release.countDown(); storage.close(); }
    }
}
