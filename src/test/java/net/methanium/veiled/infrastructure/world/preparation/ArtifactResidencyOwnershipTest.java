package net.methanium.veiled.infrastructure.world.preparation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ArtifactResidencyOwnershipTest {
    private static final ArtifactResidency.Weight WEIGHT = new ArtifactResidency.Weight(2, 6);

    @Test void failedDisposalRetainsAccountingWithoutReopeningBorrower() {
        var attempts = new AtomicInteger();
        var cache = new ArtifactResidency<String, String>(0);
        var lease = cache.admitOwned("key", "value", WEIGHT, (value, retain) -> value, () -> {
            if (attempts.incrementAndGet() == 1) throw new IllegalStateException("blocked");
        });
        cache.invalidate("key");
        var settlement = cache.physicalSettlement();
        lease.close();
        lease.close();
        assertEquals(1, attempts.get());
        assertThrows(IllegalStateException.class, lease::retain);
        assertEquals(8, cache.status().estimatedResidentBytes());
        assertEquals(8, cache.disposalStatus().retainedBytes());
        assertNotNull(cache.disposalStatus().lastFailure());
        assertFalse(settlement.isDone());
        cache.retryDisposals(1);
        assertEquals(2, attempts.get());
        assertEquals(0, cache.status().owners());
        assertTrue(settlement.isDone());
    }

    @Test void queuedCleanupReturnsBeforeIoAndOldCompletionPreservesReplacement() {
        var tasks = new ArrayDeque<Runnable>();
        var cache = new ArtifactResidency<String, String>(0, Long.MAX_VALUE, tasks::add);
        var disposed = new AtomicInteger();
        var first = cache.admitOwned("key", "old", WEIGHT, (value, retain) -> value, () -> {
            assertFalse(Thread.holdsLock(cache));
            disposed.incrementAndGet();
        });
        cache.invalidate("key");
        first.close();
        assertEquals(0, disposed.get());
        var replacement = cache.admit("key", "new", WEIGHT);
        tasks.remove().run();
        assertEquals(1, disposed.get());
        try (var lookup = cache.acquire("key")) { assertEquals("new", lookup.value()); }
        replacement.close();
        tasks.remove().run();
        assertEquals(0, cache.status().owners());
    }

    @Test void duplicateAndFailedAttachmentRemainOwnedWhenCleanupIsRejected() {
        var accepting = new java.util.concurrent.atomic.AtomicBoolean(false);
        var tasks = new ArrayDeque<Runnable>();
        var cache = new ArtifactResidency<String, String>(100, Long.MAX_VALUE, task -> {
            if (!accepting.get()) throw new RejectedExecutionException("full");
            tasks.add(task);
        });
        var first = cache.admit("key", "original", WEIGHT);
        var disposed = new AtomicInteger();
        try (var duplicate = cache.admitOwned("key", "duplicate", WEIGHT, (value, retain) -> value, disposed::incrementAndGet)) {
            assertEquals("original", duplicate.value());
        }
        var attachmentFailure = new IllegalStateException("attach");
        assertSame(attachmentFailure, assertThrows(IllegalStateException.class, () ->
            cache.admitOwned("other", "raw", WEIGHT, (value, retain) -> { throw attachmentFailure; }, disposed::incrementAndGet)));
        assertEquals(3, cache.status().owners());
        assertEquals(2, cache.disposalStatus().pendingOwners());
        accepting.set(true);
        cache.retryDisposals(2);
        assertEquals(2, tasks.size());
        while (!tasks.isEmpty()) tasks.remove().run();
        assertEquals(2, disposed.get());
        assertEquals(1, cache.status().owners());
        first.close();
    }

    @Test void invalidatedLiveBorrowerCanRetainButCapturedSupplierCannotResurrect() throws Exception {
        var retain = new AtomicReference<Supplier<AutoCloseable>>();
        var cache = new ArtifactResidency<String, String>(100);
        var first = cache.admitOwned("key", "value", WEIGHT, (value, supplier) -> {
            retain.set(supplier);
            assertThrows(IllegalStateException.class, supplier::get);
            return value;
        }, () -> {});
        cache.invalidate("key");
        var derivative = retain.get().get();
        first.close();
        assertEquals(1, cache.status().owners());
        derivative.close();
        assertThrows(IllegalStateException.class, retain.get()::get);
    }

    @Test void clearRetiresAllEntriesBeforeDisposalAndRetriesRotateFairly() {
        var tasks = new ArrayDeque<Runnable>();
        var cache = new ArtifactResidency<String, String>(100, Long.MAX_VALUE, tasks::add);
        var attempted = new ArrayList<String>();
        for (var key : java.util.List.of("a", "b", "c")) {
            cache.admitOwned(key, key, WEIGHT, (value, retain) -> value, () -> {
                assertNull(cache.acquire("a"));
                assertNull(cache.acquire("b"));
                assertNull(cache.acquire("c"));
                attempted.add(key);
                cache.retryDisposals(1);
                throw new IllegalStateException(key);
            }).close();
        }
        cache.clear();
        while (!tasks.isEmpty()) tasks.remove().run();
        assertEquals(java.util.List.of("a", "b", "c"), attempted);
        cache.retryDisposals(1);
        tasks.remove().run();
        cache.retryDisposals(1);
        tasks.remove().run();
        assertEquals(java.util.List.of("a", "b", "c", "a", "b"), attempted);
        assertEquals(3, cache.disposalStatus().pendingOwners());
    }

    @Test void immediateWorkerExitPumpsQueuedOwnersWithoutRecursionOrFailureSpin() {
        var accepting = new java.util.concurrent.atomic.AtomicBoolean();
        var reference = new AtomicReference<ArtifactResidency<String, String>>();
        var depth = new AtomicInteger();
        var cache = new ArtifactResidency<String, String>(0, Long.MAX_VALUE, task -> {
            if (!accepting.get()) throw new RejectedExecutionException("full");
            assertEquals(1, depth.incrementAndGet());
            try {
                task.run();
                reference.get().pumpDisposals();
            } finally { depth.decrementAndGet(); }
        });
        reference.set(cache);
        var failed = new AtomicInteger();
        cache.discardOwned("failed", "raw", WEIGHT, () -> {
            failed.incrementAndGet();
            throw new IllegalStateException("busy");
        });
        for (int index = 0; index < 100; index++)
            cache.discardOwned(Integer.toString(index), "raw", WEIGHT, () -> {});
        accepting.set(true);
        cache.retryDisposals(1);
        assertEquals(1, failed.get());
        assertEquals(1, cache.status().owners());
        assertEquals(8, cache.disposalStatus().retainedBytes());
    }

}
