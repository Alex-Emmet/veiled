package net.methanium.veiled.server.hosting;

import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.server.MinecraftServer;

public final class RelayBindings {
    public record Binding(HostedServerContext context, RelayEpoch epoch) {}
    private static final Map<MinecraftServer, Binding> ACTIVE = new IdentityHashMap<>();
    private static final Map<MinecraftServer, net.methanium.veiled.hosting.protocol.session.JoinCode> CODES = new IdentityHashMap<>();
    private RelayBindings() {}
    public static synchronized void confirmCode(MinecraftServer server, HostedServerContext context, RelayEpoch epoch,
            net.methanium.veiled.hosting.protocol.session.JoinCode code) {
        if (!server.isSameThread()) throw new IllegalStateException("Code publication requires server thread");
        if (current(server, context, epoch)) CODES.put(server, code);
    }
    public static synchronized String code(MinecraftServer server) {
        var code = CODES.get(server); return code == null ? null : code.value();
    }
    public static synchronized boolean current(MinecraftServer server, HostedServerContext context, RelayEpoch epoch) {
        var binding = ACTIVE.get(server);
        return binding != null && binding.context() == context && binding.epoch().equals(epoch)
            && HostedServerContexts.get(server) == context;
    }
    public static void install(MinecraftServer server, HostedServerContext context, RelayEpoch epoch) {
        if (!server.isSameThread()) throw new IllegalStateException("Relay installation requires server thread");
        synchronized (RelayBindings.class) {
            if (HostedServerContexts.get(server) != context) throw new IllegalStateException("Host context changed");
            if (ACTIVE.containsKey(server)) throw new IllegalStateException("Relay binding already installed");
            ACTIVE.put(server, new Binding(context, epoch));
        }
    }
    public static boolean revoke(MinecraftServer server, HostedServerContext context, RelayEpoch epoch) {
        if (!server.isSameThread()) throw new IllegalStateException("Relay revocation requires server thread");
        synchronized (RelayBindings.class) {
            var binding = ACTIVE.get(server);
            if (binding == null || binding.context() != context || !binding.epoch().equals(epoch)) return false;
            ACTIVE.remove(server); CODES.remove(server);
        }
        HostedAdmissions.revokeRelay(server, epoch);
        return true;
    }
    public static void release(MinecraftServer server) {
        var binding = get(server);
        if (binding != null) revoke(server, binding.context(), binding.epoch());
    }
    public static synchronized Binding get(MinecraftServer server) { return ACTIVE.get(server); }
}
