package net.methanium.veiled.server.hosting.map;
import net.methanium.veiled.server.WaitingConfigurationCoordinator;

import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.WaitingConfig;

import net.methanium.veiled.hosting.catalogue.CatalogueException;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackageWorkPhase;
import net.methanium.veiled.hosting.catalogue.archive.StorageBudget;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;

import net.methanium.veiled.server.runtime.*;
import net.methanium.veiled.server.presentation.MatchPacketSender;
import net.methanium.veiled.server.setup.*;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload;
import net.methanium.veiled.network.payload.setup.map.SelectionLedgerPayload;
import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.network.payload.setup.map.HostedMapProgressPayload;
import net.methanium.veiled.hosting.HostCompatibility;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.map.packageio.InstalledPackageRegistry;
import net.methanium.veiled.server.hosting.HostedRoomStateStore;
import net.methanium.veiled.server.hosting.HostedServerContext;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

/** Server-thread selection ownership, with serialized off-thread validation and snapshot writes. */
public final class HostedMapService implements AutoCloseable {
    public record Capabilities(java.util.function.Supplier<UUID> roomEpoch,
            java.util.function.BooleanSupplier waitingOperational,
            WaitingConfigurationCoordinator configuration, MatchPacketSender packets) {}
    private Capabilities capabilities;
    private final net.minecraft.server.MinecraftServer server;
    private final RoomCommitCoordinator room;
    private final InstalledPackageRegistry packages;
    private final HostedServerContext context;
    private final PackagePreparationService preparation;
    private final HostedMapSelectionService selection;
    private boolean closing;
    private CompletableFuture<Void> contentStopped;
    private CompletableFuture<Void> storageDrained;
    private final net.methanium.veiled.server.hosting.map.HostedMapProgressPublisher progress;

    public HostedMapService(net.minecraft.server.MinecraftServer server, HostedServerContext context, WaitingConfig legacy,
            net.methanium.veiled.server.assembly.AssemblyRollback rollback) {
        this.room = new RoomCommitCoordinator(new HostedRoomStateStore(context.storage().profileRoot().resolve("room.json")),
            snapshot -> capabilities.configuration().adoptHostedSnapshot(snapshot), this::publishCommittedSelection,
            this::markUncertain,
            () -> closing);
        var storageRollback = rollback.own(() -> room.storage.drain().isDone());
        this.server = server;
        this.progress = new net.methanium.veiled.server.hosting.map.HostedMapProgressPublisher(server);
        this.context = context;
        packages = new InstalledPackageRegistry(context.storage().installedPackages());
        preparation = new PackagePreparationService(server, packages, context.storage().installedPackages());
        selection = new HostedMapSelectionService(server, room, preparation, () -> capabilities, () -> closing, this::publishProgress);
        var initial = context.source();
        var restore = room.storage.supply(() -> net.methanium.veiled.server.hosting.HostedBootstrapResolver.resolve(context, legacy));
        server.managedBlock(restore::isDone);
        try {
            room.snapshot = restore.join();
            if(!initial.selection().equals(room.snapshot.selection()) || !initial.release().releaseId().equals(room.snapshot.releaseId()))
                throw new java.util.concurrent.CompletionException(new net.methanium.veiled.server.hosting.HostedBootstrapResolver.IntentMismatchException());
            room.source = initial.retain();
            rollback.own(() -> { room.source.close(); return true; });
            rollback.prioritize(storageRollback);
            // Bootstrap ownership ends here. Match and room sources now retain their own pins.
            initial.close();
        } catch (RuntimeException | Error failure) {
            preparation.shutdownNow();
            var drained = room.storage.drain();
            server.managedBlock(drained::isDone);
            try { drained.join(); }
            catch (RuntimeException cleanup) { if (cleanup != failure) failure.addSuppressed(cleanup); }
            if (room.source != null) {
                net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup.closeAfterFailure(room.source, failure);
            }
            throw failure;
        }
    }

