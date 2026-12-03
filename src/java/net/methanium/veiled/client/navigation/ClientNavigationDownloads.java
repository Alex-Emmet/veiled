package net.methanium.veiled.client.navigation;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Function;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationFragmentAssembler;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationFragmentLayout;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferAddress;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAssetException;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphFragmentPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphRequestPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;

final class ClientNavigationDownloads<K, T> implements AutoCloseable {
    private static final int RETRY_TICKS = 400;
    static final int RETRY_COOLDOWN_TICKS = RETRY_TICKS;
    private static final int MAX_ATTEMPTS = 3;

    @FunctionalInterface
    interface Decoder<K, T> {
        T decode(K key, byte[] bytes, Runnable checkpoint) throws IOException;
    }

    private static final class Request<T> {
        final long started = System.nanoTime();
        int attempts, deadline, length;
        long attempt;
        NavigationFragmentAssembler assembler;
        WorldIoExecutor.CancellableSubmission<T> decode;

        void releaseAssembly() {
            if (assembler != null) assembler.close();
            assembler = null;
        }

        void cancel() {
            releaseAssembly();
            if (decode != null) decode.cancel();
        }
    }

    private record Completion<K, T>(K key, Request<T> request, T value, Throwable error) {}

    private final NavigationManifestPayload manifest;
    private final NavigationAccounting accounting;
    private final WorldIoExecutor worker;
    private final int capacity;
    private final PerformanceStage stage;
    private final PerformanceCounter requests;
    private final Function<K, NavigationTransferAddress> address;
    private final Decoder<K, T> decoder;
    private final Consumer<T> release;
    private final Runnable decoded;
    private final LinkedHashMap<K, Request<T>> outstanding = new LinkedHashMap<>();
    private final ArrayDeque<Completion<K, T>> completed = new ArrayDeque<>();
    private long nextAttempt;
    private boolean closed;

    ClientNavigationDownloads(NavigationManifestPayload manifest, NavigationAccounting accounting, WorldIoExecutor worker,
            int capacity, PerformanceStage stage, PerformanceCounter requests, Function<K, NavigationTransferAddress> address,
            Decoder<K, T> decoder, Consumer<T> release, Runnable decoded) {
        this.manifest = manifest;
        this.accounting = accounting;
        this.worker = worker;
        this.capacity = capacity;
        this.stage = stage;
        this.requests = requests;
        this.address = address;
        this.decoder = decoder;
        this.release = release;
        this.decoded = decoded;
    }

    synchronized boolean pending(Predicate<K> matches) {
        return outstanding.keySet().stream().anyMatch(matches);
    }

    synchronized void request(Set<K> keys, int tick, Predicate<K> cached, BiConsumer<K, Throwable> failed) {
        if (closed) return;
        for (var key : keys) {
            if (outstanding.size() == capacity) return;
            if (outstanding.containsKey(key) || cached.test(key)) continue;
            var request = new Request<T>();
            outstanding.put(key, request);
            PerformanceRegistry.shared.add(requests, 1);
            send(key, request, tick, failed);
        }
    }

