package net.methanium.veiled.client.hosting;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.methanium.veiled.hosting.lan.LanDiscovery;
import net.methanium.veiled.hosting.lan.LocalSession;
import net.methanium.veiled.hosting.lan.VanillaLanAnnouncementCodec;
import net.methanium.veiled.hosting.lan.VanillaLanDiscovery;
import net.methanium.veiled.hosting.protocol.HostingProtocol;
import net.methanium.veiled.hosting.transport.OwnedResources;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerStatusPinger;

/** Discovery belongs to the title-menu flow, not an individual screen. */
public final class LocalSessionDiscovery implements AutoCloseable {
    private static final long TTL = TimeUnit.SECONDS.toNanos(6);
    private static final long PROBE_INTERVAL = TimeUnit.SECONDS.toNanos(2);
    private static final long SEARCH_WINDOW = TimeUnit.SECONDS.toNanos(3);
    private static final int MAX_CANDIDATES = 64, MAX_PROBES = 8;
    public enum Health { STARTING, HEALTHY, DEGRADED, FAILED }
    private static final class Candidate {
        VanillaLanAnnouncementCodec.Kind kind;
        String name;
        long announced, firstSeen, verified, probed, managedUntil;
        int protocol;
        ServerStatusPinger pinger;
        boolean probing;
        ServerData data;
    }
    private OwnedResources resources;
    private List<LocalSession> sessions = List.of();
    private final Map<InetSocketAddress, Candidate> candidates = new LinkedHashMap<>();
    private final AtomicInteger queued = new AtomicInteger();
    private Health managedHealth = Health.STARTING, vanillaHealth = Health.STARTING;
    private long started;
    private java.util.Set<String> managedInterfaces = java.util.Set.of(), vanillaInterfaces = java.util.Set.of();

    public LocalSessionDiscovery() { refresh(); }
    public List<LocalSession> sessions() { return sessions; }
    public Health managedHealth() { return managedHealth; }
    public Health vanillaHealth() { return vanillaHealth; }
    public String failedInterfaces() {
        var names = new java.util.TreeSet<>(managedInterfaces);
        names.addAll(vanillaInterfaces);
        return String.join(", ", names);
    }
    public boolean searching() { return System.nanoTime() - started < SEARCH_WINDOW; }
    public boolean failed() { return managedHealth == Health.FAILED && vanillaHealth == Health.FAILED; }
    public boolean partial() {
        return !failed() && (managedHealth == Health.FAILED || managedHealth == Health.DEGRADED
            || vanillaHealth == Health.FAILED || vanillaHealth == Health.DEGRADED);
    }
    public boolean hasJoinableSession() { return !targets().isEmpty(); }
    public void start() { if (resources == null) refresh(); }

    public List<LocalJoinTarget> targets() {
        long now = System.nanoTime();
        var compatibility = HostingProtocol.compatibility(net.minecraft.SharedConstants.getCurrentVersion().name());
        var route = net.methanium.veiled.hosting.protocol.admission.JoinRoute.DIRECT_LAN;
        var result = new ArrayList<LocalJoinTarget>();
        for (var session : sessions) {
            if (now - session.receivedAt() < TTL && session.descriptor().leaseExpiresAt().isAfter(java.time.Instant.now())
                    && !session.endpoints().isEmpty() && session.descriptor().acceptingPlayers()
                    && session.descriptor().readiness().readyFor(route) && compatibility.accepts(session.descriptor().compatibility(), route))
                result.add(new LocalJoinTarget.Managed(session));
        }
        candidates.forEach((endpoint, candidate) -> {
            if (candidate.kind == VanillaLanAnnouncementCodec.Kind.DEDICATED_SERVER && now >= candidate.managedUntil
                    && now - candidate.firstSeen >= PROBE_INTERVAL && now - candidate.announced < TTL
                    && candidate.verified != 0 && now - candidate.verified < TTL
                    && candidate.protocol == net.minecraft.SharedConstants.getProtocolVersion())
                result.add(new LocalJoinTarget.Dedicated("dedicated:" + endpoint, candidate.name, List.of(endpoint), candidate.protocol));
        });
        return List.copyOf(result);
    }

