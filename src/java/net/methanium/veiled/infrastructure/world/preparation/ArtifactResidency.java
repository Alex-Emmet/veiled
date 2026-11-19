package net.methanium.veiled.infrastructure.world.preparation;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.Collections;
import java.util.IdentityHashMap;

public final class ArtifactResidency<K, V> {
    public record Weight(long encodedBytes, long estimatedDecodedBytes) {
        public Weight {
            if (encodedBytes < 0 || estimatedDecodedBytes < 0) throw new IllegalArgumentException("artifact weight");
            Math.addExact(encodedBytes, estimatedDecodedBytes);
        }
        public long estimatedRetainedBytes() { return Math.addExact(encodedBytes, estimatedDecodedBytes); }
    }
    public record Status(long estimatedResidentBytes, long optionalBytes, long activeBytes, int owners,
            long encodedBytes, long estimatedDecodedBytes) {
        public Status(long estimatedResidentBytes, long optionalBytes, long activeBytes, int owners) {
            this(estimatedResidentBytes, optionalBytes, activeBytes, owners, 0, estimatedResidentBytes);
        }
    }
    private final long optionalBudget;
    private final Map<K, Owner> available = new LinkedHashMap<>(16, .75f, true);
    private final Set<Owner> owners = Collections.newSetFromMap(new IdentityHashMap<>());
    private final class Owner {
        final K key;
        final V value;
        final Weight weight;
        boolean retained = true;
        int leases;
        Owner(K key, V value, Weight weight, java.util.function.BiFunction<V, java.util.function.Supplier<AutoCloseable>, V> attach) {
            this.key = key; this.weight = weight;
            this.value = attach.apply(value, () -> retainOwner(this));
        }
    }
    public final class Lease implements AutoCloseable {
        private final Owner owner;
        private boolean closed;
        private Lease(Owner owner) { this.owner = owner; owner.leases++; }
        public V value() { synchronized (ArtifactResidency.this) { if (closed) throw new IllegalStateException("Artifact lease closed"); return owner.value; } }
        public Lease retain() { synchronized (ArtifactResidency.this) { if (closed) throw new IllegalStateException("Artifact lease closed"); return new Lease(owner); } }
        @Override public void close() {
            synchronized (ArtifactResidency.this) {
                if (closed) return;
                closed = true; owner.leases--; collect(owner); evict();
            }
        }
    }
    public ArtifactResidency(long optionalBudget) {
        if (optionalBudget < 0) throw new IllegalArgumentException("optional budget");
        this.optionalBudget = optionalBudget;
    }
    public synchronized Lease acquire(K key) {
        var owner = available.get(key);
        return owner == null ? null : new Lease(owner);
    }
    private synchronized Lease retainOwner(Owner owner) {
        if (!owners.contains(owner)) throw new IllegalStateException("Artifact owner released");
        return new Lease(owner);
    }
    public synchronized Lease admit(K key, V value, Weight weight) { return admit(key, value, weight, (data, retain) -> data); }
    public synchronized Lease admit(K key, V value, Weight weight,
            java.util.function.BiFunction<V, java.util.function.Supplier<AutoCloseable>, V> attach) {
        var owner = available.get(key);
        if (owner == null) { owner = new Owner(key, value, weight, attach); available.put(key, owner); owners.add(owner); }
        var lease = new Lease(owner); evict(); return lease;
    }
    public synchronized void invalidate(K key) {
        var owner = available.remove(key);
        if (owner != null) { owner.retained = false; collect(owner); }
    }
    private void collect(Owner owner) {
        if (!owner.retained && owner.leases == 0) { available.remove(owner.key, owner); owners.remove(owner); }
    }
    private void evict() {
        long optional = owners.stream().filter(owner -> owner.retained && owner.leases == 0)
            .mapToLong(owner -> owner.weight.estimatedRetainedBytes()).sum();
        for (var owner : java.util.List.copyOf(available.values())) {
            if (optional <= optionalBudget) break;
            if (owner.leases != 0 || !owner.retained) continue;
            optional -= owner.weight.estimatedRetainedBytes(); owner.retained = false; collect(owner);
        }
    }
    public synchronized void clear() { for (K key : java.util.List.copyOf(available.keySet())) invalidate(key); }
    public synchronized Status status() {
        long resident = 0, optional = 0, active = 0, encoded = 0, decoded = 0;
        for (var owner : owners) {
            long bytes = owner.weight.estimatedRetainedBytes(); resident += bytes;
            encoded += owner.weight.encodedBytes(); decoded += owner.weight.estimatedDecodedBytes();
            if (owner.leases > 0) active += bytes; else if (owner.retained) optional += bytes;
        }
        return new Status(resident, optional, active, owners.size(), encoded, decoded);
    }
}