    public void bind(Capabilities capabilities) {
        if (this.capabilities != null) throw new IllegalStateException("Hosted map service already bound");
        this.capabilities = java.util.Objects.requireNonNull(capabilities);
    }
    public void start() { publishCommittedSelection(); }

    private void markUncertain() {
        if (selection.displayed != null && selection.displayed.phase == PackageWorkPhase.COMMITTING)
            selection.displayed.error = "error.veiled.setup.storage_uncertain";
    }

    public InstalledPackageRegistry.Lease source() { return room.source; }
    public HostedRoomStateStore.Snapshot snapshot() { return room.snapshot; }
    public boolean blocked() { return room.busy || room.uncertain != null; }
    public boolean startBlocked() { return blocked() || selection.candidate != null; }

    public void discover(ServerPlayer actor, SelectionLedgerPayload.Discover request) { selection.discover(actor, request); }

    public void refresh(ServerPlayer actor, SelectionLedgerPayload.Refresh request) { selection.refresh(actor, request); }

    public void retireSelectionScope(ServerPlayer actor) { selection.retire(actor); }

    public void select(ServerPlayer actor, SelectHostedMapPayload command) { selection.select(actor, command); }

    public void cancel(ServerPlayer actor, HostedMapProgressPayload.Cancel request) { selection.cancel(actor, request); }

    public void publishProgress() {
        publishCommittedSelection();
        var job = selection.displayed;
        boolean cancellable = job != null && selection.candidate == job && !blocked() && job.phase != PackageWorkPhase.COMMITTING;
        var next = job == null
            ? new HostedMapProgressPayload(capabilities.roomEpoch().get(), 0, null, "", "", PackageWorkPhase.IDLE, 0, -1, false, "")
            : new HostedMapProgressPayload(capabilities.roomEpoch().get(), 0, job.jobId, job.command.releaseId(), job.name,
                job.phase, job.received, job.expected, cancellable, job.error);
        progress.publish(next, capabilities.packets());
    }

    public CompletableFuture<Void> commit(WaitingConfig config, UUID operation, String digest) {
        if (blocked()) throw VeiledOperationException.translated("error.veiled.setup.saving");
        var next = new HostedRoomStateStore.Snapshot(1, UUID.randomUUID(), room.snapshot.releaseId(), room.snapshot.selection(), config,
            room.snapshot.configRevision() + 1, room.snapshot.selectionRevision(), operation, digest);
        return persist(next, null);
    }

    public CompletableFuture<Void> verifySnapshot() {
        return room.verifySnapshot();
    }

    private CompletableFuture<Void> persist(HostedRoomStateStore.Snapshot next, InstalledPackageRegistry.Lease candidate) {
        return room.persist(next, candidate);
    }

    public void tickPersistence() {
        selection.pruneScopes();
        room.tickPersistence();
    }

    private void publishCommittedSelection() {
        context.advertisement().set(room.source==null?null:new net.methanium.veiled.server.hosting.HostedMapAdvertisement(
            capabilities.roomEpoch().get(),room.snapshot.selectionRevision(),room.source.release().releaseId(),room.source.release().displayName(),room.source.selection()));
    }

    @Override public void close() {
        if (!closing) {
            closing = true;
            selection.close();
            preparation.shutdown();
            contentStopped = room.storage.supply(() -> {
                preparation.awaitTermination();
                return null;
            });
        }
        server.managedBlock(contentStopped::isDone);
        contentStopped.join();
        if (storageDrained == null) storageDrained = room.storage.drain();
        server.managedBlock(storageDrained::isDone);
        storageDrained.join();
        tickPersistence();
        preparation.closePrepared(room.source, room.uncertainSource);
        if (room.uncertain != null) {
            var result = room.store.reconcile(room.uncertain);
            if (result instanceof HostedRoomStateStore.WriteResult.Uncertain failed)
                net.methanium.veiled.Veiled.LOGGER.error("Room snapshot requires recovery on next startup", failed.cause());
        }
        if (room.uncertainSource != null) room.uncertainSource.close();
        if (room.source != null) room.source.close();
    }
}
