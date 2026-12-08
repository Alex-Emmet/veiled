package net.methanium.veiled.map.persistence;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

public final class MapStorageCoordinator implements AutoCloseable {
    private final WorldIoExecutor io = new WorldIoExecutor("Veiled-Map-Storage", 32);
    private final java.util.Set<Reservation> active = new java.util.HashSet<>();
    private boolean acceptingReservations = true;
    private boolean closed;
    private final java.util.Set<CompletableFuture<?>> operations = new java.util.HashSet<>();
    public final class Reservation implements AutoCloseable {
        private final java.util.UUID id = java.util.UUID.randomUUID();
        private final java.util.Set<String> keys;
        private boolean released;
        private int workers;
        private Reservation(java.util.Set<String> keys) { this.keys = keys; }
        java.util.UUID id() { return id; }
        @Override public void close() {
            synchronized (MapStorageCoordinator.this) {
                if (released) return;
                if (workers != 0) throw new IllegalStateException("Map storage worker still owns reservation");
                released = true;
                active.remove(this);
            }
        }
    }
    // A repository-wide reservation also protects whole-repository recovery and reload installation.
    public synchronized Reservation reserve() {
        return reserveKeys(java.util.Set.of());
    }
    public synchronized Reservation reserve(String mapId, String templateId) {
        return reserveKeys(java.util.Set.of("map:" + mapId, "template:" + templateId));
    }
    synchronized void requireIdleOwner(Reservation reservation, String mapId, String templateId) {
        if (!active.contains(reservation) || reservation.workers != 0
                || !reservation.keys.equals(java.util.Set.of("map:" + mapId, "template:" + templateId))) {
            throw new IllegalStateException("Reservation does not own the map and template identities");
        }
    }
    public synchronized boolean conflicts(String mapId, String templateId) {
        var keys = java.util.Set.of("map:" + mapId, "template:" + templateId);
        return active.stream().anyMatch(owner -> owner.keys.isEmpty() || owner.keys.stream().anyMatch(keys::contains));
    }
    private Reservation reserveKeys(java.util.Set<String> keys) {
        if (!acceptingReservations || active.stream().anyMatch(owner -> keys.isEmpty() || owner.keys.isEmpty()
                || owner.keys.stream().anyMatch(keys::contains))) throw new IllegalStateException("Map storage is busy");
        var reservation = new Reservation(keys); active.add(reservation); return reservation;
    }
    public synchronized boolean busy() { return !active.isEmpty(); }
    public <T> CompletableFuture<T> submit(Reservation reservation, Callable<T> operation) {
        synchronized (this) {
            if (closed || !active.contains(reservation) || reservation.released) throw new IllegalStateException("Stale storage reservation");
            reservation.workers++;
        }
        var work = io.submit(operation);
        // Publish the result only after worker-owned file access has ended.
        var owned = work.workerFinished().thenCompose(ignored -> {
            synchronized (MapStorageCoordinator.this) { reservation.workers--; }
            return work.completion();
        });
        synchronized (this) { operations.add(owned); }
        owned.whenComplete((ignored, failure) -> { synchronized (this) { operations.remove(owned); } });
        return owned.copy();
    }
    public synchronized void beginShutdown() {
        acceptingReservations = false;
    }

    public synchronized CompletableFuture<Void> drain() {
        beginShutdown();
        closed = true;
        var pending = new java.util.ArrayList<CompletableFuture<?>>();
        pending.add(io.drain());
        operations.forEach(operation -> pending.add(operation.handle((ignored, failure) -> null)));
        return CompletableFuture.allOf(pending.toArray(CompletableFuture[]::new));
    }
    @Override public void close() { drain().handle((ignored, failure) -> null).join(); }
}
