package net.methanium.veiled.infrastructure.world.hosting;

import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import net.methanium.veiled.infrastructure.world.WorldLease;
import net.methanium.veiled.infrastructure.world.WorldLifecycleOwnership;
import net.methanium.veiled.infrastructure.world.runtime.DynamicDimensionBackend;
import net.methanium.veiled.infrastructure.world.runtime.RuntimeDimensionIds;
import net.methanium.veiled.server.lobby.bootstrap.InstalledLobby;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;

/** Server-thread ownership of runtime leases and their level identities. */
public final class RuntimeLeaseRegistry {
    private final MinecraftServer server;
    private final DynamicDimensionBackend backend;
    private final InstalledLobby primary;
    private final Map<String, WorldLease> leases = new HashMap<>();

    public RuntimeLeaseRegistry(MinecraftServer server, DynamicDimensionBackend backend, InstalledLobby primary) {
        this.server = server;
        this.backend = backend;
        this.primary = primary;
    }
    public Collection<WorldLease> values() { return java.util.List.copyOf(leases.values()); }
    public int size() { return leases.size(); }

    public Map<WorldPurpose, Integer> countByPurpose() {
        var counts = new EnumMap<WorldPurpose, Integer>(WorldPurpose.class);
        for (var lease : leases.values()) counts.merge(lease.purpose(), 1, Integer::sum);
        return counts;
    }

    public boolean contains(String id) { return leases.containsKey(id); }
    public WorldLease get(String id) { return leases.get(id); }

    public void install(WorldLease lease) {
        requireServerThread();
        if (leases.values().stream().anyMatch(existing -> existing.level() == lease.level()))
            throw new IllegalStateException("Level already leased");
        requireLevel(lease);
        if (leases.putIfAbsent(lease.id(), lease) != null) throw new IllegalStateException("World already leased: " + lease.id());
    }

    public void remove(WorldLease lease) {
        requireServerThread();
        if (leases.get(lease.id()) != lease || !leases.remove(lease.id(), lease)) throw new IllegalStateException("World lease changed: " + lease.id());
    }

    public WorldLease require(RuntimeMap runtime, WorldPurpose expected) {
        var lease = leases.get(runtime.runtimeId());
        if (lease == null) throw new IllegalStateException("No world lease: " + runtime.runtimeId());
        if (lease.purpose() != expected || runtime.purpose() != expected) throw new IllegalStateException("World lease purpose mismatch: " + lease.purpose());
        if (lease.level() != runtime.level()) throw new IllegalStateException("Runtime level does not match lease");
        requireLevel(lease);
        if (lease.ownership() == WorldLifecycleOwnership.SERVER_PRIMARY && !primary.release().definition().equals(runtime.definition()))
            throw new IllegalStateException("Primary lobby definition does not match installation");
        return lease;
    }

    private void requireLevel(WorldLease lease) {
        var level = lease.level();
        if (lease.ownership() == WorldLifecycleOwnership.SERVER_PRIMARY) {
            if (primary == null || lease.purpose() != WorldPurpose.LOBBY || !level.dimension().equals(Level.OVERWORLD)
                    || server.overworld() != level || server.getLevel(Level.OVERWORLD) != level)
                throw new IllegalStateException("Primary lobby level does not match lease");
        } else if (!RuntimeDimensionIds.isRuntime(level) || !backend.ownsRuntime(lease.id(), level)) {
            throw new IllegalStateException("Disposable level does not match backend runtime");
        }
    }

    private void requireServerThread() {
        if (!server.isSameThread()) throw new IllegalStateException("World host mutation outside server thread");
    }
}
