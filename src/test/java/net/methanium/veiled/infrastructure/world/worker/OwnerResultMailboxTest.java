package net.methanium.veiled.infrastructure.world.worker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class OwnerResultMailboxTest {
    @Test
    void cancelBeforePublicationDiscardsOnWorkerAndReportsDiscardFailure() throws Exception {
        try (var io = new WorldIoExecutor("mailbox-cancellation", 1)) {
            var started = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var discardFailure = new IllegalStateException("Cannot dispose the decoded result");
            var work = io.submitCancellable(() -> {
                started.countDown();
                if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("Worker was never released");
                return 1;
            }, () -> {}, value -> { throw discardFailure; });
            var mailbox = new OwnerResultMailbox<>(work, value -> {
                throw new AssertionError("Only the worker may dispose a cancelled result");
            });

            try {
                assertTrue(started.await(5, TimeUnit.SECONDS));
                mailbox.close();
                assertNull(mailbox.takeAfterWorkerReturned());
                assertFalse(mailbox.settled().isDone());
            } finally {
                release.countDown();
            }

            work.workerFinished().get(5, TimeUnit.SECONDS);
            var failure = assertThrows(ExecutionException.class, () -> mailbox.settled().get(5, TimeUnit.SECONDS));
            assertSame(discardFailure, failure.getCause());
        }
    }

    @Test
    void publishedResultIsDisposedOnlyWhenStillUnclaimed() throws Exception {
        try (var io = new WorldIoExecutor("mailbox-publication", 2)) {
            var discards = new AtomicInteger();
            for (boolean claim : new boolean[] {false, true}) {
                var work = io.submitCancellable(() -> "artifact", () -> {}, value -> {
                    throw new AssertionError("Published result belongs to the mailbox");
                });
                var mailbox = new OwnerResultMailbox<>(work, value -> discards.incrementAndGet());
                work.workerFinished().get(5, TimeUnit.SECONDS);
                if (claim) assertEquals("artifact", mailbox.takeAfterWorkerReturned().value());
                mailbox.close();
                mailbox.close();
                mailbox.settled().get(5, TimeUnit.SECONDS);
                assertNull(mailbox.takeAfterWorkerReturned());
                assertEquals(1, discards.get());
            }
        }
    }

    @Test
    void publishedResultCannotBeClaimedUntilWorkerReturns() throws Exception {
        try (var io = new WorldIoExecutor("mailbox-handoff", 1)) {
            var publish = new CountDownLatch(1);
            var published = new CountDownLatch(1);
            var allowReturn = new CountDownLatch(1);
            var work = io.submitCancellable(() -> {
                if (!publish.await(5, TimeUnit.SECONDS)) throw new AssertionError("Worker could not publish");
                return 42;
            }, () -> {});
            var callback = work.completion().thenRun(() -> {
                published.countDown();
                try {
                    if (!allowReturn.await(5, TimeUnit.SECONDS)) throw new AssertionError("Worker could not return");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(interrupted);
                }
            });
            var mailbox = new OwnerResultMailbox<>(work, value -> {});

            try {
                publish.countDown();
                assertTrue(published.await(5, TimeUnit.SECONDS));
                assertTrue(work.completion().isDone());
                assertNull(mailbox.takeAfterWorkerReturned());
            } finally {
                allowReturn.countDown();
            }

            callback.get(5, TimeUnit.SECONDS);
            work.workerFinished().get(5, TimeUnit.SECONDS);
            assertEquals(42, mailbox.takeAfterWorkerReturned().value());
        }
    }
}
