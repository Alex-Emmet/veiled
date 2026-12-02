package net.methanium.veiled.server.assembly;

import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.hosting.HostedServerContext;
import net.methanium.veiled.server.lifecycle.ShutdownDeadline;
import net.minecraft.server.MinecraftServer;

public final class GameManagerAssembly {
    private GameManagerAssembly() {}

    public static GameManager create(MinecraftServer server, HostedServerContext context) {
        var rollback = new AssemblyRollback();
        try {
            var content = ContentServices.create(rollback);
            var storage = StorageServices.create(server, context, rollback);
            var mapStorage = new net.methanium.veiled.map.persistence.MapStorageCoordinator();
            var storageOwner = rollback.own("map storage", () -> { if (mapStorage.busy()) return false; mapStorage.close(); return true; });
            var hostedMaps = context == null ? null : new net.methanium.veiled.server.hosting.map.HostedMapService(server, context, storage::loadLegacyWaiting, rollback);
            if (hostedMaps != null) rollback.own("hosted maps", () -> hostedMaps
                .finishShutdown(new ShutdownDeadline(System.nanoTime(), System::nanoTime)).isSettled());
            var world = WorldServices.create(server, context, storage, mapStorage, rollback);
            var editor = EditorServices.create(server, storage.maps(), world.host());
            var runtime = new net.methanium.veiled.server.lifecycle.MatchRuntimeOwner(server);
            var nextTick = new net.methanium.veiled.server.runtime.ServerNextTickQueue();
            rollback.prioritize(storageOwner);
            var manager = net.methanium.veiled.server.GameManagerComposition.create(server, context, rollback, content, storage, mapStorage, hostedMaps,
                world, editor, runtime, nextTick);
            rollback.transfer();
            return manager;
        } catch (RuntimeException | Error failure) {
            rollback.unwind(server, failure);
            throw failure;
        }
    }
}
