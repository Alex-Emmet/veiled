package net.methanium.veiled.infrastructure.world.preparation;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.Collections;
import java.util.IdentityHashMap;

public final class ArtifactResidency<K, V> {
    public record Weight(long encodedBytes, long estimatedAcousticBytes, long estimatedNavigationBytes, long navigationUnits) {
        public Weight {
            if (encodedBytes < 0 || estimatedAcousticBytes < 0 || estimatedNavigationBytes < 0 || navigationUnits < 0)
                throw new IllegalArgumentException("artifact weight");
            Math.addExact(encodedBytes, Math.addExact(estimatedAcousticBytes, estimatedNavigationBytes));
        }
        public Weight(long encodedBytes, long estimatedDecodedBytes) {
            this(encodedBytes, estimatedDecodedBytes, 0, 0);
        }
        long optionalBytes() { return encodedBytes + estimatedAcousticBytes; }
        long estimatedDecodedBytes() { return estimatedAcousticBytes + estimatedNavigationBytes; }
        public long estimatedRetainedBytes() { return encodedBytes + estimatedDecodedBytes(); }
    }
    public record Status(long estimatedResidentBytes, long optionalBytes, long activeBytes, int owners,
            long encodedBytes, long estimatedDecodedBytes, long optionalNavigationUnits, long activeNavigationUnits) {
        public Status(long estimatedResidentBytes, long optionalBytes, long activeBytes, int owners) {
            this(estimatedResidentBytes, optionalBytes, activeBytes, owners, 0, estimatedResidentBytes, 0, 0);
        }
    }
    private final long optionalBudget, optionalNavigationBudget;
    private final Map<K, Owner> available = new LinkedHashMap<>(16, .75f, true);
    private final Set<Owner> owners = Collections.newSetFromMap(new IdentityHashMap<>());
    private final class Owner {
        final K key;
        final V value;
        final Weight weight;
        final Runnable dispose;
        boolean retained = true;
        int leases;
        Owner(K key, V value, Weight weight, java.util.function.BiFunction<V, java.util.function.Supplier<AutoCloseable>, V> attach, Runnable dispose) {
            this.key = key; this.weight = weight; this.dispose = dispose;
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
        this(optionalBudget, Long.MAX_VALUE);
    }

    ArtifactResidency(long optionalBudget, long optionalNavigationBudget) {
        if (optionalBudget < 0 || optionalNavigationBudget < 0) throw new IllegalArgumentException("optional budget");
        this.optionalBudget = optionalBudget;
        this.optionalNavigationBudget = optionalNavigationBudget;
    }
    public synchronized Lease acquire(K key) {
        var owner = available.get(key);
        return owner == null ? null : new Lease(owner);
    }
    private synchronized Lease retainOwner(Owner owner) {
        if (!owners.contains(owner)) throw new IllegalStateException("Artifact owner released");
        return new Lease(owner);
    }
    public Lease admit(K key, V value, Weight weight) {
        return admit(key, value, weight, (data, retain) -> data, () -> {});
    }

    public synchronized Lease admit(K key, V value, Weight weight,
            java.util.function.BiFunction<V, java.util.function.Supplier<AutoCloseable>, V> attach, Runnable dispose) {
        var owner = available.get(key);
        if (owner == null) {
            try {
                owner = new Owner(key, value, weight, attach, dispose);
            } catch (RuntimeException | Error failure) {
                dispose.run();
                throw failure;
            }
            available.put(key, owner);
            owners.add(owner);
        } else {
            dispose.run();
        }

        var lease = new Lease(owner);
        evict();
        return lease;
    }

    public synchronized void invalidate(K key) {
        var owner = available.remove(key);
        if (owner != null) { owner.retained = false; collect(owner); }
    }

    synchronized void invalidateMatching(java.util.function.Predicate<K> matches) {
        for (K key : java.util.List.copyOf(available.keySet())) {
            if (matches.test(key)) invalidate(key);
        }
    }
    private void collect(Owner owner) {
        if (!owner.retained && owner.leases == 0 && owners.remove(owner)) {
            available.remove(owner.key, owner);
            owner.dispose.run();
        }
    }
    private void evict() {
        long optional = 0, navigation = 0;
        for (var owner : available.values()) {
            if (owner.leases != 0) continue;
            optional += owner.weight.optionalBytes();
            navigation += owner.weight.navigationUnits();
        }

        if (optional <= optionalBudget && navigation <= optionalNavigationBudget) return;
        for (var owner : java.util.List.copyOf(available.values())) {
            if (optional <= optionalBudget && navigation <= optionalNavigationBudget) break;
            if (owner.leases != 0) continue;
            optional -= owner.weight.optionalBytes();
            navigation -= owner.weight.navigationUnits();
            owner.retained = false;
            collect(owner);
        }
    }
    public synchronized void evictOptional() {
        for (var owner : java.util.List.copyOf(available.values())) {
            if (owner.leases == 0) invalidate(owner.key);
        }
    }

    public synchronized void clear() { for (K key : java.util.List.copyOf(available.keySet())) invalidate(key); }
    public synchronized Status status() {
        long resident = 0, optional = 0, active = 0, encoded = 0, decoded = 0;
        long optionalNavigation = 0, activeNavigation = 0;
        for (var owner : owners) {
            long bytes = owner.weight.estimatedRetainedBytes(); resident += bytes;
            encoded += owner.weight.encodedBytes(); decoded += owner.weight.estimatedDecodedBytes();
            if (owner.leases > 0) {
                active += bytes;
                activeNavigation += owner.weight.navigationUnits();
            } else if (owner.retained) {
                optional += bytes;
                optionalNavigation += owner.weight.navigationUnits();
            }
        }
        return new Status(resident, optional, active, owners.size(), encoded, decoded, optionalNavigation, activeNavigation);
    }
}
