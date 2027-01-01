package net.methanium.veiled.infrastructure.navigation.runtime;

import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.direction.DirectionTable;
import net.methanium.veiled.infrastructure.navigation.direction.PieceBytes;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationMetadata;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationSourceLease;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;

/** Reads the pieces of one published map for its players. */
public final class NavigationTransferData {
    private final NavigationSourceLease source;
    private final WorldIoExecutor worker;
    private final BiFunction<CompletableFuture<Void>, AutoCloseable, CompletableFuture<Void>> retireSource;
    private final DirectionTable table;
    private final byte[] tableBytes;
    private final String hash;

    public NavigationTransferData(NavigationSourceLease source, WorldIoExecutor worker) {
        this(source, worker, (finished, lease) ->
            DetachedStorageDrain.releaseAfterRetrying("Navigation transfer source", finished, lease).settled());
    }

    public NavigationTransferData(NavigationSourceLease source, WorldIoExecutor worker,
            BiFunction<CompletableFuture<Void>, AutoCloseable, CompletableFuture<Void>> retireSource) {
        this.source = source;
        this.worker = worker;
        this.retireSource = retireSource;
        table = source.directions().table();
        tableBytes = source.directions().tableBytes();
        hash = PieceBytes.hash(tableBytes);
    }

    public NavigationMetadata metadata() { return source.metadata(); }
    public DirectionTable table() { return table; }
    public byte[] tableBytes() { return tableBytes.clone(); }
    /** The identity of the direction table, which names every piece by its own hash. */
    public String hash() { return hash; }
    public int length() { return tableBytes.length; }
    public long residentBytes() { return tableBytes.length + 160L * table.pieces().size() + 256L * table.destinations().size(); }

    public WorldIoExecutor.CancellableSubmission<byte[]> read(int piece) {
        var cancellation = new IoCancellation();
        var lease = source.retain();
        var readerFinished = new CompletableFuture<Void>();
        var leaseRetired = retireSource.apply(readerFinished, lease);
        try {
            var work = worker.submitCancellableTimed(PerformanceStage.NAVIGATION_ARTIFACT_READ, () -> {
                cancellation.check();
                return lease.directions().read(piece);
            }, cancellation::request, ignored -> {});
            work.workerFinished().thenRun(() -> readerFinished.complete(null));
            return new TransferSubmission(work, CompletableFuture.allOf(work.cleanupFinished(), leaseRetired));
        } catch (RuntimeException | Error failure) {
            readerFinished.complete(null);
            throw failure;
        }
    }

    private record TransferSubmission(WorldIoExecutor.CancellableSubmission<byte[]> work, CompletableFuture<Void> cleanup)
            implements WorldIoExecutor.CancellableSubmission<byte[]> {
        @Override public boolean admitted() { return work.admitted(); }
        @Override public CompletableFuture<byte[]> completion() { return work.completion(); }
        @Override public CompletableFuture<Void> workerFinished() { return work.workerFinished(); }
        @Override public CompletableFuture<Void> cleanupFinished() { return cleanup.copy(); }
        @Override public void cancel() { work.cancel(); }
    }
}
