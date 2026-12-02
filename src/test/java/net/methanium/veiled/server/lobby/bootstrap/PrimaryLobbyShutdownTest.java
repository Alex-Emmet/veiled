package net.methanium.veiled.server.lobby.bootstrap;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.methanium.veiled.infrastructure.world.worker.OwnerResultMailbox;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PrimaryLobbyShutdownTest {
    @Test
    void saveReopensOnlyAfterDetachedArtifactReturnsAndItsPinCloseRetries(@TempDir Path save) throws Exception {
        var attempt = new PrimaryLobbyAttempt(Duration.ofSeconds(5), Duration.ofSeconds(5));
        var next = new PrimaryLobbyAttempt(Duration.ofSeconds(5), Duration.ofSeconds(5));
        var installer = new PrimaryLobbyInstaller(save, null, save.resolveSibling("worlds"), attempt.pins);
        var bootstrap = new PrimaryLobbyBootstrap(save, attempt, installer, null, null, 0, null);
        var readStarted = new CountDownLatch(1);
        var releaseWorker = new CountDownLatch(1);
        var closeFailed = new CountDownLatch(1);
        var releaseRetry = new CountDownLatch(1);
        var firstClose = new AtomicBoolean(true);
        var owner = Thread.currentThread();
        var pin = attempt.pins.pin("lobby", 1);
        PrimaryLobbyBootstrap.claim(save, attempt);

        try (var artifactWorker = new WorldIoExecutor("detached-lobby-test", 1)) {
            var work = artifactWorker.submitCancellable(() -> {
                readStarted.countDown();
                if (!releaseWorker.await(5, TimeUnit.SECONDS)) throw new AssertionError("Worker was never released");
                return 1;
            }, () -> {}, value -> {});
            var mailbox = new OwnerResultMailbox<>(work, value -> {});
            try {
                assertTrue(readStarted.await(5, TimeUnit.SECONDS));
                mailbox.close();
                var drain = DetachedStorageDrain.releaseAfterRetrying("test artifact", mailbox.settled(), () -> {
                    assertFalse(Thread.currentThread() == owner, "Storage cleanup must use the detached worker");
                    if (firstClose.getAndSet(false)) {
                        closeFailed.countDown();
                        throw new java.io.IOException("Transient pin close failure");
                    }
                    assertTrue(releaseRetry.await(5, TimeUnit.SECONDS));
                    pin.close();
                });
                var released = bootstrap.releaseWhenClosed(drain.settled(),
                    () -> assertFalse(attempt.pins.pinned("lobby", 1)));

                assertClaimHeld(save, attempt, next, released);
                releaseWorker.countDown();
                assertTrue(closeFailed.await(5, TimeUnit.SECONDS));
                assertClaimHeld(save, attempt, next, released);
                releaseRetry.countDown();
                released.get(5, TimeUnit.SECONDS);
                PrimaryLobbyBootstrap.claim(save, next);
            } finally {
                releaseWorker.countDown();
                releaseRetry.countDown();
                bootstrap.beginClose().workerFinished().get(5, TimeUnit.SECONDS);
            }
        } finally {
            pin.close();
            installer.close();
            PrimaryLobbyBootstrap.forget(save, attempt);
            PrimaryLobbyBootstrap.forget(save, next);
            next.worker.close();
        }
    }

    private static void assertClaimHeld(Path save, PrimaryLobbyAttempt attempt, PrimaryLobbyAttempt next,
            CompletableFuture<Void> released) {
        assertFalse(released.isDone());
        assertTrue(attempt.pins.pinned("lobby", 1));
        assertThrows(IllegalStateException.class, () -> PrimaryLobbyBootstrap.claim(save, next));
    }

    @Test
    void failedDetachedCleanupRetainsTheExactSaveClaim(@TempDir Path save) {
        var attempt = new PrimaryLobbyAttempt(Duration.ofSeconds(5), Duration.ofSeconds(5));
        var replacement = new PrimaryLobbyAttempt(Duration.ofSeconds(5), Duration.ofSeconds(5));
        var failure = new IllegalStateException("Artifact disposal failed");
        PrimaryLobbyBootstrap.claim(save, attempt);

        try (var installer = new PrimaryLobbyInstaller(save, null, save.resolveSibling("worlds"), attempt.pins)) {
            var bootstrap = new PrimaryLobbyBootstrap(save, attempt, installer, null, null, 0, null);
            var done = bootstrap.releaseWhenClosed(CompletableFuture.failedFuture(failure), () -> {
                throw new AssertionError("Failed disposal released the save");
            });
            assertSame(failure, assertThrows(CompletionException.class, done::join).getCause());
            assertThrows(IllegalStateException.class, () -> PrimaryLobbyBootstrap.claim(save, replacement));
        } finally {
            PrimaryLobbyBootstrap.forget(save, attempt);
            attempt.worker.close();
            replacement.worker.close();
        }
    }
}
