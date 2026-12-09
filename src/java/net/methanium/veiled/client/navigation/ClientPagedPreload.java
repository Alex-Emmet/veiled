package net.methanium.veiled.client.navigation;

import java.io.IOException;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationFragmentAssembler;
import net.methanium.veiled.infrastructure.navigation.search.NavigationWorkLeases;
import net.methanium.veiled.spatial.navigation.NavigationFragmentLayout;
import net.methanium.veiled.spatial.navigation.NavigationTransferAddress;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAssetException;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphFragmentPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphRequestPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;

final class ClientPagedPreload {
    private enum State { PRELOADING, RETIRING_READER, REOPENING, RECOVERED, NETWORK_ONLY, CLOSED }

    private record Opening(WorldIoExecutor.CancellableSubmission<ClientNavigationReader> work,
            AtomicReference<CompletableFuture<Void>> discarded) {
        CompletableFuture<Void> retire() {
            work.cancel();
            var published = work.completion().handle((reader, failure) -> reader == null
                ? CompletableFuture.<Void>completedFuture(null) : reader.retire()).thenCompose(receipt -> receipt);
            return CompletableFuture.allOf(published, work.cleanupFinished(),
                work.workerFinished().thenCompose(ignored -> discarded.get()));
        }
    }
    private final NavigationManifestPayload manifest;
    private final ClientNavigationCache cache;
    private final byte[] header;
    private final ClientPagedDownload download;
    private final ClientNavigationRetirement.CleanupReceipt downloadCleanup;
    private final NavigationAccounting accounting;
    private final WorldIoExecutor worker;
    private final long started = System.nanoTime();
    private Opening opening;
    private CompletableFuture<Void> closedReader = CompletableFuture.completedFuture(null);
    private CompletableFuture<Void> settled;
    private NavigationFragmentAssembler incoming;
    private volatile ClientNavigationReader reader;
    private final AtomicReference<ClientNavigationReader> failedReader = new AtomicReference<>();
    private State state = State.PRELOADING;
    private long page, attempt;
    private int deadline, attempts;
    private boolean writing;

    ClientPagedPreload(NavigationManifestPayload manifest, ClientNavigationCache cache, NavigationAccounting accounting,
            WorldIoExecutor worker, byte[] header) {
        this.manifest = manifest;
        this.cache = cache;
        this.header = header.clone();
        download = new ClientPagedDownload(cache, manifest.hash(), this.header, manifest.length());
        downloadCleanup = new ClientNavigationRetirement.CleanupReceipt("Navigation preload staging",
            new NavigationWorkLeases(download::close)::retire);
        this.accounting = accounting;
        this.worker = worker;
        var cancellation = new IoCancellation();
        opening = open(() -> {
            var cached = cache.loadPaged(manifest.hash(), this.header, manifest.length(), cancellation);
            if (cached == null) download.admit(cancellation);
            return cached;
        }, cancellation);
    }

    boolean preloaded() { return reader != null; }

    ClientNavigationReader.Read retainReader() {
        var current = reader;
        return current == null ? null : current.retain();
    }

    boolean owns(ClientNavigationReader.Read read) { return reader == read.owner(); }

    IOException readerFailed(ClientNavigationReader.Read read, IOException failure) {
        failedReader.updateAndGet(previous -> reader == read.owner() ? read.owner() : previous);
        return new NavigationAssetException(NavigationAssetException.Kind.TRANSIENT_TRANSFER,
            "Local navigation reader closed", failure);
    }

