package net.methanium.veiled.server.assembly;

import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.config.persistence.ConfigStore;
import net.methanium.veiled.infrastructure.world.VeiledWorldConfig;
import net.methanium.veiled.map.persistence.MapDeletionTransactionStore;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.server.hosting.HostedServerContext;
import net.methanium.veiled.server.setup.WaitingRoster;
import net.methanium.veiled.server.setup.WaitingRosterStore;
import net.minecraft.server.MinecraftServer;

/** Storage objects selected once for the dedicated or managed server. */
public record StorageServices(ConfigStore config, WaitingRosterStore rosterStore, WaitingRoster roster,
        boolean persistedWaiting, WaitingConfig waiting, ServerStorageServices.Paths paths, MapRepository maps,
        ServerStorageServices.WorldStores stores, VeiledWorldConfig worldConfig, MapDeletionTransactionStore deletions) {
    static StorageServices create(MinecraftServer server, HostedServerContext context) {
        var config = ServerStorageServices.configStore(context);
        var rosterStore = ServerStorageServices.rosterStore(context);
        var roster = rosterStore.load();
        boolean persistedWaiting = config.waitingExists();
        var waiting = config.loadWaiting();
        var paths = ServerStorageServices.paths(context);
        paths.log();
        var maps = ServerStorageServices.maps(paths, context != null);
        var worldConfig = ServerStorageServices.worldConfig(server, paths);
        var stores = ServerStorageServices.worldStores(paths, context != null);
        return new StorageServices(config, rosterStore, roster, persistedWaiting, waiting, paths, maps,
            stores, worldConfig, ServerStorageServices.deletionTransactions(paths));
    }
}
