package net.methanium.veiled.map.persistence;

import static net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

final class PublicationPreparationBatchTest {
    @Test
    void asynchronousFailureWaitsForEveryAdmittedSibling() {
        var failed = new CompletableFuture<Void>();
        var delayed = new CompletableFuture<Void>();
        var finalSibling = new CompletableFuture<Void>();
        var batch = PublicationPreparationBatch.start(List.of(
            new PublicationPreparationBatch.Operation(ACOUSTIC, () -> failed),
            new PublicationPreparationBatch.Operation(MATCH_TEMPLATE, () -> delayed),
            new PublicationPreparationBatch.Operation(MAP_DEFINITION, () -> finalSibling)));
        var problem = new IllegalStateException("Acoustic installation failed");
        failed.completeExceptionally(problem);
        assertFalse(batch.isDone());
        delayed.complete(null);
        assertFalse(batch.isDone());
        var secondProblem = new IllegalStateException("Definition installation failed");
        finalSibling.completeExceptionally(secondProblem);

        assertSame(problem, assertThrows(CompletionException.class, batch::join).getCause());
        assertArrayEquals(new Throwable[] {secondProblem}, problem.getSuppressed());
    }

    @Test
    void synchronousRejectionDrainsEarlierAdmissionBeforeReportingFailure() {
        var admitted = new CompletableFuture<Void>();
        var unsubmitted = new AtomicInteger();
        var rejection = new RejectedExecutionException("Artifact queue is full");
        var batch = PublicationPreparationBatch.start(List.of(
            new PublicationPreparationBatch.Operation(MATCH_TEMPLATE, () -> admitted),
            new PublicationPreparationBatch.Operation(ACOUSTIC, () -> { throw rejection; }),
            new PublicationPreparationBatch.Operation(MAP_DEFINITION, () -> {
                unsubmitted.incrementAndGet();
                return CompletableFuture.completedFuture(null);
            })));

        assertEquals(0, unsubmitted.get());
        assertFalse(batch.isDone());
        assertFalse(admitted.isCancelled());
        admitted.complete(null);
        assertSame(rejection, assertThrows(CompletionException.class, batch::join).getCause());
    }

    @Test
    void resultCancellationDoesNotBypassTheWorkerCompletionFence() {
        var result = new CompletableFuture<Void>();
        var workerFinished = new CompletableFuture<Void>();
        var batch = PublicationPreparationBatch.start(List.of(
            new PublicationPreparationBatch.Operation(NAVIGATION,
                () -> workerFinished.thenCompose(ignored -> result))));

        result.cancel(false);
        assertFalse(batch.isDone());
        workerFinished.complete(null);
        assertInstanceOf(java.util.concurrent.CancellationException.class,
            assertThrows(CompletionException.class, batch::join).getCause());
    }

    @Test
    void duplicateArtifactWritersAreRejectedBeforeAnyAdmission() {
        var admissions = new AtomicInteger();
        var operation = new PublicationPreparationBatch.Operation(ACOUSTIC, () -> {
            admissions.incrementAndGet();
            return CompletableFuture.completedFuture(null);
        });

        assertThrows(IllegalArgumentException.class, () -> PublicationPreparationBatch.start(List.of(operation, operation)));
        assertEquals(0, admissions.get());
    }
}