    synchronized void tick(int tick, BiConsumer<K, T> installed, BiConsumer<K, Throwable> failed) {
        installDecoded(tick, installed, failed);
        for (var entry : List.copyOf(outstanding.entrySet())) {
            var request = entry.getValue();
            if (request.decode != null || tick < request.deadline) continue;
            request.releaseAssembly();
            if (request.attempts >= MAX_ATTEMPTS) {
                var failure = new NavigationAssetException(NavigationAssetException.Kind.TRANSIENT_TRANSFER,
                    "Navigation asset transfer exhausted its retries", null);
                fail(entry.getKey(), failure, failed);
            } else {
                PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_PAGE_TRANSFER_RETRIES, 1);
                send(entry.getKey(), request, tick, failed);
            }
        }
    }

    synchronized void installDecoded(int tick, BiConsumer<K, T> installed, BiConsumer<K, Throwable> failed) {
        while (!completed.isEmpty()) {
            var outcome = completed.removeFirst();
            var request = outcome.request();
            if (outstanding.get(outcome.key()) != request) {
                discard(outcome.value());
                continue;
            }
            request.decode = null;
            if (outcome.error() instanceof RejectedExecutionException) {
                request.attempts--;
                request.deadline = tick + 20;
            } else if (outcome.error() != null) {
                fail(outcome.key(), outcome.error(), failed);
            } else {
                outstanding.remove(outcome.key());
                installed.accept(outcome.key(), outcome.value());
                PerformanceRegistry.shared.recordWall(stage, System.nanoTime() - request.started);
            }
        }
    }

    private void send(K key, Request<T> request, int tick, BiConsumer<K, Throwable> failed) {
        request.attempts++;
        request.attempt = ++nextAttempt;
        request.deadline = tick + RETRY_TICKS;
        try {
            ClientPlayNetworking.send(new NavigationGraphRequestPayload(manifest.matchId(), manifest.contextSequence(),
                manifest.hash(), address.apply(key).withAttempt(request.attempt)));
        } catch (RuntimeException failure) {
            fail(key, failure, failed);
        }
    }

    synchronized void fragment(K key, NavigationGraphFragmentPayload payload, int tick, BiConsumer<K, Throwable> failed) {
        var request = outstanding.get(key);
        if (request == null || request.decode != null || request.attempt != payload.address().attempt()) return;
        try {
            if (request.assembler == null) {
                request.length = payload.length();
                int fragments = Math.toIntExact(NavigationFragmentLayout.count(request.length, NavigationTransferData.FRAGMENT_BYTES));
                request.assembler = new NavigationFragmentAssembler(request.length, fragments, accounting);
            }
            if (request.length != payload.length()) throw new InvalidNavigationArtifactException("Navigation asset length changed during transfer");
            request.deadline = tick + RETRY_TICKS;
            if (!request.assembler.accept(payload.index(), payload.bytes())) return;
            submit(key, request);
        } catch (IOException | IllegalArgumentException failure) {
            fail(key, failure, failed);
        }
    }

    synchronized void readFailed(K key, long attempt, NavigationAssetException failure, int tick, BiConsumer<K, Throwable> failed) {
        var request = outstanding.get(key);
        if (request == null || request.decode != null || request.attempt != attempt) return;
        if (NavigationAssetException.retryable(failure)) {
            if (request.attempts < MAX_ATTEMPTS) {
                request.releaseAssembly();
                request.deadline = tick + 20;
                return;
            }
            failure = new NavigationAssetException(NavigationAssetException.Kind.READ_UNAVAILABLE,
                "Server could not read the navigation asset after three attempts", failure);
        }
        fail(key, failure, failed);
        decoded.run();
    }

    private void submit(K key, Request<T> request) {
        var assembler = request.assembler;
        request.assembler = null;
        var cancellation = new IoCancellation();
        long submitted = System.nanoTime();
        var work = worker.submitCancellable(() -> {
            PerformanceRegistry.shared.recordQueueWait(stage, System.nanoTime() - submitted);
            try (var ignored = PerformanceTimer.start(stage); var encoded = assembler.finish()) {
                return decoder.decode(key, encoded.copy(0, encoded.length()), cancellation::check);
            }
        }, cancellation::request, release);
        request.decode = work;
        work.cleanupFinished().whenComplete((ignored, failure) -> {
            if (failure != null) Veiled.LOGGER.warn("Navigation asset cleanup failed", failure);
        });
        work.workerFinished().whenComplete((ignored, failure) -> {
            assembler.close();
            work.completion().whenComplete((value, error) -> publish(new Completion<>(key, request, value, error)));
        });
    }

    private void publish(Completion<K, T> completion) {
        synchronized (this) {
            if (closed || outstanding.get(completion.key()) != completion.request()) {
                discard(completion.value());
                return;
            }
            completed.addLast(completion);
        }
        decoded.run();
    }

    private void fail(K key, Throwable failure, BiConsumer<K, Throwable> failed) {
        var request = outstanding.remove(key);
        if (request != null) request.cancel();
        failed.accept(key, failure);
    }

    private void discard(T value) {
        if (value != null) release.accept(value);
    }

    synchronized void cancelRequests() {
        var requests = List.copyOf(outstanding.values());
        outstanding.clear();
        requests.forEach(Request::cancel);
        for (var item : completed) discard(item.value());
        completed.clear();
    }

    @Override public synchronized void close() {
        closed = true;
        cancelRequests();
    }
}
