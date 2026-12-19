package net.methanium.veiled.infrastructure.navigation.runtime;

import net.methanium.veiled.spatial.navigation.format.NavigationFormat;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import net.methanium.veiled.spatial.navigation.NavigationFragmentLayout;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactCodec;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationMetadata;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationFile.EncodedPages;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.minecraft.core.BlockPos;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationSourceLease;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;

public final class NavigationTransferData {
    public static final int FRAGMENT_BYTES = NavigationFormat.FRAGMENT_BYTES;
    public static final int PRELOAD_PAGE_BYTES = NavigationFormat.PRELOAD_PAGE_BYTES;
    private final NavigationSourceLease source;
    private final WorldIoExecutor worker;
    private final NavigationAccounting accounting;
    private final BiFunction<CompletableFuture<Void>, AutoCloseable, CompletableFuture<Void>> retireSource;

    public NavigationTransferData(NavigationSourceLease source, WorldIoExecutor worker, NavigationAccounting accounting) {
        this(source, worker, accounting, (finished, lease) ->
            DetachedStorageDrain.releaseAfterRetrying("Navigation transfer source", finished, lease).settled());
    }

    public NavigationTransferData(NavigationSourceLease source, WorldIoExecutor worker, NavigationAccounting accounting,
            BiFunction<CompletableFuture<Void>, AutoCloseable, CompletableFuture<Void>> retireSource) {
        this.source = source;
        this.worker = worker;
        this.accounting = accounting;
        this.retireSource = retireSource;
    }

    public NavigationMetadata metadata() { return source.metadata(); }
    public boolean paged() { return source.pagedFile() != null; }
    public boolean sharded() { return PagedNavigationFile.shardedPaths(metadata().formatVersion()); }
    public String pageHeader() { return java.util.HexFormat.of().formatHex(source.pagedFile().header()); }
    public int length() { return Math.toIntExact(metadata().encodedBytes()); }
    public boolean wholeAvailable() { return metadata().encodedBytes() <= NavigationArtifactCodec.MAX_BYTES; }
    public String hash() { return metadata().contentHash(); }
    public int fragments() { return Math.toIntExact(NavigationFragmentLayout.count(length(), FRAGMENT_BYTES)); }

    public static final class Fragment implements AutoCloseable {
        private final byte[] data;
        private final List<ShardedNavigationPage.Key> included;
        private final NavigationAccounting.Charge charge;

        private Fragment(EncodedPages pages, NavigationAccounting.Charge charge) {
            data = pages.bytes();
            included = pages.included();
            this.charge = charge;
        }

        public int length() { return data.length; }
        public List<ShardedNavigationPage.Key> included() { return included; }
        public byte[] bytes() { return data.clone(); }
        public byte[] fragment(int index) {
            int start = Math.toIntExact(NavigationFragmentLayout.offset(data.length, FRAGMENT_BYTES, index));
            int length = NavigationFragmentLayout.length(data.length, FRAGMENT_BYTES, index);
            return java.util.Arrays.copyOfRange(data, start, start + length);
        }
        @Override public void close() { charge.close(); }
    }

    public WorldIoExecutor.CancellableSubmission<Fragment> prefetch(int index) { return prefetch(index, 1); }

    public WorldIoExecutor.CancellableSubmission<Fragment> prefetch(int index, int count) {
        long offset = NavigationFragmentLayout.offset(length(), FRAGMENT_BYTES, index);
        int length = Math.toIntExact(Math.min(length() - offset, Math.multiplyExact(count, FRAGMENT_BYTES)));
        return prefetch((lease, cancellation) -> lease.read(offset, length));
    }

    public WorldIoExecutor.CancellableSubmission<Fragment> prefetchPreloadPage(long page) {
        long total = metadata().encodedBytes();
        long offset = NavigationFragmentLayout.offset(total, PRELOAD_PAGE_BYTES, page);
        int length = NavigationFragmentLayout.length(total, PRELOAD_PAGE_BYTES, page);
        return prefetch((lease, cancellation) -> lease.read(offset, length));
    }

    public WorldIoExecutor.CancellableSubmission<Fragment> prefetch(NavigationPageId page) {
        return prefetch((lease, cancellation) -> lease.pagedFile().transfer(page, cancellation::check));
    }

    public WorldIoExecutor.CancellableSubmission<Fragment> prefetch(ShardedNavigationPage.Key key, int batchBudget, BitSet delivered) {
        return prefetchPages((lease, cancellation) -> physical(lease, List.of(key)).transferBatch(key, batchBudget, delivered, cancellation::check));
    }

