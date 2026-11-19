package net.methanium.veiled.server.assembly;

import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.hosting.HostedServerContext;
import net.minecraft.server.MinecraftServer;

public final class GameManagerAssembly {
    private GameManagerAssembly() {}

    public static GameManager create(MinecraftServer server, HostedServerContext context) {
        var rollback = new AssemblyRollback();
        try {
            var content = ContentServices.create(rollback);
            var storage = StorageServices.create(server, context);
            var mapStorage = new net.methanium.veiled.map.persistence.MapStorageCoordinator();
            var storageOwner = rollback.own(() -> { if (mapStorage.busy()) return false; mapStorage.close(); return true; });
            var hostedMaps = context == null ? null : new net.methanium.veiled.server.hosting.map.HostedMapService(server, context, storage.waiting(), rollback);
            if (hostedMaps != null) rollback.own(() -> { hostedMaps.close(); return true; });
            var world = WorldServices.create(server, context, storage, mapStorage, rollback);
            var editor = EditorServices.create(server, storage.maps());
            var runtime = new net.methanium.veiled.server.lifecycle.MatchRuntimeOwner(server);
            var nextTick = new net.methanium.veiled.server.runtime.ServerNextTickQueue();
            rollback.prioritize(storageOwner);
            var manager = new GameManager(server, context);
            manager.installServices(rollback, content, storage, mapStorage, hostedMaps, world, editor, runtime, nextTick);
            manager.completeAssembly();
            rollback.transfer();
            return manager;
        } catch (RuntimeException | Error failure) {
            rollback.unwind(server, failure);
            throw failure;
        }
    }
}
