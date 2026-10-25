package net.methanium.veiled.voice;

import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.acoustic.AcousticVoiceSnapshot;
import net.methanium.veiled.voice.VeiledVoicechatPlugin.VoicePacketKind;

public final class VeiledVoiceRouting {
    private static final AtomicReference<MatchVoiceRoutingSnapshot> SNAPSHOT = new AtomicReference<>(MatchVoiceRoutingSnapshot.empty());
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
    public static void publish(MatchVoiceRoutingSnapshot snapshot) { SNAPSHOT.set(snapshot); }
    public static MatchVoiceRoutingSnapshot snapshot() { return SNAPSHOT.get(); }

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
        SNAPSHOT.set(MatchVoiceRoutingSnapshot.empty());
        ENTITY_PROXIMITY.set(0);
        LOCATIONAL_PROXIMITY.set(0);
        STATIC_PROXIMITY.set(0);
        ALLOWED.set(0);
        CANCELLED.set(0);
        BYPASS_CANCELLED.set(0);
        UNKNOWN_MATCH_SOURCE_CANCELLED.set(0);
        LAST_UNKNOWN_MATCH_SOURCE.set("none");
    }
}
