package net.methanium.veiled.server.setup;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.core.CoreContent;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PublicRosterPreparationTest {
    @Test
    void waitingAndStartShareWorkUntilTheLastConsumerReleasesIt() throws Exception {
        var worker = new WorldIoExecutor("Public-Roster-Test", 4);
        var unblock = new CountDownLatch(1);
        worker.submit(() -> unblock.await(20, TimeUnit.SECONDS));

        try (var service = new PublicRosterPreparation(worker)) {
            var original = key();
            var waiting = service.waiting(original);
            var start = service.retain(original);
            assertSame(waiting.completion(), start.completion());

            var pins = Map.of(original.participants().getFirst(), "imp");
            var changed = new PublicRosterPreparation.Key(original.content(), original.configuration(), original.rules(),
                original.participants(), 1, pins);
            var newer = service.waiting(changed);
            assertFalse(waiting.completion().isDone());
            start.close();
            assertTrue(waiting.completion().isCancelled());

            unblock.countDown();
            var ready = newer.completion().get(20, TimeUnit.SECONDS);
            assertEquals(changed, ready.key());
            assertTrue(ready.pinsFeasible());
            assertTrue(ready.roster().analysis().feasible());
        } finally {
            unblock.countDown();
        }
    }

    @Test
    void refusedAdmissionAndRoomClosureSettlePendingWork() throws Exception {
        var worker = new WorldIoExecutor("Public-Roster-Test", 1);
        var unblock = new CountDownLatch(1);
        var running = new CountDownLatch(1);
        worker.submit(() -> {
            running.countDown();
            return unblock.await(20, TimeUnit.SECONDS);
        });
        assertTrue(running.await(5, TimeUnit.SECONDS));

        try (var service = new PublicRosterPreparation(worker)) {
            var original = key();
            var admitted = service.waiting(original);
            var changed = new PublicRosterPreparation.Key(original.content(), original.configuration(), original.rules(),
                original.participants(), 1, Map.of());
            try (var rejected = service.retain(changed)) {
                assertEquals(java.util.concurrent.Future.State.FAILED, rejected.completion().state());
                assertNull(rejected.ready());
            }
            service.shutdown().get(5, TimeUnit.SECONDS);
            assertTrue(admitted.completion().isCancelled());
        } finally {
            unblock.countDown();
        }
    }

    private static PublicRosterPreparation.Key key() {
        CoreContent.initialize();
        var content = ContentCatalog.fromRegistries();
        var configuration = new RosterConfiguration(new RosterCounts(2, 0, 0, 1),
            Set.of("imp", "monk", "chef", "empath", "soldier", "washerwoman"));
        return new PublicRosterPreparation.Key(content, configuration, null,
            List.of(new UUID(0, 1), new UUID(0, 2), new UUID(0, 3)), 0, Map.of());
    }
}
