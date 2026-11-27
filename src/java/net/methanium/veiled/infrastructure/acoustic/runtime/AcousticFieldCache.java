package net.methanium.veiled.infrastructure.acoustic.runtime;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Predicate;
import net.methanium.veiled.debug.performance.PerformanceGauge;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticPagesPending;
import net.minecraft.core.BlockPos;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldKey;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldRequest;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldResult;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldScheduler;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticDistanceField;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticPathfinder;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticTraversal;

final class AcousticFieldCache {
    private static final long CACHE_BYTES = 32L * 1024 * 1024;
    private final long optionalLimit;
    private final AcousticSearchMode searchMode;
    private final String metricOwner = java.util.UUID.randomUUID().toString();
    private final IndexedAcousticPathfinder pathfinder = new IndexedAcousticPathfinder();
    private final AcousticFieldScheduler scheduler;
    private final Map<AcousticFieldKey, IndexedAcousticDistanceField> activeFields = new HashMap<>();
    private final Map<AcousticFieldKey, IndexedAcousticDistanceField> optionalFields = new java.util.LinkedHashMap<>(16, .75f, true);
    private Map<AcousticFieldKey, AcousticFieldRequest> wanted = Map.of();
    private long generation, revision, bytes;
    private boolean released;
    private long requests, hits, misses, evictions, visitedCells;

    AcousticFieldCache(AcousticSearchMode searchMode, Executor worker) {
        this(searchMode, worker, CACHE_BYTES);
    }

    AcousticFieldCache(AcousticSearchMode searchMode, Executor worker, long optionalLimit) {
        this.searchMode = searchMode;
        this.optionalLimit = optionalLimit;
        scheduler = searchMode == AcousticSearchMode.ASYNCHRONOUS_INDEXED ? new AcousticFieldScheduler(worker,
            this::ready, failure -> net.methanium.veiled.Veiled.LOGGER.debug("Acoustic field search unavailable", failure)) : null;
    }

    AcousticFieldKey key(AcousticLocation location, AcousticMode mode, AcousticListeningProfile profile, long revision) {
        return new AcousticFieldKey(location.pos(), location.medium(), mode, profile, generation, revision);
    }

    void invalidate(boolean clearFields, boolean geometryChanged) {
        if (geometryChanged) generation++;
        wanted = Map.of();
        if (scheduler != null) scheduler.cancelPending();
        if (clearFields) {
            optionalFields.clear();
            bytes = 0;
        } else {
            activeFields.forEach(this::retainOptional);
        }
        activeFields.clear();
    }

    AcousticFieldRequest request(AcousticFieldKey key, IndexedAcousticTraversal traversal, Set<BlockPos> listenerCells) {
        return new AcousticFieldRequest(key, traversal, listenerCells, optionalLimit);
    }

    static Set<BlockPos> listenerCells(Map<UUID, AcousticLocation> locations, Predicate<UUID> listener) {
        var cells = new HashSet<BlockPos>();
        locations.forEach((id, location) -> {
            if (listener.test(id)) cells.add(location.pos());
        });
        return Set.copyOf(cells);
    }

