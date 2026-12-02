package net.methanium.veiled.client.hosting;

import java.util.List;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.hosting.lan.RichLanDiscovery;
import net.methanium.veiled.hosting.protocol.HostingProtocol;
import net.methanium.veiled.hosting.protocol.admission.JoinRoute;
import net.minecraft.client.Minecraft;

public final class LocalSessionDiscovery implements AutoCloseable {
    private static final long TTL = TimeUnit.SECONDS.toNanos(6);
    private static final long PROBE_INTERVAL = TimeUnit.SECONDS.toNanos(2);
    private RichLanDiscovery backend;
    private final java.util.Map<java.net.InetSocketAddress, RichLanDiscovery.Observation> observations = new java.util.HashMap<>();
    private final java.util.Map<net.methanium.veiled.hosting.protocol.lan.LanKey, net.methanium.veiled.hosting.protocol.lan.LanListing> metadata = new java.util.HashMap<>();
    private boolean closed, opening, inspecting;
    private long generation, activeGeneration, failedGeneration, retryAt, inspectAt;

    public LocalSessionDiscovery() { start(); }
    public void start() { if (closed) { closed = false; retryAt = 0; } }
    public List<RichLanDiscovery.Target> richTargets() {
        expire(System.nanoTime());
        var compatibility = HostingProtocol.compatibility(net.minecraft.SharedConstants.getCurrentVersion().name());
        var grouped = new java.util.HashMap<net.methanium.veiled.hosting.protocol.lan.LanKey, java.util.List<RichLanDiscovery.VerifiedEndpoint>>();
        for (var observed : observations.values()) {
            var listing = observed.listing();
            var latest = metadata.get(listing.key());
            if (latest == null || listing.revision() != latest.revision() || !latest.available()
                    || !compatibility.accepts(latest.compatibility(), JoinRoute.DIRECT_LAN)) continue;
            grouped.computeIfAbsent(listing.key(), ignored -> new java.util.ArrayList<>())
                .add(new RichLanDiscovery.VerifiedEndpoint(observed.endpoint(), observed.receivedAt()));
        }
        return grouped.entrySet().stream().map(entry -> {
            entry.getValue().sort(java.util.Comparator.comparingLong(RichLanDiscovery.VerifiedEndpoint::receivedAt).reversed()
                .thenComparing(endpoint -> endpoint.address().toString()));
            return new RichLanDiscovery.Target(metadata.get(entry.getKey()), entry.getValue());
        }).sorted(java.util.Comparator.comparing(target -> target.listing().key().toString())).toList();
    }
    private void expire(long now) {
        observations.values().removeIf(value -> now - value.receivedAt() >= TTL);
        var active = observations.values().stream().map(value -> value.listing().key()).collect(java.util.stream.Collectors.toSet());
        metadata.keySet().retainAll(active);
    }
    private void accept(List<RichLanDiscovery.Observation> snapshot) {
        long now = System.nanoTime();
        expire(now);
        for (var observed : snapshot) {
            if (now - observed.receivedAt() >= TTL) continue;
            var key = observed.listing().key();
            var known = metadata.get(key);
            if (known != null && observed.listing().revision() == known.revision() && !observed.listing().equals(known)) continue;
            var previous = observations.get(observed.endpoint());
            if (previous != null && observed.receivedAt() <= previous.receivedAt()) continue;
            if (previous == null && observations.size() >= 64) continue;
            observations.put(observed.endpoint(), observed);
            if (known == null || observed.listing().revision() > known.revision()) metadata.put(key, observed.listing());
        }
        var active = observations.values().stream().map(value -> value.listing().key()).collect(java.util.stream.Collectors.toSet());
        metadata.keySet().retainAll(active);
    }
    public void tick() {
        if (closed) return;
        long now = System.nanoTime();
        expire(now);
        if (backend == null && !opening && now - retryAt >= 0) open();
        if (backend != null && !opening && !inspecting && now - inspectAt >= 0) {
            inspectAt = now + PROBE_INTERVAL;
            inspectInterfaces();
        }
    }
    private void open() {
        if (closed || opening) return;
        opening = true;
        long expected = ++generation;
        PrivateHosting.network().supply(() -> new RichLanDiscovery(
            snapshot -> Minecraft.getInstance().execute(() -> {
                if (!closed && activeGeneration == expected) accept(snapshot);
            }), failure -> Minecraft.getInstance().execute(() -> {
                failedGeneration = expected;
                if (closed || activeGeneration != expected) return;
                if (backend != null) backend.close();
                backend = null; activeGeneration = 0; retryAt = System.nanoTime() + PROBE_INTERVAL;
            }))).whenComplete((opened, failure) -> {
                try { Minecraft.getInstance().execute(() -> {
                if (closed || expected != generation) { if (opened != null) opened.close(); return; }
                opening = false;
                if (failure != null || failedGeneration == expected) {
                    if (opened != null) opened.close();
                    retryAt = System.nanoTime() + PROBE_INTERVAL;
                    return;
                }
                var previous = backend;
                backend = opened; activeGeneration = expected;
                if (previous != null) previous.close();
                }); } catch (java.util.concurrent.RejectedExecutionException stopped) { if (opened != null) opened.close(); }
            });
    }
    private void inspectInterfaces() {
        inspecting = true;
        var expected = backend;
        PrivateHosting.network().supply(RichLanDiscovery::interfaces).whenComplete((interfaces, failure) -> Minecraft.getInstance().execute(() -> {
            inspecting = false;
            if (closed || backend != expected) return;
            if (failure != null || expected.partial() || !expected.interfaceSignature().equals(interfaces)) open();
        }));
    }
    @Override public void close() {
        if (closed) return;
        closed = true; generation++; activeGeneration = 0; opening = false; inspecting = false;
        if (backend != null) backend.close();
        backend = null; observations.clear(); metadata.clear();
    }
}
