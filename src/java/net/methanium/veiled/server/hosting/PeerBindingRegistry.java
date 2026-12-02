package net.methanium.veiled.server.hosting;

import net.methanium.veiled.hosting.protocol.admission.PeerStage;
import net.methanium.veiled.hosting.protocol.session.PeerId;
import net.methanium.veiled.hosting.protocol.session.SessionKey;

import java.net.SocketAddress;
import java.time.Duration;
import java.util.*;
import java.util.function.Consumer;
import net.methanium.veiled.hosting.protocol.*;
import net.minecraft.server.MinecraftServer;

public final class PeerBindingRegistry {
    public record Binding(RelayEpoch epoch, PeerId peer, Consumer<PeerStage> changed, long createdAt, java.util.concurrent.atomic.AtomicBoolean revoked) {
        public SessionKey session() { return epoch.remoteSession(); }
    }
    private static final Map<MinecraftServer, Map<SocketAddress, Binding>> PENDING = new IdentityHashMap<>();
    private PeerBindingRegistry() {}
    public static synchronized AutoCloseable register(MinecraftServer server, SocketAddress source, RelayEpoch epoch, PeerId peer, Consumer<PeerStage> changed) {
        var context = Objects.requireNonNull(HostedServerContexts.get(server));
        if (!RelayBindings.current(server, context, epoch)) throw new IllegalStateException("Stale relay binding");
        var bindings = PENDING.computeIfAbsent(server, ignored -> new HashMap<>());
        bindings.values().removeIf(value -> System.nanoTime() - value.createdAt() >= Duration.ofSeconds(30).toNanos());
        var binding = new Binding(epoch, peer, changed, System.nanoTime(), new java.util.concurrent.atomic.AtomicBoolean());
        if (bindings.size() >= 32 || bindings.putIfAbsent(source, binding) != null) throw new IllegalStateException("Backend binding capacity reached");
        // Retain the association until consumption or expiry so a revoked relay socket cannot become a LAN login.
        return () -> binding.revoked().set(true);
    }
    static synchronized Binding consume(MinecraftServer server, SocketAddress source) {
        var bindings = PENDING.get(server);
        var binding = bindings == null ? null : bindings.remove(source);
        return binding != null && System.nanoTime() - binding.createdAt() < Duration.ofSeconds(30).toNanos() ? binding : null;
    }
    static synchronized void clear(MinecraftServer server) { PENDING.remove(server); }
}