    public void refresh() {
        close();
        var owner = new OwnedResources(); resources = owner;
        sessions = List.of(); candidates.clear(); started = System.nanoTime();
        managedHealth = vanillaHealth = Health.STARTING;
        managedInterfaces = vanillaInterfaces = java.util.Set.of();
        PrivateHosting.network().supply(() -> owner.own(new LanDiscovery(snapshot -> client(owner, () -> {
            sessions = snapshot;
            long now = System.nanoTime();
            for (var session : snapshot) for (var endpoint : session.endpoints()) {
                if (!candidates.containsKey(endpoint) && candidates.size() >= MAX_CANDIDATES) continue;
                var candidate = candidates.computeIfAbsent(endpoint, ignored -> new Candidate());
                candidate.managedUntil = now + TTL;
            }
        }), failure -> client(owner, () -> managedHealth = Health.FAILED))))
            .whenComplete((value, failure) -> client(owner, () -> {
                if (failure == null) managedInterfaces = value.failedInterfaces();
                if (failure != null || managedHealth != Health.FAILED)
                    managedHealth = failure != null ? Health.FAILED : managedInterfaces.isEmpty() ? Health.HEALTHY : Health.DEGRADED;
            }));
        PrivateHosting.network().supply(() -> owner.own(new VanillaLanDiscovery((announcement, endpoint) ->
            client(owner, () -> accept(announcement, endpoint)), failure -> client(owner, () -> vanillaHealth = Health.FAILED))))
            .whenComplete((value, failure) -> client(owner, () -> {
                if (failure == null) vanillaInterfaces = value.failedInterfaces();
                if (failure != null || vanillaHealth != Health.FAILED)
                    vanillaHealth = failure != null ? Health.FAILED : vanillaInterfaces.isEmpty() ? Health.HEALTHY : Health.DEGRADED;
            }));
    }

    private void client(OwnedResources owner, Runnable action) {
        if (queued.incrementAndGet() > 64) { queued.decrementAndGet(); return; }
        Minecraft.getInstance().execute(() -> {
            try { if (resources == owner) action.run(); }
            finally { queued.decrementAndGet(); }
        });
    }
    private void accept(VanillaLanAnnouncementCodec.Announcement announcement, InetSocketAddress endpoint) {
        long now = System.nanoTime();
        if (!candidates.containsKey(endpoint) && candidates.size() >= MAX_CANDIDATES) return;
        var candidate = candidates.computeIfAbsent(endpoint, ignored -> { var value = new Candidate(); value.firstSeen = now; return value; });
        candidate.announced = now;
        if (announcement.kind() == VanillaLanAnnouncementCodec.Kind.MANAGED_ROOM) candidate.managedUntil = now + TTL;
        if (now < candidate.managedUntil && announcement.kind() == VanillaLanAnnouncementCodec.Kind.DEDICATED_SERVER) return;
        candidate.kind = announcement.kind(); candidate.name = announcement.name();
    }
    public void tick() {
        if (resources == null) return;
        long now = System.nanoTime();
        var iterator = candidates.entrySet().iterator();
        int active = 0;
        while (iterator.hasNext()) {
            var entry = iterator.next(); var candidate = entry.getValue();
            if (candidate.probing) active++;
            if (candidate.pinger != null) {
                candidate.pinger.tick();
                if (now - candidate.probed >= PROBE_INTERVAL) { candidate.pinger.removeAll(); candidate.pinger = null; }
                else active++;
            }
            if (now - candidate.announced >= TTL && now >= candidate.managedUntil) {
                if (candidate.pinger != null) candidate.pinger.removeAll();
                iterator.remove(); continue;
            }
            if (candidate.kind != VanillaLanAnnouncementCodec.Kind.DEDICATED_SERVER || now < candidate.managedUntil
                    || candidate.probing || candidate.pinger != null || active >= MAX_PROBES || now - candidate.probed < PROBE_INTERVAL) continue;
            var endpoint = entry.getKey();
            var data = new ServerData(candidate.name, endpoint.getAddress().getHostAddress() + ":" + endpoint.getPort(), ServerData.Type.LAN);
            var pinger = new ServerStatusPinger(); candidate.data = data; candidate.probing = true; candidate.probed = now; active++;
            var owner = resources;
            PrivateHosting.network().supply(() -> {
                pinger.pingServer(data, () -> {}, () -> {
                    if (resources == owner && candidates.get(endpoint) == candidate && candidate.pinger == pinger) {
                        candidate.protocol = data.protocol; candidate.verified = System.nanoTime();
                    }
                }, net.minecraft.server.network.EventLoopGroupHolder.remote(false));
                return pinger;
            }).whenComplete((value, failure) -> Minecraft.getInstance().execute(() -> {
                candidate.probing = false;
                if (failure == null && resources == owner && candidates.get(endpoint) == candidate) {
                    candidate.pinger = value;
                    candidate.probed = System.nanoTime();
                } else pinger.removeAll();
            }));
        }
    }
    @Override public void close() {
        if (resources != null) resources.close();
        resources = null;
        candidates.values().forEach(candidate -> { if (candidate.pinger != null) candidate.pinger.removeAll(); });
        candidates.clear(); sessions = List.of();
    }
}
