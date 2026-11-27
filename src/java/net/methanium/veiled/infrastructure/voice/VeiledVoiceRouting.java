package net.methanium.veiled.infrastructure.voice;

import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.infrastructure.voice.VeiledVoicechatPlugin.VoicePacketKind;

public final class VeiledVoiceRouting {
    private static final AtomicReference<java.util.Map<java.util.UUID, SpatialVoiceSnapshot>> SERVERS = new AtomicReference<>(java.util.Map.of());
    public static void publish(java.util.UUID server, SpatialVoiceSnapshot snapshot) {
        SERVERS.updateAndGet(previous -> { var next = new java.util.HashMap<>(previous); next.put(server, snapshot); return java.util.Map.copyOf(next); });
    }
    public static void remove(java.util.UUID server) {
        DeviceVoiceRouting.clear(server);
        SERVERS.updateAndGet(previous -> { var next = new java.util.HashMap<>(previous); next.remove(server); return java.util.Map.copyOf(next); });
    }
    public static java.util.Map<java.util.UUID, SpatialVoiceSnapshot> servers() { return SERVERS.get(); }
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
        DeviceVoiceRouting.clear();
        SERVERS.set(java.util.Map.of());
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
