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
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

final class RuntimeStorageRelease {
    private static final Map<Path, Set<CompletableFuture<Void>>> WORKERS = new HashMap<>();

    private final Path source;
    private final Path target;
    private final Path receipt;
    private final WorldIoExecutor.ThrowingRunnable closeStorage;
    private boolean storageClosed;
    private boolean quarantined;

    RuntimeStorageRelease(Path source, Path trashRoot, WorldIoExecutor.ThrowingRunnable closeStorage) {
        this(source, trashRoot, UUID.randomUUID(), closeStorage);
    }

    private RuntimeStorageRelease(Path source, Path trashRoot, UUID operation, WorldIoExecutor.ThrowingRunnable closeStorage) {
        this.source = source;
        this.target = trashRoot.resolve(source.getFileName() + "-" + operation);
        this.receipt = trashRoot.resolve("release-" + operation + ".receipt");
        this.closeStorage = closeStorage;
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
                String prefix = "runtime-release-v1\nstorage-closed\n";
                if (!value.startsWith(prefix)) throw new IOException("Invalid runtime release receipt: " + receipt);
                String id = value.substring(prefix.length());
                if (!id.matches("[a-z0-9_.:-]{1,255}") || id.equals(".") || id.equals(".."))
                    throw new IOException("Invalid runtime identity in release receipt: " + receipt);
                var release = new RuntimeStorageRelease(runtimeRoot.resolve(id), trashRoot, operation, () -> {});
                if (!release.receipt.equals(receipt)) throw new IOException("Noncanonical runtime release receipt: " + receipt);
                release.storageClosed = true;
                release.clean();
            }
        }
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
            var root = source.getParent().toAbsolutePath().normalize();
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
                || Files.isSymbolicLink(target.getParent()) || Files.isSymbolicLink(target) || Files.isSymbolicLink(receipt)) {
            throw new IOException("Symbolic link in runtime cleanup paths: " + source + " or " + target);
        }
        if (Files.notExists(receipt, LinkOption.NOFOLLOW_LINKS)) writeReceipt();
        if (!quarantined) {
            DurableFiles.quarantine(source, target);
            quarantined = true;
        }
        try (var ignored = PerformanceTimer.start(PerformanceStage.RUNTIME_COPY_DELETION)) {
            FileTreeOps.deleteTree(target);
        }
        if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Quarantine still exists: " + target);
        Files.deleteIfExists(receipt);
        DurableFiles.forceDirectory(receipt.getParent());
        return null;
    }

    private void writeReceipt() throws IOException {
        DurableFiles.createDirectories(receipt.getParent());
        var temporary = Files.createTempFile(receipt.getParent(), "release-", ".tmp");
        try {
            Files.writeString(temporary, "runtime-release-v1\nstorage-closed\n" + source.getFileName());
            DurableFiles.replace(temporary, receipt);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
