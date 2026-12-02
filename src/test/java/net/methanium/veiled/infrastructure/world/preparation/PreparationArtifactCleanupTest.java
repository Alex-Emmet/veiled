package net.methanium.veiled.infrastructure.world.preparation;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;

class PreparationArtifactCleanupTest {
    @Test void waitsForOwnerDecisionAndForPhysicalReleaseAfterTheWorkerReturns() {
        var worker = new CompletableFuture<Void>();
        var owner = new CompletableFuture<Void>();
        var physical = new CompletableFuture<Void>();
        var cleanup = new LobbyPreparationJob.ArtifactCleanup(resource -> physical);
        var producers = CompletableFuture.allOf(worker, owner);
        var settled = cleanup.finishAfter(producers);

        worker.complete(null);
        cleanup.retire(() -> {});
        assertFalse(settled.isDone());
        owner.complete(null);
        assertFalse(settled.isDone());
        assertFalse(cleanup.finishAfter(producers).isDone());
        assertThrows(IllegalArgumentException.class, () -> cleanup.finishAfter(new CompletableFuture<>()));
        assertThrows(IllegalStateException.class, () -> cleanup.retire(() -> {}));
        physical.complete(null);
        assertTrue(settled.isDone());
        settled.join();
    }

    @Test void producerFailureStillWaitsForRegisteredDisposal() {
        var producer = new CompletableFuture<Void>();
        var physical = new CompletableFuture<Void>();
        var cleanup = new LobbyPreparationJob.ArtifactCleanup(resource -> physical);
        cleanup.retire(() -> {});
        var settled = cleanup.finishAfter(producer);
        producer.completeExceptionally(new IllegalStateException("Mailbox discard was rejected"));
        assertFalse(settled.isDone());
        physical.complete(null);
        assertThrows(CompletionException.class, settled::join);
    }
}
