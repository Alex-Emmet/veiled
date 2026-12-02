package net.methanium.veiled.relay;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;

final class ServiceSupervisor implements AutoCloseable {
    enum Service { CATALOGUE, TRANSPORT }
    enum Operation { START, SUPERVISE, CLOSE }

    static final class MandatoryServiceStopped extends RuntimeException {
        private final Service service;

        MandatoryServiceStopped(Service service, Throwable cause) {
            super("Mandatory relay service stopped", cause);
            this.service = service;
        }

        Service service() { return service; }
    }

    private record Owned(Service identity, ManagedService service) { }

    private final CompletableFuture<Void> stopped = new CompletableFuture<>();
    private final CompletableFuture<Void> failed = new CompletableFuture<>();
    private final List<Owned> services = new ArrayList<>();
    private final BiConsumer<Service, Throwable> cleanupFailure;
    private boolean stopping;

    ServiceSupervisor() { this((service, failure) -> System.err.println("Relay service cleanup failed: " + service)); }
    ServiceSupervisor(BiConsumer<Service, Throwable> cleanupFailure) { this.cleanupFailure = cleanupFailure; }

    void watch(Service identity, ManagedService service) {
        synchronized (this) {
            if (!stopping) {
                services.add(new Owned(identity, service));
                service.termination().whenComplete((unused, cause) -> {
                    synchronized (this) {
                        if (!stopping) failed.completeExceptionally(new MandatoryServiceStopped(identity, cause));
                    }
                });
                return;
            }
        }
        service.requestStop().whenComplete((unused, failure) -> {
            if (failure != null) cleanupFailure.accept(identity, failure);
        });
        throw new IllegalStateException("Supervisor is stopping");
    }

    synchronized boolean ready() {
        return !stopping && !failed.isDone() && !services.isEmpty() && services.stream().allMatch(owner -> owner.service().ready());
    }

    void await() { CompletableFuture.anyOf(stopped, failed).join(); }

    CompletableFuture<Void> requestStop() {
        List<Owned> snapshot;
        synchronized (this) {
            if (stopping) return stopped.copy();
            stopping = true;
            snapshot = new ArrayList<>(services);
        }
        Collections.reverse(snapshot);
        var receipts = new ArrayList<CompletableFuture<Void>>();
        for (var owner : snapshot) {
            CompletableFuture<Void> receipt;
            try { receipt = owner.service().requestStop(); }
            catch (RuntimeException | LinkageError failure) { receipt = CompletableFuture.failedFuture(failure); }
            receipts.add(receipt.whenComplete((ignored, failure) -> {
                if (failure != null) cleanupFailure.accept(owner.identity(), failure);
            }));
        }
        CompletableFuture.allOf(receipts.toArray(CompletableFuture[]::new)).whenComplete((ignored, failure) -> {
            if (failure == null) stopped.complete(null);
            else stopped.completeExceptionally(failure);
        });
        return stopped.copy();
    }

    @Override public void close() { requestStop().handle((ignored, problem) -> null).join(); }
}
