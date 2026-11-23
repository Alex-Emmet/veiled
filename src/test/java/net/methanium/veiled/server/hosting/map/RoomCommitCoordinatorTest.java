package net.methanium.veiled.server.hosting.map;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.config.model.WaitingRosterConfig;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.server.hosting.HostedRoomStateStore;
import net.methanium.veiled.server.hosting.HostedRoomStateStore.Snapshot;
import net.methanium.veiled.server.hosting.HostedRoomStateStore.WriteAttempt;
import net.methanium.veiled.server.hosting.HostedRoomStateStore.WriteResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class RoomCommitCoordinatorTest {
    @TempDir Path temporary;
    private final Snapshot prior = snapshot(3);
    private final Snapshot candidate = snapshot(4);
    private final WriteAttempt attempt = new WriteAttempt(Optional.of(prior), candidate);
    private final ControlledStorage storage = new ControlledStorage();
    private final AtomicLong clock = new AtomicLong();
    private RoomCommitCoordinator room;
    private boolean closing;
    private boolean failAdoption;
    private boolean failAdvertisement;
    private int adoptions;
    private int advertisements;

    @Test void immediatePriorRetentionFailsOnceAndUnblocksTheRoom() {
        var completion = room.persist(candidate, null);
        var settled = countSettlements(completion);
        storage.next().finish(new WriteResult.PriorRetained(attempt.identity()));
        room.tickPersistence();
        assertPriorRetained(completion, settled);
        assertEquals(0, advertisements);
        assertTrue(storage.queue.isEmpty());
    }

    @Test void unresolvedRetryUsesTheSameAttemptAndCanSettleWithThePrior() {
        var completion = room.persist(candidate, null);
        var settled = countSettlements(completion);
        storage.next().finish(new WriteResult.Unresolved(attempt.identity(), new IOException("temporary failure")));
        room.tickPersistence();

        assertTrue(room.blocked());
        assertTrue(room.uncertain());
        assertFalse(completion.isDone());
        assertSame(prior, room.snapshot);
        clock.set(999_999_999L);
        room.tickPersistence();
        assertTrue(storage.queue.isEmpty());

        retryStorage();
        assertPriorRetained(completion, settled);
    }

    @Test void wrongIdentityCannotSettleTheAcceptedAttemptEvenIfCandidateIdMatches() {
        var completion = room.persist(candidate, null);
        var unrelated = new WriteResult.Identity(candidate.commitId(), Optional.of(UUID.randomUUID()));
        storage.next().finish(new WriteResult.CandidateCommitted(unrelated));
        room.tickPersistence();

        assertSame(prior, room.snapshot);
        assertEquals(0, adoptions);
        assertTrue(room.blocked());
        assertFalse(completion.isDone());

        advanceRetryClock();
        storage.next().finish(new WriteResult.CandidateCommitted(attempt.identity()));
        room.tickPersistence();
        room.tickPersistence();

        assertCandidateAdopted(completion);
        assertEquals(1, advertisements);
        assertFalse(room.blocked());
    }

    @Test void nonAdmissionAndAdmittedExceptionHaveDifferentOwnership() {
        storage.admit = false;
        assertTrue(room.persist(candidate, null).isCompletedExceptionally());
        assertFalse(room.blocked());

        storage.admit = true;
        var completion = room.persist(candidate, null);
        var task = storage.next();
        task.result.completeExceptionally(new IOException("admitted worker failed"));
        room.tickPersistence();
        assertTrue(room.blocked());
        assertFalse(room.uncertain());
        assertFalse(completion.isDone());

        task.workerFinished.complete(null);
        room.tickPersistence();
        assertTrue(room.uncertain());
        assertFalse(completion.isDone());
        retryStorage();

        assertTrue(completion.isCompletedExceptionally());
        assertFalse(room.blocked());
    }

    @Test void adoptionFailureRetainsTheDurableCandidateWithoutReplayingAdoption() {
        failAdoption = true;
        var completion = room.persist(candidate, null);
        runStorage();

        assertSame(prior, room.snapshot);
        assertTrue(room.blocked());
        assertFalse(completion.isDone());
        assertEquals(1, adoptions);
        assertEquals(0, advertisements);
        clock.set(10_000_000_000L);
        room.tickPersistence();
        assertTrue(storage.queue.isEmpty());

        closing = true;
        room.drain().join();
        assertUnresolvedShutdown(completion);
        assertEquals(1, adoptions);
        assertEquals(0, advertisements);
    }

    @Test void advertisementRetryDoesNotRepeatPersistenceOrAdoption() {
        failAdvertisement = true;
        var completion = room.persist(candidate, null);
        runStorage();

        assertCandidateAdopted(completion);
        assertFalse(room.blocked());
        assertEquals(1, advertisements);

        failAdvertisement = false;
        clock.set(999_999_999L);
        room.tickPersistence();
        assertEquals(1, advertisements);

        clock.incrementAndGet();
        room.tickPersistence();
        room.tickPersistence();
        assertEquals(2, advertisements);
        assertCandidateAdopted(completion);
        assertTrue(storage.queue.isEmpty());
    }

    @Test void verificationCanRecoverWithoutAWriteOrAdoption() throws Exception {
        var path = temporary.resolve("room.json");
        var saved = Files.readString(path);
        Files.writeString(path, "{broken");
        var completion = room.verifySnapshot();
        var settled = countSettlements(completion);
        runStorage();
        assertTrue(completion.isCompletedExceptionally());
        assertTrue(room.blocked());
        assertTrue(room.persist(candidate, null).isCompletedExceptionally());

        Files.writeString(path, saved);
        retryStorage();

        assertTrue(completion.isCompletedExceptionally());
        assertEquals(1, settled.get());
        assertFalse(room.blocked());
        assertSame(prior, room.snapshot);
        assertEquals(0, adoptions);
    }

    @Test void pendingWriteCompletesNormallyWhenQuiescingForShutdown() {
        var completion = room.persist(candidate, null);
        closing = true;
        assertFalse(room.workerFinished());
        storage.next().run();
        assertTrue(room.workerFinished());

        room.drain().join();
        room.finishShutdown();
        assertCandidateAdopted(completion);
    }

    @Test void unresolvedFinalReconciliationHasAnExplicitShutdownOutcome() {
        var completion = room.persist(candidate, null);
        var failure = new WriteResult.Unresolved(attempt.identity(), new IOException("cannot classify main"));
        storage.next().finish(failure);
        closing = true;
        room.drain().join();
        storage.next().finish(failure);
        assertUnresolvedShutdown(completion);
        assertSame(prior, room.snapshot);
        assertEquals(0, adoptions);
    }

    private void advanceRetryClock() {
        clock.set(1_000_000_000L);
        room.tickPersistence();
    }

    private void retryStorage() {
        advanceRetryClock();
        runStorage();
    }

    private void runStorage() {
        storage.next().run();
        room.tickPersistence();
    }

    private void assertPriorRetained(CompletableFuture<Void> completion, AtomicLong settled) {
        assertTrue(completion.isCompletedExceptionally());
        assertEquals(1, settled.get());
        assertSame(prior, room.snapshot);
        assertFalse(room.blocked());
        assertEquals(0, adoptions);
    }

    private void assertCandidateAdopted(CompletableFuture<Void> completion) {
        assertNull(completion.join());
        assertSame(candidate, room.snapshot);
        assertEquals(1, adoptions);
    }

    private void assertUnresolvedShutdown(CompletableFuture<Void> completion) {
        room.finishShutdown();
        assertInstanceOf(HostedMapService.UnresolvedShutdownException.class,
            assertThrows(CompletionException.class, completion::join).getCause());
    }

    @BeforeEach void createRoom() {
        var store = new HostedRoomStateStore(temporary.resolve("room.json"));
        assertInstanceOf(WriteResult.CandidateCommitted.class, store.write(new WriteAttempt(Optional.empty(), prior)));
        room = new RoomCommitCoordinator(store, snapshot -> {
            assertSame(candidate, snapshot);
            adoptions++;
            if (failAdoption) throw new IllegalStateException("adoption fixture");
        }, () -> {
            advertisements++;
            if (failAdvertisement) throw new IllegalStateException("advertisement fixture");
        }, () -> {}, () -> closing, () -> true, clock::get, storage);
        room.snapshot = prior;
    }

    private static AtomicLong countSettlements(CompletableFuture<Void> completion) {
        var count = new AtomicLong();
        completion.whenComplete((ignored, failure) -> count.incrementAndGet());
        return count;
    }

    private static Snapshot snapshot(long revision) {
        return new Snapshot(1, UUID.randomUUID(), null, null,
            new WaitingConfig(null, WaitingRosterConfig.empty(), GameConfigOverrides.none()), revision, 0, null, null);
    }

    private static final class ControlledStorage implements RoomCommitCoordinator.Storage {
        final ArrayDeque<Job<?>> queue = new ArrayDeque<>();
        boolean admit = true;

        @Override public <T> WorldIoExecutor.Submission<T> submit(Callable<T> operation) {
            var job = new Job<>(operation);
            if (admit) queue.add(job);
            return new WorldIoExecutor.Submission<>(admit, job.result, job.workerFinished);
        }

        Job<?> next() { return queue.remove(); }
    }

    private static final class Job<T> {
        final Callable<T> operation;
        final CompletableFuture<T> result = new CompletableFuture<>();
        final CompletableFuture<Void> workerFinished = new CompletableFuture<>();

        Job(Callable<T> operation) { this.operation = operation; }

        void run() {
            try {
                T value = operation.call();
                result.complete(value);
            } catch (Exception failure) {
                result.completeExceptionally(failure);
            } finally {
                workerFinished.complete(null);
            }
        }

        @SuppressWarnings("unchecked")
        void finish(Object value) {
            result.complete((T) value);
            workerFinished.complete(null);
        }
    }
}
