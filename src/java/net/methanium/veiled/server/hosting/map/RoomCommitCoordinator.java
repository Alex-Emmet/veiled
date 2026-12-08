package net.methanium.veiled.server.hosting.map;

import java.io.IOException;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.packageio.InstalledPackageRegistry.Lease;
import net.methanium.veiled.server.hosting.HostedRoomStateStore;
import net.methanium.veiled.server.hosting.HostedRoomStateStore.Snapshot;
import net.methanium.veiled.server.hosting.HostedRoomStateStore.WriteAttempt;
import net.methanium.veiled.server.hosting.HostedRoomStateStore.WriteResult;
import net.methanium.veiled.server.runtime.VeiledOperationException;

final class RoomCommitCoordinator {
    private static final long RETRY_DELAY_NANOS = 1_000_000_000L;

    interface Storage {
        <T> WorldIoExecutor.Submission<T> submit(Callable<T> operation);
    }

    private static final class PendingPersist {
        final WriteAttempt attempt;
        final Lease priorSource;
        final Lease candidate;
        final CompletableFuture<Void> completion = new CompletableFuture<>();
        CompletableFuture<WriteResult> io;
        long retryAt;
        Throwable failure;
        boolean candidateCommitted;

        PendingPersist(WriteAttempt attempt, Lease priorSource, Lease candidate, CompletableFuture<WriteResult> io) {
            this.attempt = attempt;
            this.priorSource = priorSource;
            this.candidate = candidate;
            this.io = io;
        }
    }

    private static final class PendingVerification {
        final Snapshot expected;
        final CompletableFuture<Void> completion = new CompletableFuture<>();
        CompletableFuture<Void> io;
        long retryAt;
        Throwable failure;

        PendingVerification(Snapshot expected, CompletableFuture<Void> io) {
            this.expected = expected;
            this.io = io;
        }
    }

    final WorldIoExecutor storage = new WorldIoExecutor("Veiled-Room-Storage", 16);
    Lease source;
    Snapshot snapshot;
    private PendingPersist pendingPersist;
    private PendingVerification verification;
    private boolean publicationPending;
    private long publicationRetryAt;
    private final HostedRoomStateStore store;
    private final Storage submissions;
    private final Consumer<Snapshot> adopt;
    private final Runnable advertise;
    private final Runnable uncertainNotice;
    private final BooleanSupplier closing;
    private final BooleanSupplier onServerThread;
    private final LongSupplier clock;

    RoomCommitCoordinator(HostedRoomStateStore store, Consumer<Snapshot> adopt, Runnable advertise,
            Runnable uncertainNotice, BooleanSupplier closing, BooleanSupplier onServerThread) {
        this(store, adopt, advertise, uncertainNotice, closing, onServerThread, System::nanoTime, null);
    }

    RoomCommitCoordinator(HostedRoomStateStore store, Consumer<Snapshot> adopt, Runnable advertise,
            Runnable uncertainNotice, BooleanSupplier closing, BooleanSupplier onServerThread, LongSupplier clock,
            Storage submissions) {
        this.store = store;
        this.adopt = adopt;
        this.advertise = advertise;
        this.uncertainNotice = uncertainNotice;
        this.closing = closing;
        this.onServerThread = onServerThread;
        this.clock = clock;
        this.submissions = submissions == null ? storage::submit : submissions;
    }

    boolean blocked() { return pendingPersist != null || verification != null; }

    boolean uncertain() {
        return (pendingPersist != null && pendingPersist.failure != null)
            || (verification != null && verification.failure != null);
    }

    CompletableFuture<Void> verifySnapshot() {
        requireServerThread();
        if (closing.getAsBoolean() || blocked()) throw saving();

        var expected = snapshot;
        var submitted = submitVerification(expected);
        if (!submitted.admitted()) return CompletableFuture.failedFuture(saving());

        verification = new PendingVerification(expected, afterWorker(submitted));
        return verification.completion.copy();
    }

