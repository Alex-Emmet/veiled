package net.methanium.veiled.client.navigation;

import java.io.IOException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationFragmentAssembler;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationFragmentLayout;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferAddress;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphFragmentPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphRequestPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;

final class ClientPagedPreload implements AutoCloseable {
    private final NavigationManifestPayload manifest;
    private final ClientPagedDownload download;
    private final NavigationAccounting accounting;
    private final WorldIoExecutor worker;
    private final long started = System.nanoTime();
    private WorldIoExecutor.CancellableSubmission<PagedNavigationFile> work;
    private NavigationFragmentAssembler incoming;
    private volatile PagedNavigationFile file;
    private long page;
    private int deadline, attempts;
    private boolean writing, stopped;

    ClientPagedPreload(NavigationManifestPayload manifest, ClientNavigationCache cache, NavigationAccounting accounting,
            WorldIoExecutor worker, byte[] header) {
        this.manifest = manifest;
        download = new ClientPagedDownload(cache, manifest.hash(), header, manifest.length());
        this.accounting = accounting;
        this.worker = worker;
        var cancellation = new IoCancellation();
        work = worker.submitCancellable(() -> cache.loadPaged(manifest.hash(), header, manifest.length(), cancellation),
            cancellation::request, ClientPagedPreload::closeFile);
    }

    PagedNavigationFile file() { return file; }

    boolean tick(int tick) {
        if (file != null || stopped) return false;
        if (work != null) {
            if (!work.workerFinished().isDone()) return false;
            try {
                file = work.completion().join();
                if (writing) {
                    page++;
                    attempts = 0;
                    deadline = tick;
                }
            } catch (CancellationException | CompletionException failure) {
                Veiled.LOGGER.debug("Navigation preload unavailable", failure.getCause());
                if (writing) {
                    stopped = true;
                    closeDownload();
                }
            } finally {
                work = null;
                writing = false;
            }
            if (file != null) {
                PerformanceRegistry.shared.recordWall(PerformanceStage.NAVIGATION_MAP_PRELOAD, System.nanoTime() - started);
                return true;
            }
        }
        if (stopped || tick < deadline) return false;
        if (incoming != null) incoming.close();
        incoming = null;
        if (attempts >= 2) {
            stopped = true;
            closeDownload();
            return false;
        }

        attempts++;
        deadline = tick + ClientNavigationDownloads.RETRY_COOLDOWN_TICKS;
        try {
            int length = download.pageLength(page);
            int fragments = Math.toIntExact(NavigationFragmentLayout.count(length, NavigationTransferData.FRAGMENT_BYTES));
            incoming = new NavigationFragmentAssembler(length, fragments, accounting);
            ClientPlayNetworking.send(new NavigationGraphRequestPayload(manifest.matchId(), manifest.contextSequence(),
                manifest.hash(), NavigationTransferAddress.preload(page)));
        } catch (IOException | RuntimeException failure) {
            if (incoming != null) incoming.close();
            incoming = null;
            Veiled.LOGGER.debug("Navigation preload request failed", failure);
        }
        return false;
    }

    void fragment(NavigationGraphFragmentPayload payload, int tick) {
        if (incoming == null || payload.address().preloadPage() != page || payload.length() != download.pageLength(page)) return;
        deadline = tick + ClientNavigationDownloads.RETRY_COOLDOWN_TICKS;
        try {
            if (!incoming.accept(payload.index(), payload.bytes())) return;
        } catch (IllegalArgumentException malformed) {
            incoming.close();
            incoming = null;
            Veiled.LOGGER.debug("Navigation preload fragment rejected", malformed);
            return;
        }

        var complete = incoming;
        incoming = null;
        var cancellation = new IoCancellation();
        long completedPage = page;
        work = worker.submitCancellable(() -> {
            try (var bytes = complete.finish()) {
                return download.append(completedPage, bytes, cancellation);
            }
        }, cancellation::request, ClientPagedPreload::closeFile);
        writing = work.admitted();
        if (!writing) deadline = tick + 1;
        work.workerFinished().whenComplete((ignored, failure) -> complete.close());
    }

    private static void closeFile(PagedNavigationFile file) {
        if (file == null) return;
        try { file.close(); }
        catch (IOException failure) { Veiled.LOGGER.warn("Navigation preload close failed", failure); }
    }

    private void closeDownload() {
        try { download.close(); }
        catch (IOException failure) { Veiled.LOGGER.debug("Navigation preload staging cleanup failed", failure); }
    }

    @Override public void close() {
        if (incoming != null) incoming.close();
        if (work != null) {
            work.cancel();
            work.completion().thenAccept(ClientPagedPreload::closeFile);
            work.workerFinished().thenRun(this::closeDownload);
        } else closeDownload();
        closeFile(file);
        file = null;
    }
}
