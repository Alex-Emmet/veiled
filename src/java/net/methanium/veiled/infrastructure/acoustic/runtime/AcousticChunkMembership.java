package net.methanium.veiled.infrastructure.acoustic.runtime;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongConsumer;
import net.minecraft.world.level.ChunkPos;

final class AcousticChunkMembership<T> implements AutoCloseable {
    interface Lookup<T> {
        T get(int x, int z);
    }

    record Update(long generation, Set<Long> loaded, boolean changed) {}

    private final int minX, minZ, maxX, maxZ;
    private final Lookup<T> lookup;
    private final LongConsumer invalidate;
    private final Map<Long, WeakReference<T>> current = new HashMap<>();
    private final Map<Long, List<WeakReference<T>>> pending = new HashMap<>();
    private final Map<Long, List<WeakReference<T>>> excluded = new HashMap<>();
    private Update snapshot = new Update(0, Set.of(), false);
    private long generation;
    private long probes, publications;
    private boolean bootstrapped, closed;

    AcousticChunkMembership(int minX, int minZ, int maxX, int maxZ, Lookup<T> lookup, LongConsumer invalidate) {
        this.minX = minX;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxZ = maxZ;
        this.lookup = lookup;
        this.invalidate = invalidate;
    }

    void bootstrap() {
        if (bootstrapped || closed) return;
        bootstrapped = true;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                T chunk = observe(x, z);
                if (chunk == null) continue;
                long key = ChunkPos.pack(x, z);
                current.put(key, new WeakReference<>(chunk));
            }
        }
        if (!current.isEmpty()) generation++;
    }

    void mayBeAvailable(int x, int z, T chunk, boolean promotion) {
        if (closed || !contains(x, z)) return;
        long key = ChunkPos.pack(x, z);
        var previous = current.get(key);
        if (references(previous, chunk)) return;
        var exclusions = excluded.get(key);
        if (!promotion && exclusions != null && exclusions.stream().anyMatch(reference -> references(reference, chunk))) return;

        var candidates = pending.computeIfAbsent(key, ignored -> new ArrayList<>());
        if (candidates.stream().anyMatch(candidate -> references(candidate, chunk))) return;
        if (previous != null && observe(x, z) == chunk) {
            if (candidates.isEmpty()) pending.remove(key);
            admit(key, new WeakReference<>(chunk));
            return;
        }

        candidates.add(new WeakReference<>(chunk));
    }

    void unavailable(int x, int z, T chunk) {
        if (closed || !contains(x, z)) return;
        long key = ChunkPos.pack(x, z);
        var candidates = pending.get(key);
        boolean removed = candidates != null && candidates.removeIf(candidate -> references(candidate, chunk));
        if (candidates != null && candidates.isEmpty()) pending.remove(key);
        if (references(current.get(key), chunk)) {
            exclude(key, current.remove(key));
            changed(key);
        } else if (removed) {
            exclude(key, new WeakReference<>(chunk));
        }
    }

    Update synchronizePending() {
        for (var iterator = pending.entrySet().iterator(); iterator.hasNext();) {
            var entry = iterator.next();
            long key = entry.getKey();
            var candidates = entry.getValue();
            candidates.removeIf(candidate -> candidate.get() == null);
            if (!candidates.isEmpty()) {
                T visible = observe(ChunkPos.getX(key), ChunkPos.getZ(key));
                if (visible != null) {
                    for (int i = candidates.size() - 1; i >= 0; i--) {
                        var candidate = candidates.get(i);
                        if (!references(candidate, visible)) continue;
                        admit(key, candidate);
                        candidates.subList(0, i + 1).clear();
                        break;
                    }
                }
            }
            if (candidates.isEmpty()) iterator.remove();
        }
        if (snapshot.generation() != generation) {
            publications++;
            var loaded = Set.copyOf(current.keySet());
            snapshot = new Update(generation, loaded, false);
            return new Update(generation, loaded, true);
        }
        return snapshot;
    }

    private void admit(long key, WeakReference<T> candidate) {
        var previous = current.put(key, candidate);
        var exclusions = excluded.get(key);
        if (exclusions != null) {
            T chunk = candidate.get();
            exclusions.removeIf(reference -> reference.get() == null || references(reference, chunk));
            if (exclusions.isEmpty()) excluded.remove(key);
        }
        if (previous != null) exclude(key, previous);
        changed(key);
    }

    private void exclude(long key, WeakReference<T> reference) {
        var exclusions = excluded.computeIfAbsent(key, ignored -> new ArrayList<>());
        exclusions.removeIf(previous -> previous.get() == null);
        exclusions.add(reference);
    }

    T observed(long key) {
        var reference = current.get(key);
        return reference == null ? null : reference.get();
    }

    long probes() { return probes; }
    long publications() { return publications; }

    private T observe(int x, int z) {
        probes++;
        return lookup.get(x, z);
    }

    private void changed(long key) {
        generation = Math.incrementExact(generation);
        invalidate.accept(key);
    }

    private boolean contains(int x, int z) {
        return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
    }

    private static <T> boolean references(WeakReference<T> reference, T chunk) {
        return reference != null && reference.get() == chunk;
    }

    @Override
    public void close() {
        closed = true;
        current.clear();
        pending.clear();
        excluded.clear();
        snapshot = new Update(generation, Set.of(), false);
    }
}