    CompletableFuture<Void> persist(Snapshot next, Lease candidate) {
        requireServerThread();
        if (candidate != null && candidate == source)
            return CompletableFuture.failedFuture(new IllegalArgumentException("Replacement needs a distinct source lease"));
        if (closing.getAsBoolean() || blocked()) return reject(candidate, saving());

        final WriteAttempt attempt;
        try {
            attempt = new WriteAttempt(Optional.of(snapshot), next);
            if (candidate == null) {
                if (!Objects.equals(next.selection(), snapshot.selection()) || !Objects.equals(next.releaseId(), snapshot.releaseId()))
                    throw new IllegalArgumentException("Configuration-only writes must retain the selected source");
            } else {
                candidate.root();
                if (!candidate.selection().equals(next.selection()) || !candidate.release().releaseId().equals(next.releaseId()))
                    throw new IllegalArgumentException("Replacement source differs from the accepted selection");
            }
        } catch (RuntimeException invalid) {
            return reject(candidate, invalid);
        }

        var priorSource = source;
        var submitted = submissions.submit(() -> {
            var result = store.write(attempt);
            return result instanceof WriteResult.Unresolved ? store.reconcile(attempt) : result;
        });
        if (!submitted.admitted()) return reject(candidate, saving());

        pendingPersist = new PendingPersist(attempt, priorSource, candidate, afterWorker(submitted));
        return pendingPersist.completion.copy();
    }

    void tickPersistence() {
        settleFinishedWork();
        if (closing.getAsBoolean()) return;
        publishCommittedIfDue();

        var read = verification;
        if (read != null && read.io == null && clock.getAsLong() - read.retryAt >= 0) {
            var submitted = submitVerification(read.expected);
            if (submitted.admitted()) read.io = afterWorker(submitted);
            else read.retryAt = clock.getAsLong() + RETRY_DELAY_NANOS;
        }

        var pending = pendingPersist;
        if (pending != null && !pending.candidateCommitted && pending.io == null && clock.getAsLong() - pending.retryAt >= 0)
            submitReconciliation(pending);
    }

    private void settleFinishedWork() {
        requireServerThread();
        settleFinishedVerification();
        settleFinishedWrite();
    }

    private void settleFinishedVerification() {
        var read = verification;
        if (read == null || read.io == null || !read.io.isDone()) return;

        try {
            read.io.join();
        } catch (RuntimeException failure) {
            read.io = null;
            read.failure = failure;
            read.retryAt = clock.getAsLong() + RETRY_DELAY_NANOS;
            if (!read.completion.isDone()) read.completion.completeExceptionally(failure);
            return;
        }
        verification = null;
        if (!read.completion.isDone()) read.completion.complete(null);
    }

    private void settleFinishedWrite() {
        var pending = pendingPersist;
        if (pending == null || pending.io == null || !pending.io.isDone()) return;

        var io = pending.io;
        pending.io = null;
        final WriteResult result;
        try {
            result = io.join();
        } catch (RuntimeException failure) {
            retainUnresolved(pending, failure);
            return;
        }
        if (result == null || !pending.attempt.identity().equals(result.identity())) {
            retainUnresolved(pending, new IllegalStateException("Room write result has the wrong attempt identity"));
            return;
        }
        if (result instanceof WriteResult.CandidateCommitted) pending.candidateCommitted = true;
        if (!snapshot.equals(pending.attempt.prior().orElseThrow()) || source != pending.priorSource) {
            retainUnresolved(pending, new IllegalStateException("Room state changed during a pending write"));
            return;
        }

        switch (result) {
            case WriteResult.CandidateCommitted committed -> adoptCandidate(pending);
            case WriteResult.PriorRetained retained -> rejectWrite(pending, new IOException("The prior room snapshot was retained"));
            case WriteResult.NotCommitted rejected -> rejectWrite(pending, rejected.cause());
            case WriteResult.Unresolved unresolved -> retainUnresolved(pending, unresolved.cause());
        }
    }

    private void adoptCandidate(PendingPersist pending) {
        try {
            adopt.accept(pending.attempt.candidate());
        } catch (RuntimeException failure) {
            pending.failure = failure;
            notifyUncertain();
            Veiled.LOGGER.error("Durable room commit {} could not be adopted", pending.attempt.candidate().commitId(), failure);
            return;
        }

        snapshot = pending.attempt.candidate();
        if (pending.candidate != null) source = pending.candidate;
        pendingPersist = null;
        if (pending.candidate != null) closeLease(pending.priorSource);

        publicationPending = true;
        publicationRetryAt = clock.getAsLong();
        if (!closing.getAsBoolean()) publishCommittedIfDue();
        pending.completion.complete(null);
    }

