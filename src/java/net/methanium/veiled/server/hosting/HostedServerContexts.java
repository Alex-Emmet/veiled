package net.methanium.veiled.server.hosting;

import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.server.MinecraftServer;

/** Association is by actual server instance, never a process-wide pending context. */
public final class HostedServerContexts {
    private static final Map<MinecraftServer, HostedServerContext> CONTEXTS = new IdentityHashMap<>();
    private static final Map<MinecraftServer,RuntimeException> FAILURES=new IdentityHashMap<>();
    private HostedServerContexts() {}

    public static synchronized void bind(MinecraftServer server, HostedServerContext context) {
        if (CONTEXTS.containsKey(server)) throw new IllegalStateException("Server already has a hosting context");
        CONTEXTS.put(server, context);
    }
    public static synchronized HostedServerContext get(MinecraftServer server) { return CONTEXTS.get(server); }
    public static synchronized boolean bound(HostedServerContext context) { return CONTEXTS.values().stream().anyMatch(value -> value==context); }
    public static synchronized void failed(MinecraftServer server,RuntimeException failure) { FAILURES.put(server,failure); }
    public static synchronized RuntimeException failure(MinecraftServer server) { return FAILURES.get(server); }
    public static synchronized HostedServerContext onlyHosted() {
        if (CONTEXTS.size() > 1) throw new IllegalStateException("Only one managed voice server is supported per process");
        return CONTEXTS.isEmpty() ? null : CONTEXTS.values().iterator().next();
    }
    private static void release(MinecraftServer server) {
        FAILURES.remove(server);
        var context = CONTEXTS.remove(server);
        if (context != null) {
            try { context.source().close(); }
            finally {
                try { context.profileLease().close(); }
                catch (java.io.IOException failure) { net.methanium.veiled.Veiled.LOGGER.error("Room profile lock release failed", failure); }
            }
        }
    }

    static synchronized boolean releaseIfCurrent(MinecraftServer server, HostedServerContext expected) {
        if (CONTEXTS.get(server) != expected) return false;
        release(server);
        return true;
    }
}