    boolean tick(int tick) {
        var failed = failedReader.getAndSet(null);
        if (failed != null && failed == reader) {
            reader = null;
            closedReader = failed.retire();
            state = state == State.RECOVERED ? State.NETWORK_ONLY : State.RETIRING_READER;
            return true;
        }
        if (reader != null || state == State.NETWORK_ONLY || state == State.CLOSED) return false;
        if (state == State.RETIRING_READER) {
            if (!closedReader.isDone()) return false;
            if (!closedReader.isCompletedExceptionally()) {
                var cancellation = new IoCancellation();
                opening = open(() -> cache.reopenPaged(manifest.hash(), header, manifest.length(), cancellation), cancellation);
                if (opening.work().admitted()) {
                    state = State.REOPENING;
                    return false;
                }
                opening = null;
            }
            state = State.NETWORK_ONLY;
            return true;
        }
        if (opening != null) {
            if (!opening.work().workerFinished().isDone()) return false;
            try {
                reader = opening.work().completion().join();
                if (writing) {
                    page++;
                    attempts = 0;
                    deadline = tick;
                }
            } catch (CancellationException | CompletionException failure) {
                Veiled.LOGGER.debug("Navigation preload unavailable", failure.getCause());
                if (writing) {
                    state = State.NETWORK_ONLY;
                    downloadCleanup.start();
                }
            } finally {
                opening = null;
                writing = false;
            }
            if (state == State.REOPENING) {
                state = reader == null ? State.NETWORK_ONLY : State.RECOVERED;
                return true;
            }
            if (reader != null) {
                downloadCleanup.start();
                PerformanceRegistry.shared.recordWall(PerformanceStage.NAVIGATION_MAP_PRELOAD, System.nanoTime() - started);
                return true;
            }
            if (!download.admitted()) {
                state = State.NETWORK_ONLY;
                return true;
            }
        }
        if (state != State.PRELOADING || tick < deadline) return false;
        if (incoming != null) incoming.close();
        incoming = null;
        if (attempts >= 2) {
            state = State.NETWORK_ONLY;
            downloadCleanup.start();
            return false;
        }

        attempts++;
        attempt++;
        deadline = tick + ClientNavigationDownloads.RETRY_COOLDOWN_TICKS;
        try {
            int length = download.pageLength(page);
            int fragments = Math.toIntExact(NavigationFragmentLayout.count(length, NavigationTransferData.FRAGMENT_BYTES));
            incoming = new NavigationFragmentAssembler(length, fragments, accounting);
            ClientPlayNetworking.send(new NavigationGraphRequestPayload(manifest.matchId(), manifest.contextSequence(),
                manifest.hash(), NavigationTransferAddress.preload(page).withAttempt(attempt)));
        } catch (IOException | RuntimeException failure) {
            if (incoming != null) incoming.close();
            incoming = null;
            Veiled.LOGGER.debug("Navigation preload request failed", failure);
        }
        return false;
    }

    void fragment(NavigationGraphFragmentPayload payload, int tick) {
        if (incoming == null || payload.address().preloadPage() != page || payload.address().attempt() != attempt
                || payload.length() != download.pageLength(page)) return;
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
        opening = open(() -> {
            try (var bytes = complete.finish()) {
                return download.append(completedPage, bytes, cancellation);
            }
        }, cancellation);
        writing = opening.work().admitted();
        if (!writing) deadline = tick + 1;
        opening.work().workerFinished().whenComplete((ignored, failure) -> complete.close());
    }

    // The server refused before reading, so retry shortly without spending an attempt.
    void refused(NavigationTransferAddress address, int tick) {
        if (incoming == null || address.preloadPage() != page || address.attempt() != attempt) return;
        incoming.close();
        incoming = null;
        attempts--;
        deadline = tick + ClientNavigationDownloads.REFUSAL_RETRY_TICKS;
    }

    void readFailed(NavigationTransferAddress address, boolean retryable, int tick) {
        if (incoming == null || address.preloadPage() != page || address.attempt() != attempt) return;
        incoming.close();
        incoming = null;
        if (retryable) {
            deadline = tick + 20;
        } else {
            state = State.NETWORK_ONLY;
            downloadCleanup.start();
        }
    }

    private Opening open(Callable<ClientNavigationReader> load, IoCancellation cancellation) {
        var discarded = new AtomicReference<>(CompletableFuture.<Void>completedFuture(null));
        var submission = worker.submitCancellable(load, cancellation::request, value -> {
            if (value != null) discarded.set(value.retire());
        });
        return new Opening(submission, discarded);
    }

    CompletableFuture<Void> retire() {
        if (settled != null) return settled.copy();
        state = State.CLOSED;
        if (incoming != null) incoming.close();
        var current = reader;
        reader = null;
        var pending = opening;
        opening = null;
        var closedOpening = pending == null ? CompletableFuture.<Void>completedFuture(null) : pending.retire();
        settled = CompletableFuture.allOf(closedReader, closedOpening,
            current == null ? CompletableFuture.completedFuture(null) : current.retire())
            .thenCompose(ignored -> downloadCleanup.start());
        return settled.copy();
    }
}
