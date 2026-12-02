package net.methanium.veiled.infrastructure.world.preparation;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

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
    private final Set<Owner> owners = new java.util.LinkedHashSet<>();
    private final java.util.concurrent.Executor cleanup;
    private boolean pumping, pumpRequested, attaching;
    private final ThreadLocal<Boolean> disposalAttempt = ThreadLocal.withInitial(() -> false);
    private final class Owner {
        final K key;
        V value;
        final Weight weight;
        final Runnable dispose;
        boolean retained = true;
        int leases;
        boolean attached, running;
        Throwable lastFailure;
        final java.util.concurrent.CompletableFuture<Void> settled = new java.util.concurrent.CompletableFuture<>();
        Owner(K key, V value, Weight weight, Runnable dispose) {
            this.key = java.util.Objects.requireNonNull(key);
            this.value = java.util.Objects.requireNonNull(value);
            this.weight = java.util.Objects.requireNonNull(weight);
            this.dispose = java.util.Objects.requireNonNull(dispose);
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
                checkAttachment();
                if (closed) return;
                closed = true;
                owner.leases--;
                evict();
            }
            retryDisposals(16);
        }
    }
    public ArtifactResidency(long optionalBudget) {
        this(optionalBudget, Long.MAX_VALUE);
    }

    ArtifactResidency(long optionalBudget, long optionalNavigationBudget) {
        this(optionalBudget, optionalNavigationBudget, Runnable::run);
    }

    ArtifactResidency(long optionalBudget, long optionalNavigationBudget, java.util.concurrent.Executor cleanup) {
        if (optionalBudget < 0 || optionalNavigationBudget < 0) throw new IllegalArgumentException("optional budget");
        this.cleanup = java.util.Objects.requireNonNull(cleanup);
        this.optionalBudget = optionalBudget;
        this.optionalNavigationBudget = optionalNavigationBudget;
    }
    public synchronized Lease acquire(K key) {
        checkAttachment();
        var owner = available.get(key);
        return owner == null ? null : new Lease(owner);
    }
    private synchronized Lease retainOwner(Owner owner) {
        if (!owners.contains(owner) || !owner.attached || owner.running || (!owner.retained && owner.leases == 0)) throw new IllegalStateException("Artifact owner released");
        return new Lease(owner);
    }
    public Lease admit(K key, V value, Weight weight) {
        return admit(key, value, weight, (data, retain) -> data, () -> {});
    }

    /** Validated candidates become owned before attachment, including duplicates and attachment failures. */
    public Lease admit(K key, V value, Weight weight,
            java.util.function.BiFunction<V, java.util.function.Supplier<AutoCloseable>, V> attach, Runnable dispose) {
        return admitOwned(key, value, weight, attach, dispose);
    }

    public Lease admitOwned(K key, V value, Weight weight,
            java.util.function.BiFunction<V, java.util.function.Supplier<AutoCloseable>, V> attach, Runnable dispose) {
        java.util.Objects.requireNonNull(attach);
        var candidate = new Owner(key, value, weight, dispose);
        try {
            synchronized (this) {
                take(candidate);
                var owner = available.get(key);
                if (owner == null) {
                    try {
                        attaching = true;
                        candidate.value = java.util.Objects.requireNonNull(attach.apply(value, () -> retainOwner(candidate)));
                        candidate.attached = true;
                        available.put(key, candidate);
                        owner = candidate;
                    } catch (RuntimeException | Error failure) {
                        candidate.retained = false;
                        throw failure;
                    } finally {
                        attaching = false;
                    }
                } else candidate.retained = false;
                var lease = new Lease(owner);
                evict();
                return lease;
            }
        } finally {
            retryDisposals(16);
        }
    }

    public void discardOwned(K key, V value, Weight weight, Runnable dispose) {
        discardOwnedTracked(key, value, weight, dispose);
    }

    public CompletableFuture<Void> discardOwnedTracked(K key, V value, Weight weight, Runnable dispose) {
        var candidate = new Owner(key, value, weight, dispose);
        candidate.retained = false;
        synchronized (this) {
            take(candidate);
        }
        retryDisposals(16);
        return candidate.settled.copy();
    }

    private void take(Owner candidate) {
        checkAttachment();
        owners.add(candidate);
    }

    public void invalidate(K key) {
        synchronized (this) {
            checkAttachment();
            var owner = available.remove(key);
            if (owner != null) owner.retained = false;
        }
        retryDisposals(16);
    }

    void invalidateMatching(java.util.function.Predicate<K> matches) {
        synchronized (this) {
            checkAttachment();
            var selected = available.keySet().stream().filter(matches).toList();
            for (var key : selected) available.remove(key).retained = false;
        }
        retryDisposals(16);
    }

    public void retryDisposals(int allowance) {
        pumpDisposals(allowance, true);
    }

    void pumpDisposals() {
        pumpDisposals(16, false);
    }

    private void pumpDisposals(int allowance, boolean retryFailures) {
        if (disposalAttempt.get()) return;
        if (allowance < 0) throw new IllegalArgumentException("disposal allowance");
        synchronized (this) {
            checkAttachment();
            if (pumping) {
                if (!retryFailures) pumpRequested = true;
                return;
            }
            pumping = true;
        }
        boolean released = false;
        try {
            boolean retry = retryFailures;
            while (true) {
                java.util.List<Owner> batch;
                synchronized (this) {
                    boolean includeFailures = retry;
                    batch = owners.stream().filter(owner -> !owner.retained && owner.leases == 0 && !owner.running
                            && !(owner.lastFailure instanceof Error)
                            && (includeFailures || owner.lastFailure == null
                                || owner.lastFailure instanceof java.util.concurrent.RejectedExecutionException))
                        .limit(allowance).toList();
                }
                for (var owner : batch) {
                    synchronized (this) { owner.running = true; }
                    try {
                        cleanup.execute(() -> dispose(owner));
                    } catch (RuntimeException failure) {
                        settle(owner, failure);
                    }
                }
                synchronized (this) {
                    if (!pumpRequested) {
                        pumping = false;
                        released = true;
                        return;
                    }
                    pumpRequested = false;
                }
                retry = false;
            }
        } finally {
            if (!released) synchronized (this) { pumping = false; }
        }
    }

    private void dispose(Owner owner) {
        Throwable failure = null;
        disposalAttempt.set(true);
        try { owner.dispose.run(); }
        catch (RuntimeException | Error problem) { failure = problem; }
        finally {
            settle(owner, failure);
            disposalAttempt.remove();
        }
        if (failure instanceof Error fatal) throw fatal;
    }

    private void settle(Owner owner, Throwable failure) {
        synchronized (this) {
            owner.running = false;
            owner.lastFailure = failure;
            owners.remove(owner);
            if (failure != null) owners.add(owner);
            else available.remove(owner.key, owner);
        }
        if (failure == null) owner.settled.complete(null);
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
            available.remove(owner.key, owner);
        }
    }
    public void evictOptional() {
        synchronized (this) {
            checkAttachment();
            for (var owner : java.util.List.copyOf(available.values())) {
                if (owner.leases == 0) {
                    owner.retained = false;
                    available.remove(owner.key, owner);
                }
            }
        }
        retryDisposals(16);
    }

    public void clear() {
        synchronized (this) {
            for (var owner : available.values()) owner.retained = false;
            available.clear();
        }
        retryDisposals(16);
    }

    private void checkAttachment() {
        if (attaching) throw new IllegalStateException("Artifact attachment must not reenter residency");
    }

    public record DisposalStatus(int pendingOwners, long retainedBytes, Throwable lastFailure) {}

    public synchronized DisposalStatus disposalStatus() {
        int pending = 0;
        long bytes = 0;
        Throwable failure = null;
        for (var owner : owners) {
            if (owner.retained) continue;
            pending++;
            bytes += owner.weight.estimatedRetainedBytes();
            if (owner.lastFailure != null) failure = owner.lastFailure;
        }
        return new DisposalStatus(pending, bytes, failure);
    }

    public synchronized java.util.concurrent.CompletableFuture<Void> physicalSettlement() {
        return java.util.concurrent.CompletableFuture.allOf(owners.stream().filter(owner -> !owner.retained)
            .map(owner -> owner.settled).toArray(java.util.concurrent.CompletableFuture[]::new));
    }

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
