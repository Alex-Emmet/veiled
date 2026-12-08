package net.methanium.veiled.server.hosting.map;

import java.io.IOException;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.server.hosting.HostedBootstrapResolver;
import net.methanium.veiled.hosting.catalogue.archive.PackageWorkPhase;
import net.methanium.veiled.map.packageio.InstalledPackageRegistry;
import net.methanium.veiled.network.payload.setup.map.HostedMapProgressPayload;
import net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload;
import net.methanium.veiled.network.payload.setup.map.SelectionLedgerPayload;
import net.methanium.veiled.server.WaitingConfigurationCoordinator;
import net.methanium.veiled.server.assembly.StorageServices;
import net.methanium.veiled.server.hosting.HostedRoomStateStore;
import net.methanium.veiled.server.hosting.HostedServerContext;
import net.methanium.veiled.server.lifecycle.DrainOutcome;
import net.methanium.veiled.server.lifecycle.ShutdownDeadline;
import net.methanium.veiled.server.presentation.MatchPacketSender;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.minecraft.server.level.ServerPlayer;

/** Server-thread selection ownership, with serialized off-thread validation and snapshot writes. */
public final class HostedMapService implements AutoCloseable {
    public static final class UnresolvedShutdownException extends IOException {
        UnresolvedShutdownException(String message, Throwable cause) {
            super(message, cause);
        }
    }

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
    private boolean closed;
    private CompletableFuture<Void> storageDrained;
    private CompletableFuture<Void> packagesDrained;
    private final net.methanium.veiled.server.hosting.map.HostedMapProgressPublisher progress;

    public HostedMapService(net.minecraft.server.MinecraftServer server, HostedServerContext context,
            HostedBootstrapResolver.LegacyWaiting legacy,
            net.methanium.veiled.server.assembly.AssemblyRollback rollback) {
        this.room = new RoomCommitCoordinator(new HostedRoomStateStore(context.storage().profileRoot().resolve("room.json")),
            snapshot -> capabilities.configuration().adoptHostedSnapshot(snapshot), this::publishCommittedState,
            this::markUncertain,
            () -> closing, server::isSameThread);
        var storageRollback = rollback.own("hosted room storage", () -> room.storage.drain().isDone());
        this.server = server;
        this.progress = new net.methanium.veiled.server.hosting.map.HostedMapProgressPublisher(server);
        this.context = context;
        packages = new InstalledPackageRegistry(context.storage().installedPackages());
        preparation = new PackagePreparationService(server, packages, context.storage().installedPackages());
        selection = new HostedMapSelectionService(server, room, preparation, () -> capabilities, () -> closing, this::publishProgress);
        var initial = context.source();
        try {
            room.snapshot = StorageServices.loadOnWorker(server, "Veiled-Hosted-Room-Bootstrap",
                "Unable to open hosted room storage", () -> HostedBootstrapResolver.resolve(context, legacy), null);
            if(!initial.selection().equals(room.snapshot.selection()) || !initial.release().releaseId().equals(room.snapshot.releaseId()))
                throw new java.util.concurrent.CompletionException(new net.methanium.veiled.server.hosting.HostedBootstrapResolver.IntentMismatchException());
            var retained = initial.retain();
            room.source = retained;
            rollback.ownStorage("hosted map context", retained::requestRelease);
            rollback.prioritize(storageRollback);
            // Bootstrap ownership ends here. Match and room sources now retain their own pins.
            initial.requestRelease();
        } catch (RuntimeException | Error failure) {
            preparation.shutdownNow();
            if (room.source != null) room.closeLease(room.source);
            throw failure;
        }
    }

    public void bind(Capabilities capabilities) {
        if (this.capabilities != null) throw new IllegalStateException("Hosted map service already bound");
        this.capabilities = Objects.requireNonNull(capabilities);
    }
    public void start() { publishCommittedSelection(); }

    private void markUncertain() {
        if (selection.displayed != null && selection.displayed.phase == PackageWorkPhase.COMMITTING)
            selection.displayed.error = "error.veiled.setup.storage_uncertain";
    }

    public InstalledPackageRegistry.Lease source() { return room.source; }
    public HostedRoomStateStore.Snapshot snapshot() { return room.snapshot; }
    public boolean blocked() { return room.blocked(); }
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
            Math.incrementExact(room.snapshot.configRevision()), room.snapshot.selectionRevision(), operation, digest);
        return room.persist(next, null);
    }

    public CompletableFuture<Void> verifySnapshot() {
        return room.verifySnapshot();
    }

    public void tickPersistence() {
        if (capabilities != null && !closing) selection.pruneScopes();
        room.tickPersistence();
    }

    private void publishCommittedState() {
        capabilities.configuration().invalidateHostedSnapshot(room.snapshot.configRevision());
        publishCommittedSelection();
    }

    private void publishCommittedSelection() {
        context.advertisement().set(room.source==null?null:new net.methanium.veiled.server.hosting.HostedMapAdvertisement(
            capabilities.roomEpoch().get(),room.snapshot.selectionRevision(),room.source.release().releaseId(),room.source.release().displayName(),room.source.selection()));
    }

    public void beginShutdown() {
        if (closing) return;

        closing = true;
        selection.close();
        preparation.shutdown();
    }

    public DrainOutcome finishShutdown(ShutdownDeadline deadline) {
        String resource = "hosted room storage";
        if (closed) return DrainOutcome.settled(resource);

        beginShutdown();
        if (!deadline.await(server, preparation::stopped))
            return DrainOutcome.retained(resource, "Package preparation is still stopping");
        try {
            if (storageDrained == null) {
                if (!deadline.await(server, room::workerFinished))
                    return DrainOutcome.retained(resource, "Room persistence is still running");
                storageDrained = room.drain();
            }
            if (!deadline.await(server, () -> storageDrained.isDone() && room.workerFinished()))
                return DrainOutcome.retained(resource, "Room storage worker is still running");

            storageDrained.join();
            if (packagesDrained == null) {
                preparation.closePrepared(room::closeLease);
                packagesDrained = room.finishShutdown();
            }
            if (!deadline.await(server, packagesDrained::isDone))
                return DrainOutcome.retained(resource, "Package backing releases are still running");
            packagesDrained.join();
            closed = true;
            return DrainOutcome.settled(resource);
        } catch (RuntimeException failure) {
            return DrainOutcome.failed(resource, failure);
        }
    }

    @Override public void close() {
        var outcome = finishShutdown(ShutdownDeadline.after(Duration.ofSeconds(30), System::nanoTime));
        if (!outcome.isSettled()) throw new IllegalStateException(outcome.resource() + ": " + outcome.diagnostics());
    }
}
