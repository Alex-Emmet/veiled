package net.methanium.veiled.voice;

import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.acoustic.AcousticVoiceSnapshot;
import net.methanium.veiled.voice.VeiledVoicechatPlugin.VoicePacketKind;

public final class VeiledVoiceRouting {
    private static final AtomicReference<java.util.Map<java.util.UUID, SpatialVoiceSnapshot>> SERVERS = new AtomicReference<>(java.util.Map.of());
    private static volatile boolean scopedRouting;
    public static boolean scopedRouting() { return scopedRouting; }
    public static void publish(java.util.UUID server, SpatialVoiceSnapshot snapshot) {
        scopedRouting = true;
        SERVERS.updateAndGet(previous -> { var next = new java.util.HashMap<>(previous); next.put(server, snapshot); return java.util.Map.copyOf(next); });
        refreshDiagnosticSnapshot();
    }
    public static void remove(java.util.UUID server) {
        SERVERS.updateAndGet(previous -> { var next = new java.util.HashMap<>(previous); next.remove(server); return java.util.Map.copyOf(next); });
        refreshDiagnosticSnapshot();
    }
    public static java.util.Map<java.util.UUID, SpatialVoiceSnapshot> servers() { return SERVERS.get(); }
    private static void refreshDiagnosticSnapshot() {
        var participants = new java.util.HashSet<java.util.UUID>();
        var observers = new java.util.HashSet<java.util.UUID>();
        var administrators = new java.util.HashSet<java.util.UUID>();
        var pending = new java.util.HashSet<java.util.UUID>();
        var audible = new java.util.HashMap<java.util.UUID, java.util.Set<java.util.UUID>>();
        for (var server : SERVERS.get().values()) {
            for (var entry : server.connections().entrySet()) {
                var member = entry.getValue();
                if (!member.managed()) continue;
                switch (member.role()) {
                    case PARTICIPANT -> participants.add(member.playerId());
                    case OBSERVER -> observers.add(member.playerId());
                    case ADMINISTRATOR -> administrators.add(member.playerId());
                }
                if (!member.mayTransmit()) pending.add(member.playerId());
                var listeners = new java.util.HashSet<java.util.UUID>();
                for (var target : server.connections().entrySet()) {
                    if (server.proximity(entry.getKey(), target.getKey()) == SpatialVoiceSnapshot.Decision.ALLOW)
                        listeners.add(target.getValue().playerId());
                }
                if (member.role() != SpatialVoiceSnapshot.Role.OBSERVER) audible.put(member.playerId(), listeners);
            }
        }
        publish(new MatchVoiceRoutingSnapshot(participants, observers, administrators, audible, pending));
    }
    public record RoutingSnapshot(MatchVoiceRoutingSnapshot match, RoomVoiceRoutingSnapshot room) {}
    private static final AtomicReference<RoutingSnapshot> SNAPSHOT = new AtomicReference<>(
        new RoutingSnapshot(MatchVoiceRoutingSnapshot.empty(), RoomVoiceRoutingSnapshot.publicLobby()));
    private static final AtomicBoolean PLUGIN_REGISTERED = new AtomicBoolean();
    private static final AtomicLong ENTITY_PROXIMITY = new AtomicLong();
    private static final AtomicLong LOCATIONAL_PROXIMITY = new AtomicLong();
    private static final AtomicLong STATIC_PROXIMITY = new AtomicLong();
    private static final AtomicLong ALLOWED = new AtomicLong();
    private static final AtomicLong CANCELLED = new AtomicLong();
    private static final AtomicLong BYPASS_CANCELLED = new AtomicLong();
    private static final AtomicLong UNKNOWN_MATCH_SOURCE_CANCELLED = new AtomicLong();
    private static final AtomicReference<String> LAST_UNKNOWN_MATCH_SOURCE = new AtomicReference<>("none");
    private VeiledVoiceRouting() {}
    public static void publish(AcousticVoiceSnapshot snapshot) {
        publish(new MatchVoiceRoutingSnapshot(snapshot.participants(), java.util.Set.of(), java.util.Set.of(),
            snapshot.audible(), snapshot.pendingSources()));
    }
    public static void publish(MatchVoiceRoutingSnapshot snapshot) { SNAPSHOT.updateAndGet(previous -> new RoutingSnapshot(snapshot, previous.room())); }
    public static void publishRoom(RoomVoiceRoutingSnapshot snapshot) { SNAPSHOT.updateAndGet(previous -> new RoutingSnapshot(previous.match(), snapshot)); }
    public static RoutingSnapshot routingSnapshot() { return SNAPSHOT.get(); }
    public static MatchVoiceRoutingSnapshot snapshot() { return SNAPSHOT.get().match(); }

    public static void associateObservers(java.util.Collection<net.methanium.veiled.server.audience.ObserverEntry> entries) {
        var normal = new java.util.HashSet<java.util.UUID>();
        var admin = new java.util.HashSet<java.util.UUID>();
        entries.forEach(e -> (e.administrative() ? admin : normal).add(e.playerId()));
        var previous = snapshot();
        publish(new MatchVoiceRoutingSnapshot(previous.participants(), normal, admin, java.util.Map.of(), java.util.Set.of()));
    }
    public static void markPluginRegistered() { PLUGIN_REGISTERED.set(true); }

    static void recordProximity(VoicePacketKind kind, boolean allowed) {
        switch (kind) {
            case ENTITY -> ENTITY_PROXIMITY.incrementAndGet();
            case LOCATIONAL -> LOCATIONAL_PROXIMITY.incrementAndGet();
            case STATIC -> STATIC_PROXIMITY.incrementAndGet();
        }
        if (allowed) ALLOWED.incrementAndGet();
        else CANCELLED.incrementAndGet();
    }

    static void recordBypassCancellation() { BYPASS_CANCELLED.incrementAndGet(); }

    static void recordUnhandledMatchSource(String source) {
        UNKNOWN_MATCH_SOURCE_CANCELLED.incrementAndGet();
        LAST_UNKNOWN_MATCH_SOURCE.set(source == null ? "null" : source);
    }

    public static VoiceRoutingMetrics metrics() {
        return new VoiceRoutingMetrics(PLUGIN_REGISTERED.get(), ENTITY_PROXIMITY.get(), LOCATIONAL_PROXIMITY.get(),
            STATIC_PROXIMITY.get(), ALLOWED.get(), CANCELLED.get(), BYPASS_CANCELLED.get(),
            UNKNOWN_MATCH_SOURCE_CANCELLED.get(), LAST_UNKNOWN_MATCH_SOURCE.get());
    }

    public static void clear() {
        SERVERS.set(java.util.Map.of());
        scopedRouting = false;
        SNAPSHOT.updateAndGet(previous -> new RoutingSnapshot(MatchVoiceRoutingSnapshot.empty(), previous.room()));
        ENTITY_PROXIMITY.set(0);
        LOCATIONAL_PROXIMITY.set(0);
        STATIC_PROXIMITY.set(0);
        ALLOWED.set(0);
        CANCELLED.set(0);
        BYPASS_CANCELLED.set(0);
        UNKNOWN_MATCH_SOURCE_CANCELLED.set(0);
        LAST_UNKNOWN_MATCH_SOURCE.set("none");
    }
    public static void clearRoom(java.util.UUID epoch) {
        SNAPSHOT.updateAndGet(previous -> java.util.Objects.equals(previous.room().epoch(), epoch)
            ? new RoutingSnapshot(previous.match(), RoomVoiceRoutingSnapshot.publicLobby()) : previous);
    }
}
