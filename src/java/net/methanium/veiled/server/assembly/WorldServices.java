package net.methanium.veiled.server.assembly;

import net.methanium.veiled.infrastructure.world.WorldHost;
import net.methanium.veiled.map.persistence.MapSaveRecovery;
import net.methanium.veiled.map.persistence.MapStorageCoordinator;
import net.methanium.veiled.server.hosting.HostedServerContext;
import net.methanium.veiled.server.lobby.LobbyReleaseStore;
import net.methanium.veiled.server.lobby.PublicLobbyCoordinator;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyBootstrap;
import net.methanium.veiled.server.runtime.MapRecoveryCoordinator;
import net.minecraft.server.MinecraftServer;

/** Storage-backed world services created before the manager is published. */
public record WorldServices(WorldHost host, LobbyReleaseStore lobbyReleases, MapSaveRecovery recovery,
        MapRecoveryCoordinator mapRecovery, PublicLobbyCoordinator publicLobby) {
    static WorldServices create(MinecraftServer server, HostedServerContext context, StorageServices storage,
            MapStorageCoordinator mapStorage, AssemblyRollback rollback) {
        var paths = storage.paths();
        var stores = storage.stores();
        var host = ServerStorageServices.worldHost(server, paths, stores, storage.worldConfig(), rollback);
        host.recoveryLocation();
        var startup = PrimaryLobbyBootstrap.startup(server);
        var inventory = context != null ? LobbyReleaseStore.InventoryStartup.IGNORE
            : startup.applicable() ? LobbyReleaseStore.InventoryStartup.SCAN : LobbyReleaseStore.InventoryStartup.DEFER;
        var releases = new LobbyReleaseStore(paths.worldRoot().resolveSibling("lobby-releases"), paths.worldRoot(),
            stores.templates(), stores.acoustics(), host.artifactPins(), inventory, storage.maps(), null);
        var recovery = new MapSaveRecovery(storage.maps(), stores.templates(), stores.acoustics(), stores.saves(), host.artifactPins());
        var mapRecovery = new MapRecoveryCoordinator(server, storage.maps(), stores.templates(), stores.acoustics(),
            storage.deletions(), stores.saves(), host, mapStorage, recovery);
        if (context == null) recovery.recover();
        var lobby = new PublicLobbyCoordinator(server, host, PrimaryLobbyBootstrap.find(server), startup.config());
        if (context == null) mapRecovery.recoverMapDeletions();
        net.methanium.veiled.server.connection.PlayerDataSafety.repairServerDirectory(server, host.waitingAnchor());
        return new WorldServices(host, releases, recovery, mapRecovery, lobby);
    }
}
