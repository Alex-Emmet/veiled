package net.methanium.veiled.relay;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

final class ServiceSupervisor implements AutoCloseable {
    private final AtomicBoolean stopping=new AtomicBoolean();
    private final CompletableFuture<Void> stopped=new CompletableFuture<>();
    private final CompletableFuture<Void> failed=new CompletableFuture<>();
    private final List<ManagedService> services=new ArrayList<>();
    synchronized void watch(String name,ManagedService service) {
        if (stopping.get()) throw new IllegalStateException("Supervisor is stopping");
        services.add(service);
        service.termination().whenComplete((unused,cause) -> {
            if (!stopping.get()) failed.completeExceptionally(new IllegalStateException("Mandatory service stopped: "+name,cause));
        });
    }
    synchronized boolean ready() { return !stopping.get() && !failed.isDone() && !services.isEmpty() && services.stream().allMatch(ManagedService::ready); }
    void await() { CompletableFuture.anyOf(stopped,failed).join(); }
    @Override public void close() {
        if (!stopping.compareAndSet(false,true)) { stopped.join(); return; }
        try {
            List<ManagedService> snapshot; synchronized(this) { snapshot=new ArrayList<>(services); }
            Collections.reverse(snapshot);
            for (var service:snapshot) { try { service.close(); } catch (RuntimeException failure) { System.err.println("Service cleanup failed: "+service.getClass().getSimpleName()); } }
        } finally { stopped.complete(null); }
    }
}