    public WorldIoExecutor.CancellableSubmission<Fragment> prefetchPhysical(ShardedNavigationPage.Key key) {
        return prefetch((lease, cancellation) -> lease.pagedFile().transfer(key, cancellation::check));
    }

    public WorldIoExecutor.CancellableSubmission<Fragment> prefetch(List<ShardedNavigationPage.Key> requested, int budget,
            BitSet delivered) {
        return prefetchPages((lease, cancellation) -> physical(lease, requested).transferRequested(requested, budget, delivered, cancellation::check));
    }

    private static ShardedNavigationFile physical(NavigationSourceLease lease, List<ShardedNavigationPage.Key> requested)
            throws java.io.IOException {
        var artifact = lease.pagedFile();
        var physical = artifact.sharded();
        if (physical == null) throw new InvalidNavigationArtifactException("Historical navigation has no sharded physical pages");
        for (var key : requested) PagedNavigationFile.requirePhysicalKey(key, artifact.identity().formatVersion());
        return physical;
    }

    public boolean hasPaths() {
        return paged() && source.pagedFile().hasPathCatalogue();
    }

    public WorldIoExecutor.CancellableSubmission<Fragment> prefetch(PathAssetKey key) {
        return prefetch((lease, cancellation) -> lease.pagedFile().transferPath(key, cancellation::check));
    }

    public WorldIoExecutor.CancellableSubmission<List<Set<BlockPos>>> prepareAccess(
            NavigationAccessSnapshot access, int partSize) {
        if (partSize <= 0) throw new IllegalArgumentException("Invalid navigation access part size");
        var cancellation = new IoCancellation();
        return worker.submitCancellable(() -> {
            cancellation.check();
            var positions = new ArrayList<>(access.blockedPositions());
            positions.sort((left, right) -> {
                cancellation.check();
                return left.compareTo(right);
            });
            var parts = new ArrayList<Set<BlockPos>>();
            for (int first = 0; first < positions.size();) {
                cancellation.check();
                int end = first + Math.min(partSize, positions.size() - first);
                parts.add(Set.copyOf(positions.subList(first, end)));
                first = end;
            }
            return parts.isEmpty() ? List.of(Set.of()) : List.copyOf(parts);
        }, cancellation::request);
    }

    @FunctionalInterface
    private interface ReadOperation {
        byte[] read(NavigationSourceLease lease, IoCancellation cancellation) throws java.io.IOException;
    }

    private WorldIoExecutor.CancellableSubmission<Fragment> prefetch(ReadOperation operation) {
        return prefetchPages((lease, cancellation) -> new EncodedPages(operation.read(lease, cancellation), List.of()));
    }

    @FunctionalInterface
    private interface PageReadOperation {
        EncodedPages read(NavigationSourceLease lease, IoCancellation cancellation) throws java.io.IOException;
    }

    private WorldIoExecutor.CancellableSubmission<Fragment> prefetchPages(PageReadOperation operation) {
        var cancellation = new IoCancellation();
        var lease = source.retain();
        var readerFinished = new CompletableFuture<Void>();
        var leaseRetired = retireSource.apply(readerFinished, lease);
        try {
            var work = worker.submitCancellableTimed(PerformanceStage.NAVIGATION_ARTIFACT_READ, () -> {
                cancellation.check();
                var pages = operation.read(lease, cancellation);
                cancellation.check();
                return new Fragment(pages, accounting.retain(NavigationAccounting.Kind.ENCODED_BYTES, pages.bytes().length));
            }, cancellation::request, Fragment::close);
            work.workerFinished().thenRun(() -> readerFinished.complete(null));
            return new TransferSubmission(work, CompletableFuture.allOf(work.cleanupFinished(), leaseRetired));
        } catch (RuntimeException | Error failure) {
            readerFinished.complete(null);
            throw failure;
        }
    }

    private record TransferSubmission(WorldIoExecutor.CancellableSubmission<Fragment> work, CompletableFuture<Void> cleanup)
            implements WorldIoExecutor.CancellableSubmission<Fragment> {
        @Override public boolean admitted() { return work.admitted(); }
        @Override public CompletableFuture<Fragment> completion() { return work.completion(); }
        @Override public CompletableFuture<Void> workerFinished() { return work.workerFinished(); }
        @Override public CompletableFuture<Void> cleanupFinished() { return cleanup.copy(); }
        @Override public void cancel() { work.cancel(); }
    }
}
