package net.methanium.veiled.infrastructure.world.preparation;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.server.lobby.LobbyPreparationStage;
import org.junit.jupiter.api.Test;

class OwnedSpatialPreparationTest {
    @Test
    void eachPreparationStageUsesTheSameMonotonicClock() {
        var clock = new AtomicLong(1);
        var handle = new OwnedSpatialPreparation(CompletableFuture.completedFuture(null),
            CompletableFuture.completedFuture(null), () -> {}, clock::get);

        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(10));
        assertFalse(handle.timedOut(10));
        clock.incrementAndGet();
        assertTrue(handle.timedOut(10));

        handle.advance(LobbyPreparationStage.LOADING_CHUNKS);
        assertFalse(handle.timedOut(10));
        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(11));
        assertTrue(handle.timedOut(10));

        handle.progressed(1);
        assertFalse(handle.timedOut(10));
        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(11));
        handle.progressed(1);
        handle.advance(LobbyPreparationStage.LOADING_CHUNKS);
        assertTrue(handle.timedOut(10));
    }
}
