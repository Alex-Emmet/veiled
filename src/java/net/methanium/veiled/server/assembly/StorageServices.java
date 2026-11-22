package net.methanium.veiled.server.assembly;

import net.methanium.veiled.config.model.WaitingConfig;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import net.methanium.veiled.config.persistence.DedicatedWaitingConfigStore;
import net.methanium.veiled.config.persistence.LegacyWaitingConfigDecoder;
import net.methanium.veiled.config.persistence.WaitingConfigurationDocument;
import net.methanium.veiled.infrastructure.persistence.AtomicDocumentStore.Snapshot;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.infrastructure.world.VeiledWorldConfig;
import net.methanium.veiled.map.persistence.MapDeletionTransactionStore;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.server.hosting.HostedServerContext;
import net.methanium.veiled.server.setup.WaitingRoster;
import net.methanium.veiled.server.setup.WaitingRosterStore;
import net.methanium.veiled.server.setup.LobbyRosterDocumentStore;
import net.minecraft.server.MinecraftServer;

/** Storage objects selected once for the dedicated or managed server. */
public record StorageServices(DedicatedWaitingConfigStore waitingStore, Optional<Snapshot<WaitingConfigurationDocument>> dedicatedWaiting,
        Path waitingPath, WaitingRosterStore rosterStore, WaitingRoster roster, LobbyRosterDocumentStore.Opened rosterFiles,
        ServerStorageServices.Paths paths, MapRepository maps,
        ServerStorageServices.WorldStores stores, VeiledWorldConfig worldConfig, MapDeletionTransactionStore deletions) {
    static StorageServices create(MinecraftServer server, HostedServerContext context, AssemblyRollback rollback) {
        var rosterStore = ServerStorageServices.rosterStore(context);
        LobbyRosterDocumentStore.Opened rosterFiles;
        try {
            rosterFiles = LobbyRosterDocumentStore.open(rosterStore);
        } catch (java.io.IOException failure) {
            throw new IllegalStateException("Unable to open Veiled roster preferences", failure);
        }
        rollback.own(() -> {
            try { rosterFiles.store().close(); }
            catch (java.io.IOException failure) { throw new IllegalStateException("Could not release roster storage", failure); }
            return true;
        });
        var roster = new WaitingRoster();
        roster.replacePreferences(rosterFiles.committed().preferences());
        var paths = ServerStorageServices.paths(context);
        Path waitingPath = (context == null ? paths.configDir().resolve("veiled") : context.storage().profileRoot())
            .resolve("waiting.json");
        var waitingStore = context == null ? new DedicatedWaitingConfigStore(waitingPath) : null;
        var dedicatedWaiting = waitingStore == null ? Optional.<Snapshot<WaitingConfigurationDocument>>empty()
            : openDedicatedWaiting(server, waitingStore, waitingPath);
        paths.log();
        var maps = ServerStorageServices.maps(paths, context != null);
        var worldConfig = ServerStorageServices.worldConfig(server, paths);
        var stores = ServerStorageServices.worldStores(paths, context != null);
        return new StorageServices(waitingStore, dedicatedWaiting, waitingPath, rosterStore, roster, rosterFiles,
            paths, maps, stores, worldConfig, ServerStorageServices.deletionTransactions(paths));
    }

    public WaitingConfig loadLegacyWaiting() throws IOException {
        return LegacyWaitingConfigDecoder.read(waitingPath);
    }

    private static Optional<Snapshot<WaitingConfigurationDocument>> openDedicatedWaiting(MinecraftServer server,
            DedicatedWaitingConfigStore store, Path path) {
        try (var storage = new WorldIoExecutor("Veiled-Waiting-Bootstrap", 1)) {
            var work = storage.submit(store::open);
            server.managedBlock(work.workerFinished()::isDone);
            return work.completion().join();
        } catch (java.util.concurrent.CompletionException failure) {
            throw new IllegalStateException("Unable to load waiting configuration at " + path, failure.getCause());
        }
    }
}
