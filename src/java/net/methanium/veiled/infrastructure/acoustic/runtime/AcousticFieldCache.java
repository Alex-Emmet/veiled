package net.methanium.veiled.infrastructure.acoustic.runtime;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldKey;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldRequest;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldResult;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldScheduler;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticDistanceField;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticPathfinder;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticTraversal;
import net.minecraft.server.level.ServerLevel;

final class AcousticFieldCache {
    private static final long CACHE_BYTES = 32L * 1024 * 1024;
    private final ServerLevel level;
    private final AcousticSearchMode searchMode;
    private final Runnable changed;
    private final IndexedAcousticPathfinder pathfinder = new IndexedAcousticPathfinder();
    private final AcousticFieldScheduler scheduler;
    private final Map<AcousticFieldKey, IndexedAcousticDistanceField> fields = new java.util.LinkedHashMap<>(16, .75f, true);
    private Set<AcousticFieldKey> wanted = Set.of();
    private long generation, revision, bytes;
    private boolean released;
    private long requests, hits, misses, evictions, visitedCells;

    AcousticFieldCache(ServerLevel level, AcousticSearchMode searchMode, java.util.concurrent.Executor worker, Runnable changed) {
        this.level = level;
        this.searchMode = searchMode;
        this.changed = changed;
        scheduler = searchMode == AcousticSearchMode.ASYNCHRONOUS_INDEXED ? new AcousticFieldScheduler(worker,
            task -> level.getServer().schedule(new net.minecraft.server.TickTask(level.getServer().getTickCount(), task)),
            this::ready, failure -> net.methanium.veiled.Veiled.LOGGER.debug("Acoustic field search unavailable", failure)) : null;
    }

    AcousticFieldKey key(int index, AcousticLocation location, AcousticMode mode, AcousticListeningProfile profile, long revision) {
        return new AcousticFieldKey(index, location.medium(), mode, profile, generation, revision);
    }

    void invalidate(boolean clearFields, boolean geometryChanged) {
        if (geometryChanged) generation++;
        wanted = Set.of();
        if (scheduler != null) scheduler.cancelPending();
        if (clearFields) { fields.clear(); bytes = 0; }
    }

    Map<AcousticFieldKey, IndexedAcousticDistanceField> plan(Set<AcousticFieldKey> current,
            AcousticGrid grid, IndexedAcousticTraversal traversal, IndexedAcousticTraversal observerTraversal, AcousticMode mode, long revision) {
        var requests = new java.util.ArrayList<AcousticFieldRequest>();
        for (var key : current) requests.add(new AcousticFieldRequest(key, grid,
            key.profile() == AcousticListeningProfile.OBSERVER ? observerTraversal : traversal));
        return plan(requests, revision);
    }

    Map<AcousticFieldKey, IndexedAcousticDistanceField> plan(java.util.Collection<AcousticFieldRequest> requests, long revision) {
        this.revision = revision;
        var byKey = new HashMap<AcousticFieldKey, AcousticFieldRequest>();
        for (var request : requests) {
            if (request.key().geometryGeneration() != generation || request.key().portalRevision() != revision)
                throw new IllegalArgumentException("Stale acoustic plan");
            byKey.put(request.key(), request);
        }
        var current = byKey.keySet();
        wanted = Set.copyOf(current);
        if (scheduler != null) scheduler.retainOnly(wanted);
        Map<AcousticFieldKey, IndexedAcousticDistanceField> active = new HashMap<>();
        for (var key : current.stream().sorted(java.util.Comparator.comparingInt(AcousticFieldKey::sourceIndex)
                .thenComparing(AcousticFieldKey::medium).thenComparing(AcousticFieldKey::profile)).toList()) {
            this.requests++;
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_SEARCH_REQUESTS, 1);
            var request = byKey.get(key);
            var field = fields.get(key);
            if (field != null) {
                hits++;
                net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                    net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_CACHE_HITS, 1);
            } else {
                misses++;
                net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                    net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_CACHE_MISSES, 1);
                if (scheduler != null) {
                    scheduler.request(request);
                    continue;
                }
                field = pathfinder.search(request.grid(), request.traversal(), key.sourceIndex(), key.medium(), key.mode(), key.profile(), key.maxCost());
                retain(key, field);
            }
            active.put(key, field);
        }
        return active;
    }

    IndexedAcousticDistanceField get(AcousticFieldKey key) { return fields.get(key); }
    long bytes() { return bytes; }
    String diagnostics() { return "requests=" + requests + ", hits=" + hits + ", misses=" + misses
        + ", evictions=" + evictions + ", visitedCells=" + visitedCells + ", estimatedBytes=" + bytes
        + ", pending=" + (scheduler == null ? 0 : scheduler.pendingCount()) + ", mode=" + searchMode; }

    void release() {
        released = true;
        wanted = Set.of();
        if (scheduler != null) scheduler.release();
        fields.clear();
        bytes = 0;
    }

    private void ready(AcousticFieldResult result) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Field completion requires server thread");
        var key = result.key();
        if (released || key.geometryGeneration() != generation || key.portalRevision() != revision
                || !wanted.contains(key)) return;
        retain(key, result.field());
    }

    private void retain(AcousticFieldKey key, IndexedAcousticDistanceField field) {
        changed.run();
        visitedCells += field.visitedCells();
        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
            net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_NODES_VISITED, field.visitedCells());
        if (field.estimatedBytes() > CACHE_BYTES) return;
        var previous = fields.put(key, field);
        if (previous != null) bytes -= previous.estimatedBytes();
        bytes += field.estimatedBytes();
        while (bytes > CACHE_BYTES) {
            var oldest = fields.entrySet().iterator();
            bytes -= oldest.next().getValue().estimatedBytes(); oldest.remove(); evictions++;
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_CACHE_EVICTIONS, 1);
        }
    }
}
