package net.methanium.veiled.infrastructure.world.runtime;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.SequencedMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

final class RuntimeTrashDisposal {
    enum Outcome { DELETED, DEFERRED_TO_RESTART }

    private static final int MAX_PENDING = 256;
    private static final int VISITS_PER_PASS = 8;
    private static final long RETRY_NANOS = TimeUnit.SECONDS.toNanos(1);

    private static final class Deletion {
        final RuntimeStorageRelease.Quarantine quarantine;
        final CompletableFuture<Outcome> settled = new CompletableFuture<>();
        WorldIoExecutor.Submission<Void> work;
        Throwable failure;
        long retryAt;

        Deletion(RuntimeStorageRelease.Quarantine quarantine) {
            this.quarantine = quarantine;
        }
    }

    private final Path runtimeRoot;
    private final Path trashRoot;
    private final WorldIoExecutor io;
    private final LongSupplier clock;
    private final FileTreeOps.Visitor deleteTree;
    private final SequencedMap<Path, Deletion> pending = new LinkedHashMap<>();
    private CompletableFuture<Void> shutdown;
    private boolean capacityReported;

    RuntimeTrashDisposal(Path runtimeRoot, Path trashRoot, WorldIoExecutor io, LongSupplier clock,
            FileTreeOps.Visitor deleteTree) {
        this.runtimeRoot = runtimeRoot.toAbsolutePath().normalize();
        this.trashRoot = trashRoot.toAbsolutePath().normalize();
        this.io = io;
        this.clock = clock;
        this.deleteTree = deleteTree;
    }

    RuntimeStorageRelease prepareRelease(Path source, WorldIoExecutor.ThrowingRunnable close) {
        if (!runtimeRoot.equals(source.getParent())) {
            throw new IllegalArgumentException("Invalid disposable runtime directory: " + source);
        }
        return new RuntimeStorageRelease(source, trashRoot, close);
    }

    CompletableFuture<Outcome> retain(RuntimeStorageRelease.Quarantine quarantine) {
        var target = quarantine.directory();
        var receipt = quarantine.receipt();
        if (!trashRoot.equals(target.getParent()) || !trashRoot.equals(receipt.getParent())
                || !target.equals(target.normalize()) || !receipt.equals(receipt.normalize()) || target.equals(receipt)) {
            throw new IllegalArgumentException("Invalid quarantined directory or receipt: " + quarantine);
        }
        var previous = pending.get(receipt);
        if (previous != null) {
            if (!previous.quarantine.equals(quarantine)) throw new IllegalStateException("Quarantine identity changed: " + receipt);
            return previous.settled.copy();
        }
        if (shutdown != null) throw new IllegalStateException("Runtime trash disposal is draining");
        if (pending.size() >= MAX_PENDING) {
            if (!capacityReported) {
                Veiled.LOGGER.warn("Runtime trash queue reached {} entries. Further deletions will use startup recovery.", MAX_PENDING);
                capacityReported = true;
            }
            return CompletableFuture.completedFuture(Outcome.DEFERRED_TO_RESTART);
        }
        var deletion = new Deletion(quarantine);
        pending.put(receipt, deletion);
        return deletion.settled.copy();
    }

    void advance(WorldWorkBudget budget) {
        for (int visits = Math.min(VISITS_PER_PASS, pending.size()); visits > 0 && budget.tryProbe(); visits--) {
            var entry = pending.pollFirstEntry();
            var deletion = entry.getValue();
            if (deletion.work != null && deletion.work.workerFinished().isDone()) {
                var failure = failureOf(deletion.work);
                if (failure == null) {
                    deletion.settled.complete(Outcome.DELETED);
                    continue;
                }
                if (deletion.failure == null) {
                    Veiled.LOGGER.warn("Quarantined runtime deletion will retry: " + deletion.quarantine.directory(), failure);
                }
                deletion.work = null;
                deletion.failure = failure;
                deletion.retryAt = clock.getAsLong() + RETRY_NANOS;
            } else if (deletion.work == null && (deletion.failure == null || clock.getAsLong() - deletion.retryAt >= 0)
                    && budget.tryAction()) {
                deletion.work = RuntimeStorageRelease.submitTracked(runtimeRoot, io, PerformanceStage.DEFERRED_CLEANUP, () -> {
                    delete(deletion.quarantine, deleteTree);
                    return null;
                });
            }
            pending.putLast(entry.getKey(), deletion);
        }
    }

    CompletableFuture<Void> deferToRecovery() {
        if (shutdown != null) return shutdown.copy();
        shutdown = new CompletableFuture<>();
        if (!pending.isEmpty()) {
            Veiled.LOGGER.info("Handing off up to {} quarantined runtime directories to startup recovery", pending.size());
        }
        var receipts = new ArrayList<CompletableFuture<?>>();
        for (var deletion : pending.values()) {
            if (deletion.work == null) {
                deletion.settled.complete(Outcome.DEFERRED_TO_RESTART);
            } else {
                var work = deletion.work;
                work.workerFinished().thenRun(() -> deletion.settled.complete(failureOf(work) == null
                    ? Outcome.DELETED : Outcome.DEFERRED_TO_RESTART));
                receipts.add(deletion.settled);
            }
        }
        pending.clear();
        receipts.add(io.drain());
        CompletableFuture.allOf(receipts.toArray(CompletableFuture[]::new)).whenComplete((ignored, failure) -> {
            if (failure == null) shutdown.complete(null);
            else shutdown.completeExceptionally(failure);
        });
        return shutdown.copy();
    }

    private static Throwable failureOf(WorldIoExecutor.Submission<Void> work) {
        try {
            work.completion().join();
            return null;
        } catch (CompletionException failure) {
            return failure.getCause();
        } catch (CancellationException failure) {
            return failure;
        }
    }

    static void delete(RuntimeStorageRelease.Quarantine quarantine, FileTreeOps.Visitor deleteTree) throws IOException {
        var target = quarantine.directory();
        var receipt = quarantine.receipt();
        if (Files.isSymbolicLink(target.getParent()) || Files.isSymbolicLink(target) || Files.isSymbolicLink(receipt)) {
            throw new IOException("Symbolic link in runtime trash paths: " + target);
        }
        try (var ignored = PerformanceTimer.start(PerformanceStage.RUNTIME_COPY_DELETION)) {
            deleteTree.visit(target);
        }
        if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Quarantine still exists: " + target);
        Files.deleteIfExists(receipt);
        DurableFiles.forceDirectory(receipt.getParent());
    }
}
