package net.methanium.veiled.infrastructure.world.runtime;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

final class RuntimeStorageRelease {
    private static final String VERSION = "runtime-release-v1\n";
    private static final String STORAGE_CLOSED = VERSION + "storage-closed\n";
    private static final String QUARANTINED = VERSION + "quarantined\n";
    private static final Map<Path, Set<CompletableFuture<Void>>> WORKERS = new HashMap<>();
    private static final Map<Path, Exception> FAILED_CLOSES = new HashMap<>();

    record Quarantine(Path directory, Path receipt) {}

    static final class QuarantineFailure extends IOException {
        QuarantineFailure(Path source, IOException cause) { super("Runtime quarantine failed for " + source, cause); }
    }

    private final Path source;
    private final Quarantine quarantine;
    private final WorldIoExecutor.ThrowingRunnable closeStorage;
    private Exception closeFailure;
    private boolean storageClosed;

    RuntimeStorageRelease(Path source, Path trashRoot, WorldIoExecutor.ThrowingRunnable closeStorage) {
        this.source = source;
        this.quarantine = quarantine(source, trashRoot, UUID.randomUUID());
        this.closeStorage = closeStorage;
    }

    private static Quarantine quarantine(Path source, Path trashRoot, UUID operation) {
        return new Quarantine(trashRoot.resolve(source.getFileName() + "-" + operation),
            trashRoot.resolve("release-" + operation + ".receipt"));
    }

    static void recover(Path runtimeRoot, Path trashRoot) throws Exception {
        if (Files.notExists(trashRoot, LinkOption.NOFOLLOW_LINKS)) return;
        try (var receipts = Files.newDirectoryStream(trashRoot, "release-*.receipt")) {
            for (var receipt : receipts) {
                String name = receipt.getFileName().toString();
                UUID operation;
                try {
                    operation = UUID.fromString(name.substring(8, name.length() - 8));
                } catch (IllegalArgumentException failure) {
                    throw new IOException("Invalid runtime release receipt: " + receipt, failure);
                }
                String value;
                try (var input = Files.newInputStream(receipt, LinkOption.NOFOLLOW_LINKS)) {
                    value = new String(input.readNBytes(512), StandardCharsets.UTF_8);
                }
                boolean alreadyQuarantined = value.startsWith(QUARANTINED);
                String prefix = alreadyQuarantined ? QUARANTINED : STORAGE_CLOSED;
                if (!value.startsWith(prefix)) throw new IOException("Invalid runtime release receipt: " + receipt);
                String id = value.substring(prefix.length());
                if (!id.matches("[a-z0-9_.:-]{1,255}") || id.equals(".") || id.equals(".."))
                    throw new IOException("Invalid runtime identity in release receipt: " + receipt);
                var source = runtimeRoot.resolve(id);
                var quarantine = quarantine(source, trashRoot, operation);
                if (!quarantine.receipt().equals(receipt)) throw new IOException("Noncanonical runtime release receipt: " + receipt);
                if (!alreadyQuarantined) {
                    validateReleasePaths(source, quarantine);
                    DurableFiles.quarantine(source, quarantine.directory());
                }
                RuntimeTrashDisposal.delete(quarantine, FileTreeOps::deleteTree);
            }
        }
    }

    static synchronized CompletableFuture<Void> workersForRoot(Path runtimeRoot) {
        Path root = runtimeRoot.toAbsolutePath().normalize();
        var workers = WORKERS.get(root);
        if (workers == null) return requireClosed(root);
        return CompletableFuture.allOf(workers.toArray(CompletableFuture[]::new)).thenCompose(ignored -> requireClosed(root));
    }

    private static synchronized CompletableFuture<Void> requireClosed(Path root) {
        var failure = FAILED_CLOSES.get(root);
        return failure == null ? CompletableFuture.completedFuture(null) : CompletableFuture.failedFuture(failure);
    }

    WorldIoExecutor.Submission<Quarantine> submit(WorldIoExecutor io) {
        synchronized (RuntimeStorageRelease.class) {
            if (closeFailure != null) {
                return new WorldIoExecutor.Submission<>(false, CompletableFuture.failedFuture(closeFailure),
                    CompletableFuture.completedFuture(null));
            }
            return submitTracked(source.getParent(), io, PerformanceStage.DEFERRED_CLEANUP, this::closeAndQuarantine);
        }
    }

    static synchronized <T> WorldIoExecutor.Submission<T> submitTracked(Path runtimeRoot, WorldIoExecutor io,
            PerformanceStage stage, Callable<T> operation) {
        var work = io.submitTimed(stage, operation);
        if (!work.admitted()) return work;
        var root = runtimeRoot.toAbsolutePath().normalize();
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

    private Quarantine closeAndQuarantine() throws Exception {
        if (!storageClosed) {
            try (var ignored = PerformanceTimer.start(PerformanceStage.STORAGE_CLOSE)) {
                closeStorage.run();
            } catch (Exception failure) {
                synchronized (RuntimeStorageRelease.class) {
                    closeFailure = failure;
                    FAILED_CLOSES.putIfAbsent(source.getParent().toAbsolutePath().normalize(), failure);
                }
                throw failure;
            }
            storageClosed = true;
        }
        validateReleasePaths(source, quarantine);
        try {
            if (Files.notExists(quarantine.receipt(), LinkOption.NOFOLLOW_LINKS)) writeReceipt(STORAGE_CLOSED);
            DurableFiles.quarantine(source, quarantine.directory());
            writeReceipt(QUARANTINED);
        } catch (IOException failure) {
            // The lock is already released. Retry the same receipt and quarantine destination.
            throw new QuarantineFailure(source, failure);
        }
        return quarantine;
    }

    private static void validateReleasePaths(Path source, Quarantine quarantine) throws IOException {
        var target = quarantine.directory();
        if (Files.isSymbolicLink(source.getParent()) || Files.isSymbolicLink(source)
                || Files.isSymbolicLink(target.getParent()) || Files.isSymbolicLink(target) || Files.isSymbolicLink(quarantine.receipt())) {
            throw new IOException("Symbolic link in runtime cleanup paths: " + source + " or " + target);
        }
    }

    private void writeReceipt(String phase) throws IOException {
        var receipt = quarantine.receipt();
        DurableFiles.createDirectories(receipt.getParent());
        var temporary = Files.createTempFile(receipt.getParent(), "release-", ".tmp");
        try {
            Files.writeString(temporary, phase + source.getFileName(), StandardCharsets.UTF_8);
            DurableFiles.replace(temporary, receipt);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
