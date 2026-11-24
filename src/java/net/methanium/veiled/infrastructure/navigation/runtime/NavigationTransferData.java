package net.methanium.veiled.infrastructure.navigation.runtime;

import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationMetadata;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationSourceLease;

public final class NavigationTransferData {
    public static final int FRAGMENT_BYTES = 16384;
    private final NavigationSourceLease source;
    private final WorldIoExecutor worker;
    private final NavigationAccounting accounting;

    public NavigationTransferData(NavigationSourceLease source, WorldIoExecutor worker, NavigationAccounting accounting) {
        this.source = source;
        this.worker = worker;
        this.accounting = accounting;
    }

    public NavigationMetadata metadata() { return source.metadata(); }
    public boolean paged() { return source.pagedFile() != null; }
    public boolean sharded() { return metadata().formatVersion() == PagedNavigationFile.SHARDED_ROUTED_FORMAT; }
    public String pageHeader() { return java.util.HexFormat.of().formatHex(source.pagedFile().header()); }
    public int length() { return Math.toIntExact(metadata().encodedBytes()); }
    public String hash() { return metadata().contentHash(); }
    public int fragments() { return Math.toIntExact(NavigationFragmentLayout.count(length(), FRAGMENT_BYTES)); }

    public static final class Fragment implements AutoCloseable {
        private final byte[] data;
        private final NavigationAccounting.Charge charge;

        private Fragment(byte[] data, NavigationAccounting.Charge charge) {
            this.data = data;
            this.charge = charge;
        }

        public int length() { return data.length; }
        public byte[] bytes() { return data.clone(); }
        public byte[] fragment(int index) {
            int start = Math.toIntExact(NavigationFragmentLayout.offset(data.length, FRAGMENT_BYTES, index));
            int length = NavigationFragmentLayout.length(data.length, FRAGMENT_BYTES, index);
            return java.util.Arrays.copyOfRange(data, start, start + length);
        }
        @Override public void close() { charge.close(); }
    }

    public WorldIoExecutor.CancellableSubmission<Fragment> prefetch(int index) {
        long offset = NavigationFragmentLayout.offset(length(), FRAGMENT_BYTES, index);
        int length = NavigationFragmentLayout.length(length(), FRAGMENT_BYTES, index);
        return prefetch((lease, cancellation) -> lease.read(offset, length));
    }

    public WorldIoExecutor.CancellableSubmission<Fragment> prefetch(NavigationPageId page) {
        return prefetch((lease, cancellation) -> lease.pagedFile().transfer(page, cancellation::check));
    }

    public WorldIoExecutor.CancellableSubmission<Fragment> prefetch(ShardedNavigationPage.Key key, int batchBudget) {
        return prefetch((lease, cancellation) -> lease.pagedFile().transferBatch(key, batchBudget, cancellation::check));
    }

    public boolean hasPaths() {
        return paged() && source.pagedFile().hasPathCatalogue();
    }

    public WorldIoExecutor.CancellableSubmission<Fragment> prefetch(PathAssetKey key) {
        return prefetch((lease, cancellation) -> lease.pagedFile().transferPath(key, cancellation::check));
    }

    @FunctionalInterface
    private interface ReadOperation {
        byte[] read(NavigationSourceLease lease, IoCancellation cancellation) throws java.io.IOException;
    }

    private WorldIoExecutor.CancellableSubmission<Fragment> prefetch(ReadOperation operation) {
        var cancellation = new IoCancellation();
        var lease = source.retain();
        try {
            var work = worker.submitCancellable(() -> PerformanceTimer.measure(PerformanceStage.NAVIGATION_ARTIFACT_READ, () -> {
                cancellation.check();
                var bytes = operation.read(lease, cancellation);
                cancellation.check();
                return new Fragment(bytes, accounting.retain(NavigationAccounting.Kind.ENCODED_BYTES, bytes.length));
            }), cancellation::request, Fragment::close);
            work.cleanupFinished().whenComplete((ignored, failure) -> {
                if (failure != null) System.getLogger(NavigationTransferData.class.getName()).log(
                    System.Logger.Level.WARNING, "Navigation fragment cleanup failed", failure);
            });
            work.workerFinished().whenComplete((ignored, failure) -> lease.close());
            return work;
        } catch (Throwable failure) {
            lease.close();
            throw failure;
        }
    }
}
