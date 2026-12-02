package net.methanium.veiled.infrastructure.navigation.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

final class NavigationWorkLeasesTest {
    @Test
    void finalBorrowerEnqueuesDisposalAndFailedAttemptsCanRetry() {
        var tasks = new ArrayDeque<Runnable>();
        var attempts = new AtomicInteger();
        var leases = new NavigationWorkLeases(() -> {
            if (attempts.incrementAndGet() == 1) throw new IOException("Scratch path could not be removed");
        });
        var workerFinished = leases.retain();
        var settlement = leases.retire(tasks::add);
        assertFalse(settlement.isDone());
        assertTrue(tasks.isEmpty());
        assertThrows(IllegalStateException.class, leases::retain);

        workerFinished.run();
        workerFinished.run();
        assertEquals(1, tasks.size());
        assertEquals(0, attempts.get());
        tasks.remove().run();
        assertThrows(CompletionException.class, settlement::join);

        var retry = leases.retire(tasks::add);
        assertFalse(retry.isDone());
        tasks.remove().run();
        retry.join();
        assertEquals(2, attempts.get());
        assertTrue(leases.retire(tasks::add).isDone());
        assertTrue(tasks.isEmpty());
    }
}