    Map<AcousticFieldKey, IndexedAcousticDistanceField> plan(java.util.Collection<AcousticFieldRequest> requests, long revision) {
        var byKey = new HashMap<AcousticFieldKey, AcousticFieldRequest>();
        for (var request : requests) {
            if (request.key().geometryGeneration() != generation || request.key().portalRevision() != revision
                    || request.traversal().portalRevision() != revision)
                throw new IllegalArgumentException("Stale acoustic plan");
            if (!request.traversal().contains(request.key().source()))
                throw new IllegalArgumentException("Invalid acoustic source position");
            byKey.merge(request.key(), request, (first, second) -> {
                if (first.listenerCells().equals(second.listenerCells())) return first;

                var listeners = new HashSet<>(first.listenerCells());
                listeners.addAll(second.listenerCells());
                return request(first.key(), first.traversal(), listeners);
            });
        }
        this.revision = revision;
        var current = byKey.keySet();
        wanted = Map.copyOf(byKey);
        var retired = activeFields.entrySet().iterator();
        while (retired.hasNext()) {
            var entry = retired.next();
            var request = wanted.get(entry.getKey());
            if (request != null && entry.getValue().covers(request.listenerCells())
                    && entry.getValue().current(request.traversal())) continue;
            retainOptional(entry.getKey(), entry.getValue());
            retired.remove();
        }
        if (scheduler != null) {
            scheduler.retainOnly(current);
            scheduler.drainCompleted();
        }
        boolean admitMissing = true;
        for (var key : current.stream().sorted(java.util.Comparator.comparing(AcousticFieldKey::source)
                .thenComparing(AcousticFieldKey::medium).thenComparing(AcousticFieldKey::profile)
                .thenComparing(AcousticFieldKey::mode).thenComparingInt(AcousticFieldKey::maxCost)).toList()) {
            this.requests++;
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_SEARCH_REQUESTS, 1);
            var request = byKey.get(key);
            var field = activeFields.get(key);
            if (field == null) {
                field = optionalFields.remove(key);
                if (field != null) bytes -= field.estimatedBytes();
            }
            if (field != null && (!field.covers(request.listenerCells()) || !field.current(request.traversal()))) field = null;
            if (field == null) field = compatible(request);
            if (field != null) {
                hits++;
                net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                    net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_CACHE_HITS, 1);
            } else {
                misses++;
                net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                    net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_CACHE_MISSES, 1);
                if (scheduler != null) {
                    admitMissing = admitMissing && scheduler.request(request);
                    continue;
                }
                try {
                    field = pathfinder.search(request);
                } catch (AcousticPagesPending pending) {
                    continue;
                }
                recordSearch(field);
            }
            activeFields.put(key, field);
        }
        return Map.copyOf(activeFields);
    }

    IndexedAcousticDistanceField get(AcousticFieldKey key) { return activeFields.get(key); }
    long activeBytes() { return activeFields.values().stream().mapToLong(IndexedAcousticDistanceField::estimatedBytes).sum(); }
    long completionBytes() { return scheduler == null ? 0 : scheduler.completionBytes(); }
    void reportRetention() {
        PerformanceRegistry.shared.gauge(PerformanceGauge.ACOUSTIC_ACTIVE_FIELD_BYTES, metricOwner, activeBytes());
        PerformanceRegistry.shared.gauge(PerformanceGauge.ACOUSTIC_COMPLETION_FIELD_BYTES, metricOwner, completionBytes());
        PerformanceRegistry.shared.gauge(PerformanceGauge.ACOUSTIC_OPTIONAL_FIELD_BYTES, metricOwner, bytes);
    }

    CompletableFuture<Void> workersFinished() {
        return scheduler == null ? CompletableFuture.completedFuture(null) : scheduler.workersFinished();
    }
    String diagnostics() { return "requests=" + requests + ", hits=" + hits + ", misses=" + misses
        + ", evictions=" + evictions + ", visitedCells=" + visitedCells + ", optionalBytes=" + bytes
        + ", activeBytes=" + activeBytes() + ", completionBytes=" + completionBytes()
        + ", pending=" + (scheduler == null ? 0 : scheduler.pendingCount()) + ", mode=" + searchMode; }

    void release() {
        released = true;
        wanted = Map.of();
        if (scheduler != null) scheduler.release();
        activeFields.clear();
        optionalFields.clear();
        bytes = 0;
        reportRetention();
    }

    private void ready(AcousticFieldResult result) {
        var key = result.key();
        var request = wanted.get(key);
        recordSearch(result.field());
        if (released || key.geometryGeneration() != generation || key.portalRevision() != revision
                || request == null || !result.field().covers(request.listenerCells())
                || !result.field().current(request.traversal())) return;
        activeFields.put(key, result.field());
    }

    private IndexedAcousticDistanceField compatible(AcousticFieldRequest request) {
        var key = request.key();
        var entries = optionalFields.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            var previous = entry.getKey();
            var field = entry.getValue();
            if (!previous.source().equals(key.source()) || previous.medium() != key.medium()
                    || previous.mode() != key.mode() || previous.profile() != key.profile()
                    || previous.geometryGeneration() != key.geometryGeneration() || previous.maxCost() != key.maxCost()
                    || !field.covers(request.listenerCells()) || !field.current(request.traversal())) continue;
            entries.remove();
            bytes -= field.estimatedBytes();
            return field;
        }
        return null;
    }

    private void recordSearch(IndexedAcousticDistanceField field) {
        visitedCells += field.visitedCells();
        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
            net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_NODES_VISITED, field.visitedCells());
    }

    private void retainOptional(AcousticFieldKey key, IndexedAcousticDistanceField field) {
        if (field.projected() || field.estimatedBytes() > optionalLimit) return;
        var previous = optionalFields.put(key, field);
        if (previous != null) bytes -= previous.estimatedBytes();
        bytes += field.estimatedBytes();
        while (bytes > optionalLimit) {
            var oldest = optionalFields.entrySet().iterator();
            bytes -= oldest.next().getValue().estimatedBytes(); oldest.remove(); evictions++;
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_CACHE_EVICTIONS, 1);
        }
    }
}
