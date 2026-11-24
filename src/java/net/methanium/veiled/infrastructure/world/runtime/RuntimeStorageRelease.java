package net.methanium.veiled.infrastructure.world.runtime;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

final class RuntimeStorageRelease {
    private static final Map<Path, Set<CompletableFuture<Void>>> WORKERS = new HashMap<>();

    private final Path source;
    private final Path target;
    private final WorldIoExecutor.ThrowingRunnable closeStorage;
    private boolean storageClosed;
    private boolean quarantined;

    RuntimeStorageRelease(Path source, Path trashRoot, WorldIoExecutor.ThrowingRunnable closeStorage) {
        this.source = source;
        this.target = trashRoot.resolve(source.getFileName() + "-" + UUID.randomUUID());
        this.closeStorage = closeStorage;
    }

    static synchronized CompletableFuture<Void> workersForRoot(Path runtimeRoot) {
        var workers = WORKERS.get(runtimeRoot.toAbsolutePath().normalize());
        return workers == null ? CompletableFuture.completedFuture(null)
            : CompletableFuture.allOf(workers.toArray(CompletableFuture[]::new));
    }

    WorldIoExecutor.Submission<Void> submit(WorldIoExecutor io) {
        synchronized (RuntimeStorageRelease.class) {
            var work = io.submitTimed(PerformanceStage.DEFERRED_CLEANUP, this::clean);
            if (!work.admitted()) return work;
            var root = source.getParent();
            var workers = WORKERS.computeIfAbsent(root, ignored -> new HashSet<>());
            var finished = work.workerFinished();
            workers.add(finished);
            finished.whenComplete((ignored, failure) -> {
                synchronized (RuntimeStorageRelease.class) {
                    workers.remove(finished);
                    if (workers.isEmpty()) WORKERS.remove(root);
                }
            });
            return work;
        }
    }

    private Void clean() throws Exception {
        if (!storageClosed) {
            try (var ignored = PerformanceTimer.start(PerformanceStage.STORAGE_CLOSE)) {
                closeStorage.run();
            }
            storageClosed = true;
        }
        if (Files.isSymbolicLink(source.getParent()) || Files.isSymbolicLink(source)
                || Files.isSymbolicLink(target.getParent()) || Files.isSymbolicLink(target)) {
            throw new IOException("Symbolic link in runtime cleanup paths: " + source + " or " + target);
        }
        if (!quarantined) {
            if (!Files.notExists(source, LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("Runtime and quarantine path both exist: " + source + " and " + target);
                }
                FileTreeOps.quarantine(source, target);
            }
            quarantined = true;
        }
        FileTreeOps.deleteTree(target);
        if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Quarantine still exists: " + target);
        return null;
    }
}
