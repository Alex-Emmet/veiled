package net.methanium.veiled.tutorial;

import static net.methanium.veiled.tutorial.TutorialProgressRepository.SaveOutcome.*;
import static net.methanium.veiled.tutorial.TutorialProgressRepository.State.*;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor.Submission;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class TutorialProgressRepositoryTest {
    @TempDir Path directory;
    private final AtomicLong now = new AtomicLong();
    private final PausedJobs jobs = new PausedJobs();
    private TutorialProgressRepository repository;
    private TutorialProgressStore store;

    @BeforeEach
    void initialize() {
        store = new TutorialProgressStore(directory);
        repository = new TutorialProgressRepository(store, jobs, () -> {}, now::get);
    }

    @Test
    void coalescesDemandAndWaitsForWorkerSettlement() {
        var player = UUID.randomUUID();
        assertEquals(UNLOADED, repository.state(player));
        for (int i = 0; i < 10; i++) repository.ensureLoaded(player);
        tick();
        assertEquals(1, jobs.pending.size());

        Runnable settled = jobs.finishResult();
        assertReadPendingAfterTick(player);
        settled.run();
        tick();
        assertEquals(READY, repository.state(player));
        assertNull(repository.snapshot(player).progress());
    }

    @Test
    void aRosterLargerThanTheQueueLoadsIncludingRejectedOfflineParticipants() {
        jobs.capacity = 1;
        var roster = IntStream.range(0, 12).mapToObj(index -> UUID.randomUUID()).toList();
        roster.forEach(repository::ensureLoaded);
        tick();
        assertEquals(LOADING, repository.state(roster.get(0)));
        assertEquals(RETRY_WAIT, repository.state(roster.get(1)));
        assertNull(repository.snapshot(roster.get(1)));

        for (int i = 0; i < roster.size(); i++) {
            jobs.finishResult().run();
            now.addAndGet(1_000_000_000);
            tick();
        }
        assertTrue(roster.stream().allMatch(player -> repository.state(player) == READY));
        assertTrue(jobs.pending.isEmpty());
    }

    @Test
    void anObsoleteReadCannotReplaceTheCurrentRequestedGeneration() throws Exception {
        var player = UUID.randomUUID();
        repository.ensureLoaded(player);
        tick();
        Runnable oldReadSettled = jobs.finishResult();

        repository.retryLoad(player);
        var checkpoint = checkpoint(player);
        store.save(checkpoint);
        oldReadSettled.run();
        assertReadPendingAfterTick(player);

        jobs.finishResult().run();
        tick();
        assertEquals(checkpoint, repository.snapshot(player).progress());
    }

    @Test
    void anAdmittedWriteSettlesAfterTheParticipantLeavesAndRejectsTheOldVersion() {
        var player = UUID.randomUUID();
        var prior = missing(player);
        var checkpoint = checkpoint(player);
        var outcome = new AtomicReference<TutorialProgressRepository.SaveOutcome>();
        repository.save(prior, checkpoint, outcome::set);

        repository.tick(ignored -> false);
        assertEquals(WRITING, repository.state(player));
        assertNull(outcome.get());
        jobs.finishResult().run();
        repository.beginShutdown();
        assertTrue(repository.drainSettled());
        assertEquals(COMMITTED, outcome.get());
        assertEquals(new TutorialLoadResult.Loaded(checkpoint), store.load(player));
        assertEquals(checkpoint, repository.snapshot(player).progress());
    }

    @Test
    void aVersionUsedBeforeACommittedWriteCannotSubmitAnotherWrite() {
        var player = UUID.randomUUID();
        var prior = missing(player);
        repository.save(prior, checkpoint(player), ignored -> {});
        jobs.finishResult().run();
        tick();

        var outcome = new AtomicReference<TutorialProgressRepository.SaveOutcome>();
        repository.save(prior, checkpoint(player), outcome::set);
        assertEquals(REJECTED, outcome.get());
        assertTrue(jobs.pending.isEmpty());
    }

    @Test
    void reconcilesEqualCandidatePriorRetainedAndUnresolvedWrites() throws Exception {
        var candidatePlayer = UUID.randomUUID();
        var retainedPlayer = UUID.randomUUID();
        var blockedPlayer = UUID.randomUUID();
        var candidate = checkpoint(candidatePlayer);
        store.save(candidate);
        load(candidatePlayer);
        var retained = missing(retainedPlayer);
        var blocked = missing(blockedPlayer);

        for (var player : java.util.List.of(candidatePlayer, retainedPlayer, blockedPlayer)) {
            Files.createDirectory(directory.resolve(player + ".json.tmp"));
        }
        Files.writeString(directory.resolve(blockedPlayer + ".json"), "invalid");

        var candidateOutcome = new AtomicReference<TutorialProgressRepository.SaveOutcome>();
        var retainedOutcome = new AtomicReference<TutorialProgressRepository.SaveOutcome>();
        var blockedOutcome = new AtomicReference<TutorialProgressRepository.SaveOutcome>();
        repository.save(repository.snapshot(candidatePlayer), candidate, candidateOutcome::set);
        repository.save(retained, checkpoint(retainedPlayer), retainedOutcome::set);
        repository.save(blocked, checkpoint(blockedPlayer), blockedOutcome::set);
        for (int i = 0; i < 3; i++) jobs.finishResult().run();
        tick();

        assertEquals(COMMITTED, candidateOutcome.get());
        assertEquals(candidate, repository.snapshot(candidatePlayer).progress());
        assertEquals(PRIOR_RETAINED, retainedOutcome.get());
        assertEquals(retained, repository.snapshot(retainedPlayer));
        assertEquals(UNRESOLVED, blockedOutcome.get());
        assertEquals(UNAVAILABLE, repository.state(blockedPlayer));
        assertNull(repository.snapshot(blockedPlayer));

        Files.delete(directory.resolve(blockedPlayer + ".json"));
        repository.retryLoad(blockedPlayer);
        jobs.finishResult().run();
        tick();
        assertEquals(blocked, repository.snapshot(blockedPlayer));
    }

    @Test
    void failedResetRetainsOriginalBytesAndAdmissionBlock() throws Exception {
        var player = UUID.randomUUID();
        var original = directory.resolve(player + ".json");
        var raw = new byte[] {(byte) 0xC0, 12};
        Files.write(original, raw);
        load(player);
        Files.createDirectory(directory.resolve(player + ".json.tmp"));

        var failed = repository.reset(checkpoint(player));
        admitAndSettleJob();
        assertFalse(failed.join());
        assertArrayEquals(raw, Files.readAllBytes(original));
        assertEquals(INVALID, repository.state(player));

        Files.delete(directory.resolve(player + ".json.tmp"));
        var committed = repository.reset(checkpoint(player));
        admitAndSettleJob();
        assertTrue(committed.join());
        assertEquals(checkpoint(player), repository.snapshot(player).progress());
        try (var files = Files.list(directory)) {
            var copies = files.filter(file -> file.getFileName().toString().startsWith(player + ".preserved-")).toList();
            assertFalse(copies.isEmpty());
            for (var preserved : copies) {
                assertArrayEquals(raw, Files.readAllBytes(preserved));
            }
        }
    }

    private TutorialProgressRepository.Snapshot missing(UUID player) {
        load(player);
        var prior = repository.snapshot(player);
        assertNotNull(prior);
        assertNull(prior.progress());
        return prior;
    }

    private void load(UUID player) {
        repository.ensureLoaded(player);
        admitAndSettleJob();
    }

    private void admitAndSettleJob() {
        tick();
        jobs.finishResult().run();
        tick();
    }

    private void assertReadPendingAfterTick(UUID player) {
        tick();
        assertEquals(LOADING, repository.state(player));
        assertNull(repository.snapshot(player));
    }

    private void tick() { repository.tick(ignored -> true); }

    private static TutorialProgress checkpoint(UUID player) {
        return TutorialProgressStoreTest.checkpoint(player, TutorialProgress.Disposition.SKIPPED);
    }

    private static final class PausedJobs implements TutorialProgressRepository.Jobs {
        private final ArrayDeque<Runnable> pending = new ArrayDeque<>();
        private final ArrayDeque<CompletableFuture<Void>> settlement = new ArrayDeque<>();
        int capacity = 16;

        @Override
        public <T> Submission<T> submit(PerformanceStage stage, Callable<T> operation) {
            if (pending.size() >= capacity) {
                return new Submission<>(false, CompletableFuture.failedFuture(new java.util.concurrent.RejectedExecutionException()),
                    CompletableFuture.completedFuture(null));
            }

            var result = new CompletableFuture<T>();
            var finished = new CompletableFuture<Void>();
            pending.add(() -> {
                T value;
                try {
                    value = operation.call();
                } catch (Exception failure) {
                    result.completeExceptionally(failure);
                    return;
                }
                result.complete(value);
            });
            settlement.add(finished);
            return new Submission<>(true, result, finished);
        }

        Runnable finishResult() {
            pending.removeFirst().run();
            var finished = settlement.removeFirst();
            return () -> finished.complete(null);
        }
    }
}
