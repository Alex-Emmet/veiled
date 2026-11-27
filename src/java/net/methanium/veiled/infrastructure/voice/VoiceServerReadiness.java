package net.methanium.veiled.infrastructure.voice;

import de.maxhenkel.voicechat.api.VoicechatServerApi;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

public final class VoiceServerReadiness {
    private static final Set<VoicechatServerApi> STARTED = Collections.newSetFromMap(new IdentityHashMap<>());
    private static final Set<net.minecraft.server.MinecraftServer> SERVERS = Collections.newSetFromMap(new IdentityHashMap<>());
    private VoiceServerReadiness() {}

    static synchronized VoicechatServerApi deviceApi(SpatialVoiceSnapshot frame) {
        if (frame == null || frame.room().closing()) return null;
        if (frame.room().apiIdentity() instanceof VoicechatServerApi hosted) return STARTED.contains(hosted) ? hosted : null;
        return SERVERS.size() == 1 && STARTED.size() == 1 ? STARTED.iterator().next() : null;
    }
    public static synchronized void register(net.minecraft.server.MinecraftServer server) { SERVERS.add(server); }
    public static synchronized void unregister(net.minecraft.server.MinecraftServer server) { SERVERS.remove(server); }
    public static synchronized void started(VoicechatServerApi api) { STARTED.add(api); }
    public static synchronized void stopped(VoicechatServerApi api) { STARTED.remove(api); }
    public static synchronized boolean ready(net.minecraft.server.MinecraftServer server) {
        return SERVERS.size() == 1 && SERVERS.contains(server) && STARTED.size() == 1;
    }
}
