package net.methanium.veiled.map;

import net.methanium.veiled.map.persistence.MapStorageCoordinator;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MapStorageCoordinatorTest {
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
