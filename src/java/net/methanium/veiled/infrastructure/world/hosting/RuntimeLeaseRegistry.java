package net.methanium.veiled.infrastructure.world.hosting;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import net.methanium.veiled.infrastructure.world.WorldLease;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.minecraft.server.MinecraftServer;

/** Server-thread ownership of runtime leases and their level identities. */
public final class RuntimeLeaseRegistry {
    private final MinecraftServer server;
    private final Map<String, WorldLease> leases = new HashMap<>();

    public RuntimeLeaseRegistry(MinecraftServer server) { this.server = server; }
    public Collection<WorldLease> values() { return java.util.List.copyOf(leases.values()); }
    public int size() { return leases.size(); }
    public boolean contains(String id) { return leases.containsKey(id); }
    public WorldLease get(String id) { return leases.get(id); }

    public void install(WorldLease lease) {
        requireServerThread();
        if (leases.putIfAbsent(lease.id(), lease) != null) throw new IllegalStateException("World already leased: " + lease.id());
    }

    public void remove(WorldLease lease) {
        requireServerThread();
        if (!leases.remove(lease.id(), lease)) throw new IllegalStateException("World lease changed: " + lease.id());
    }

    public WorldLease require(RuntimeMap runtime, WorldPurpose expected) {
        var lease = leases.get(runtime.runtimeId());
        if (lease == null) throw new IllegalStateException("No world lease: " + runtime.runtimeId());
        if (lease.purpose() != expected) throw new IllegalStateException("World lease purpose mismatch: " + lease.purpose());
        if (lease.level() != runtime.level()) throw new IllegalStateException("Runtime level does not match lease");
        return lease;
    }

    private void requireServerThread() {
        if (!server.isSameThread()) throw new IllegalStateException("World host mutation outside server thread");
    }
}
