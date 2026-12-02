package net.methanium.veiled.infrastructure.acoustic.runtime;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.LongConsumer;
import net.minecraft.world.level.ChunkPos;

final class AcousticChunkMembership<T> implements AutoCloseable {
    enum Status { UNKNOWN, AVAILABLE, UNAVAILABLE }

    interface Lookup<T> {
        T get(int x, int z);
    }

    record Update(long generation, Set<Long> loaded, boolean changed) {}

    private final int minX, minZ, maxX, maxZ;
    private final Lookup<T> lookup;
    private final LongConsumer invalidate;
    private final Map<Long, WeakReference<T>> current = new HashMap<>();
    private final Map<Long, List<WeakReference<T>>> pending = new LinkedHashMap<>();
    private final Map<Long, List<WeakReference<T>>> excluded = new HashMap<>();
    private Update snapshot = new Update(0, Set.of(), false);
    private long generation;
    private long probes, publications;
    private int cursorX, cursorZ;
    private boolean bootstrapped, closed;
    private ChunkMembershipSnapshot loaded = ChunkMembershipSnapshot.EMPTY;

    AcousticChunkMembership(int minX, int minZ, int maxX, int maxZ, Lookup<T> lookup, LongConsumer invalidate) {
        this.minX = minX;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxZ = maxZ;
        this.lookup = lookup;
        this.invalidate = invalidate;
        cursorX = minX;
        cursorZ = minZ;
        bootstrapped = minX > maxX || minZ > maxZ;
    }

    void bootstrap() {
        bootstrap(64);
    }

    int bootstrap(int allowance) {
        int examined = 0;
        while (!bootstrapped && !closed && examined < allowance) {
            int x = cursorX, z = cursorZ;
            if (cursorZ == maxZ) {
                cursorZ = minZ;
                if (cursorX == maxX) bootstrapped = true;
                else cursorX = Math.incrementExact(cursorX);
            } else cursorZ = Math.incrementExact(cursorZ);
            examined++;
            long key = ChunkPos.pack(x, z);
            if (current.containsKey(key) || pending.containsKey(key)) continue;
            T chunk = observe(x, z);
            if (chunk == null) continue;
            var exclusions = excluded.get(key);
            if (exclusions != null && exclusions.stream().anyMatch(reference -> references(reference, chunk))) continue;
            admit(key, new WeakReference<>(chunk));
        }
        return examined;
    }

    void discoverRequired(long key) {
        if (closed) throw new java.util.concurrent.CancellationException("Acoustic membership retired");
        int x = ChunkPos.getX(key), z = ChunkPos.getZ(key);
        if (!contains(x, z)) return;
        T chunk = observe(x, z);
        var candidates = pending.get(key);
        if (chunk != null && candidates != null && admitVisible(key, candidates, chunk)) {
            if (candidates.isEmpty()) pending.remove(key);
            return;
        }
        var exclusions = excluded.get(key);
        if (chunk == null || exclusions != null && exclusions.stream().anyMatch(reference -> references(reference, chunk)))
            throw new IllegalStateException("Required acoustic chunk unavailable: " + x + "," + z);
        admit(key, new WeakReference<>(chunk));
    }

    boolean bootstrapComplete() { return bootstrapped; }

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
        if (candidates != null) candidates.removeIf(candidate -> references(candidate, chunk));
        if (candidates != null && candidates.isEmpty()) pending.remove(key);
        if (references(current.get(key), chunk)) {
            exclude(key, current.remove(key));
            changed(key);
        } else {
            exclude(key, new WeakReference<>(chunk));
        }
    }

    Update synchronizePending() {
        return synchronizePending(64);
    }

    Update synchronizePending(int allowance) {
        int count = Math.min(Math.max(0, allowance), pending.size());
        while (!closed && count-- > 0) {
            var iterator = pending.entrySet().iterator();
            var entry = iterator.next();
            iterator.remove();
            long key = entry.getKey();
            var candidates = entry.getValue();
            candidates.removeIf(candidate -> candidate.get() == null);
            if (!candidates.isEmpty()) {
                T visible = observe(ChunkPos.getX(key), ChunkPos.getZ(key));
                if (visible != null) admitVisible(key, candidates, visible);
            }
            if (!candidates.isEmpty()) pending.put(key, candidates);
        }
        if (snapshot.generation() != generation) {
            publications++;
            snapshot = new Update(generation, loaded, false);
            return new Update(generation, loaded, true);
        }
        return snapshot;
    }

    private boolean admitVisible(long key, List<WeakReference<T>> candidates, T visible) {
        for (int i = candidates.size() - 1; i >= 0; i--) {
            var candidate = candidates.get(i);
            if (!references(candidate, visible)) continue;
            admit(key, candidate);
            candidates.subList(0, i + 1).clear();
            return true;
        }
        return false;
    }

    private void admit(long key, WeakReference<T> candidate) {
        if (references(current.get(key), candidate.get())) return;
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

    Status status(long key) {
        if (observed(key) != null) return Status.AVAILABLE;
        int x = ChunkPos.getX(key), z = ChunkPos.getZ(key);
        if (closed || !contains(x, z) || bootstrapped || excluded.containsKey(key)
                || x < cursorX || x == cursorX && z < cursorZ) return Status.UNAVAILABLE;
        return Status.UNKNOWN;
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
        loaded = loaded.replace(key, current.containsKey(key));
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
        loaded = ChunkMembershipSnapshot.EMPTY;
        snapshot = new Update(generation, loaded, false);
    }
}