    private void publishCommittedIfDue() {
        if (!publicationPending || clock.getAsLong() - publicationRetryAt < 0) return;

        try {
            advertise.run();
            publicationPending = false;
        } catch (RuntimeException failure) {
            publicationRetryAt = clock.getAsLong() + RETRY_DELAY_NANOS;
            Veiled.LOGGER.warn("Committed room publication awaits retry", failure);
        }
    }

    private void rejectWrite(PendingPersist pending, IOException failure) {
        pendingPersist = null;
        pending.completion.completeExceptionally(failure);
        closeLease(pending.candidate);
    }

    private void retainUnresolved(PendingPersist pending, Throwable failure) {
        pending.failure = failure;
        pending.retryAt = clock.getAsLong() + RETRY_DELAY_NANOS;
        notifyUncertain();
        Veiled.LOGGER.warn("Room commit {} awaits reconciliation", pending.attempt.candidate().commitId(), failure);
    }

    private void notifyUncertain() {
        try {
            uncertainNotice.run();
        } catch (RuntimeException failure) {
            Veiled.LOGGER.warn("Could not publish room persistence diagnostic", failure);
        }
    }

    private WorldIoExecutor.Submission<Void> submitVerification(Snapshot expected) {
        return submissions.submit(() -> {
            store.verify(expected);
            return null;
        });
    }

    private void submitReconciliation(PendingPersist pending) {
        var submitted = submissions.submit(() -> store.reconcile(pending.attempt));
        if (submitted.admitted()) pending.io = afterWorker(submitted);
        else pending.retryAt = clock.getAsLong() + RETRY_DELAY_NANOS;
    }

    boolean workerFinished() {
        return (pendingPersist == null || pendingPersist.io == null || pendingPersist.io.isDone())
            && (verification == null || verification.io == null || verification.io.isDone());
    }

    CompletableFuture<Void> drain() {
        settleFinishedWork();

        var pending = pendingPersist;
        if (pending != null && pending.io == null && !pending.candidateCommitted) submitReconciliation(pending);
        return storage.drain();
    }

    CompletableFuture<Void> finishShutdown() {
        if (!workerFinished()) throw new IllegalStateException("Room storage is still running");

        settleFinishedWork();

        var pending = pendingPersist;
        var read = verification;
        pendingPersist = null;
        verification = null;
        if (pending != null) {
            var failure = new HostedMapService.UnresolvedShutdownException(
                pending.candidateCommitted ? "Durable room snapshot could not be adopted before shutdown"
                    : "Room write remained unresolved at shutdown", pending.failure);
            Veiled.LOGGER.warn(failure.getMessage(), failure);
            pending.completion.completeExceptionally(failure);
            closeLease(pending.candidate);
            if (pending.priorSource != source) closeLease(pending.priorSource);
        }
        if (read != null && !read.completion.isDone())
            read.completion.completeExceptionally(new HostedMapService.UnresolvedShutdownException(
                "Room verification remained unresolved at shutdown", read.failure));
        closeLease(source);
        source = null;
        return CompletableFuture.allOf(packageReleases.toArray(CompletableFuture[]::new));
    }

    private void requireServerThread() {
        if (!onServerThread.getAsBoolean()) throw new IllegalStateException("Room persistence requires the server thread");
    }

    private static <T> CompletableFuture<T> afterWorker(WorldIoExecutor.Submission<T> submitted) {
        return submitted.workerFinished().thenCompose(ignored -> submitted.completion());
    }

    private static VeiledOperationException saving() {
        return VeiledOperationException.translated("error.veiled.setup.saving");
    }

    private CompletableFuture<Void> reject(Lease candidate, RuntimeException failure) {
        var completion = CompletableFuture.<Void>failedFuture(failure);
        closeLease(candidate);
        return completion;
    }

    private final java.util.Set<CompletableFuture<Void>> packageReleases = java.util.concurrent.ConcurrentHashMap.newKeySet();

    void closeLease(Lease lease) {
        if (lease == null) return;
        var release = lease.requestRelease();
        packageReleases.add(release);
        release.whenComplete((ignored, failure) -> {
            if (failure == null) packageReleases.remove(release);
            else Veiled.LOGGER.error("Could not release room selection lease", failure);
        });
    }
}
