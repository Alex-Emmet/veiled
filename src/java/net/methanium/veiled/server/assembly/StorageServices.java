package net.methanium.veiled.server.assembly;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.config.persistence.DedicatedWaitingConfigStore;
import net.methanium.veiled.config.persistence.LegacyWaitingConfigDecoder;
import net.methanium.veiled.config.persistence.WaitingConfigurationDocument;
import net.methanium.veiled.infrastructure.persistence.AtomicDocumentStore.Snapshot;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage;
import net.methanium.veiled.infrastructure.world.VeiledWorldConfig;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.persistence.MapDeletionTransactionStore;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.server.hosting.HostedServerContext;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;
import net.methanium.veiled.server.lifecycle.ShutdownDeadline;
import net.methanium.veiled.server.setup.LobbyRosterDocumentStore;
import net.methanium.veiled.server.setup.WaitingRoster;
import net.methanium.veiled.server.setup.WaitingRosterStore;
import net.minecraft.server.MinecraftServer;

/** Storage objects selected once for the dedicated or managed server. */
public record StorageServices(DedicatedWaitingConfigStore waitingStore, Optional<Snapshot<WaitingConfigurationDocument>> dedicatedWaiting,
        Path waitingPath, WaitingRosterStore rosterStore, WaitingRoster roster, LobbyRosterDocumentStore.Opened rosterFiles,
        ServerStorageServices.Paths paths, MapRepository maps,
        ServerStorageServices.WorldStores stores, VeiledWorldConfig worldConfig, MapDeletionTransactionStore deletions) {
    private static final Duration OPEN_TIMEOUT = Duration.ofSeconds(30);

    static StorageServices create(MinecraftServer server, HostedServerContext context, AssemblyRollback rollback) {
        var rosterStore = ServerStorageServices.rosterStore(context);
        var rosterFiles = loadOnWorker(server, "Veiled-Roster-Bootstrap", "Unable to open Veiled roster preferences",
            () -> LobbyRosterDocumentStore.open(rosterStore), StorageServices::closeRoster);
        rollback.own(() -> {
            FailedConstructionCleanup.retainStorage(server, closeRoster(rosterFiles));
            return true;
        });
        var roster = new WaitingRoster();
        roster.replacePreferences(rosterFiles.committed().preferences());
        var paths = ServerStorageServices.paths(context);
        Path waitingPath = (context == null ? paths.configDir().resolve("veiled") : context.storage().profileRoot())
            .resolve("waiting.json");
        var waitingStore = context == null ? new DedicatedWaitingConfigStore(waitingPath) : null;
        var dedicatedWaiting = waitingStore == null ? Optional.<Snapshot<WaitingConfigurationDocument>>empty()
            : loadOnWorker(server, "Veiled-Waiting-Bootstrap", "Unable to load waiting configuration at " + waitingPath,
                waitingStore::open, null);
        paths.log();
        Path sourceDirectory = context == null ? paths.standalonePathSourceDirectory()
            : context.storage().profileRoot().resolve("path-source");
        var source = loadOnWorker(server, "Veiled-Source-Bootstrap", "Unable to open path source storage at " + sourceDirectory,
            () -> PathSourceStorage.open(sourceDirectory, 4, 64), PathSourceStorage::close);
        rollback.own(() -> {
            FailedConstructionCleanup.retainStorage(server, source.close());
            return true;
        });
        var maps = ServerStorageServices.maps(paths, context != null, source);
        var worldConfig = ServerStorageServices.worldConfig(server, paths);
        var stores = ServerStorageServices.worldStores(paths, context != null);
        return new StorageServices(waitingStore, dedicatedWaiting, waitingPath, rosterStore, roster, rosterFiles,
            paths, maps, stores, worldConfig, ServerStorageServices.deletionTransactions(paths));
    }

    public WaitingConfig loadLegacyWaiting() throws IOException {
        return LegacyWaitingConfigDecoder.read(waitingPath);
    }

    private static CompletableFuture<Void> closeRoster(LobbyRosterDocumentStore.Opened opened) {
        return DetachedStorageDrain.releaseAfter("roster bootstrap storage",
            CompletableFuture.completedFuture(null), opened.store()).settled();
    }

    public static <T> T loadOnWorker(MinecraftServer server, String worker, String error, Callable<T> operation,
            Function<T, CompletableFuture<Void>> releaseLate) {
        try (var storage = new WorldIoExecutor(worker, 1)) {
            var deadline = ShutdownDeadline.after(OPEN_TIMEOUT, System::nanoTime);
            var work = storage.submit(operation);
            if (!deadline.await(server, work.workerFinished()::isDone)) {
                var settled = work.workerFinished().thenCompose(ignored -> work.completion().handle((opened, failure) -> {
                    if (failure != null) Veiled.LOGGER.warn("{} after the startup deadline", error, failure);
                    return failure == null && releaseLate != null
                        ? releaseLate.apply(opened) : CompletableFuture.<Void>completedFuture(null);
                }).thenCompose(Function.identity()));
                FailedConstructionCleanup.retainStorage(server, settled);
                throw new IllegalStateException(error, new TimeoutException(
                    worker + " exceeded " + OPEN_TIMEOUT.toSeconds() + " seconds and still owns its storage operation"));
            }
            return work.completion().join();
        } catch (CompletionException failure) {
            throw new IllegalStateException(error, failure.getCause());
        }
    }
}
