package net.methanium.veiled.server.hosting.map;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.hosting.catalogue.CatalogueException;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackageWorkPhase;
import net.methanium.veiled.hosting.catalogue.archive.StorageBudget;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.map.packageio.MapPackageInstaller;
import net.methanium.veiled.map.packageio.PackageInUseException;
import net.methanium.veiled.network.payload.setup.map.HostedMapProgressPayload;
import net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload;
import net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload.Result;
import net.methanium.veiled.network.payload.setup.map.SelectionLedgerPayload;
import net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload;
import net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload.Status;
import net.methanium.veiled.server.hosting.HostedRoomStateStore;
import net.methanium.veiled.server.setup.SetupAuthority;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

final class HostedMapSelectionService {
    private final MinecraftServer server;
    private final RoomCommitCoordinator room;
    private final PackagePreparationService preparation;
    private final Supplier<HostedMapService.Capabilities> capabilities;
    private final BooleanSupplier closing;
    private final Runnable progress;
    private final SelectionReplayLedger.Scopes<ServerPlayer> scopes = new SelectionReplayLedger.Scopes<>();
    PackagePreparationService.Job candidate;
    PackagePreparationService.Job displayed;

    HostedMapSelectionService(MinecraftServer server, RoomCommitCoordinator room, PackagePreparationService preparation,
            Supplier<HostedMapService.Capabilities> capabilities, BooleanSupplier closing, Runnable progress) {
        this.server = server;
        this.room = room;
        this.preparation = preparation;
        this.capabilities = capabilities;
        this.closing = closing;
        this.progress = progress;
    }

    void discover(ServerPlayer actor, SelectionLedgerPayload.Discover request) {
        if (!currentRoom(request.roomEpoch()) || !authorized(actor) || closing.getAsBoolean()) return;
        var ledger = scopes.discover(request.roomEpoch(), actor.getUUID(), actor);
        send(actor, new SelectionLedgerPayload.Discovered(request, ledger.scope(), ledger.epoch()));
    }

    void refresh(ServerPlayer actor, SelectionLedgerPayload.Refresh request) {
        var ledger = findScope(actor, request.roomEpoch(), request.scope());
        var result = ledger == null
            ? new SelectionLedgerPayload.RefreshResult(request, SelectionLedgerPayload.RefreshResult.Status.STALE_SCOPE, request.expectedEpoch())
            : ledger.refresh(request, candidate == null && mayAdmit());
        send(actor, result);
    }

    void select(ServerPlayer actor, SelectHostedMapPayload command) {
        var ledger = findScope(actor, command.roomEpoch(), command.stamp().scope());
        if (ledger == null) {
            send(actor, new Result(command.roomEpoch(), command.stamp(), Result.Kind.STALE_SCOPE, null, "error.veiled.setup.unavailable"));
            return;
        }

        var admission = ledger.admit(command, this::mayAdmit, room.uncertain() ? "error.veiled.setup.storage_uncertain" : "");
        if (admission instanceof SelectionReplayLedger.Reply reply) {
            send(actor, reply.result());
            return;
        }

        var ticket = (SelectionReplayLedger.Ticket) admission;
        if (!expected(command)) {
            complete(actor, ticket, Status.CONFLICT, "error.veiled.setup.conflict");
            return;
        }

        var job = new PackagePreparationService.Job(actor, ticket);
        try {
            preparation.submit(job, this::finish);
        } catch (RejectedExecutionException full) {
            ticket.notAdmitted();
            send(actor, new Result(command.roomEpoch(), command.stamp(), Result.Kind.RETRY_LATER, null, "error.veiled.setup.saving"));
            return;
        }

        var previous = candidate;
        candidate = displayed = job;
        if (previous != null) cancelJob(previous, "error.veiled.setup.selection_superseded");
        send(actor, new Result(command.roomEpoch(), command.stamp(), Result.Kind.IN_PROGRESS, null, ""));
    }

    private void finish(PackagePreparationService.Job job, Throwable failure) {
        preparation.finished(job);
        var prepared = job.prepared;
        var command = job.command;
        if (job.cancelled || candidate != job) {
            if (prepared != null) prepared.close();
            return;
        }

        if (failure != null) {
            var phase = failure instanceof CancellationException ? PackageWorkPhase.CANCELLED : PackageWorkPhase.FAILED;
            Veiled.LOGGER.warn("Hosted package preparation failed", failure);
            failJob(job, Status.INVALID, phase, preparationError(failure, job.phase));
            return;
        }

        if (!mayAdmit() || !expected(command) || findScope(job.actor, command.roomEpoch(), command.stamp().scope()) == null) {
            failJob(job, Status.CONFLICT, PackageWorkPhase.FAILED, "error.veiled.setup.conflict");
            return;
        }

        HostedRoomStateStore.Snapshot next;
        try {
            for (var stem : prepared.release().compatibility().requiredStemIds()) {
                if (!server.registryAccess().lookupOrThrow(Registries.LEVEL_STEM).containsKey(Identifier.parse(stem)))
                    throw new IOException("Required dimension stem is missing");
            }

            var configuration = capabilities.get().configuration();
            var current = configuration.waitingConfig();
            var config = new WaitingConfig(prepared.selection().mapId(), current.roster(),
                command.clearOverrides() ? GameConfigOverrides.none() : current.gameOverrides());
            configuration.resolveGameConfig(prepared.definition(), config.gameOverrides());
            String digest = PackageHashes.sha256(StrictJson.GSON.toJson(command).getBytes(StandardCharsets.UTF_8));
            next = new HostedRoomStateStore.Snapshot(1, UUID.randomUUID(), command.releaseId(), command.selection(), config,
                Math.incrementExact(room.snapshot.configRevision()), command.selection().equals(room.snapshot.selection())
                    ? room.snapshot.selectionRevision() : Math.incrementExact(room.snapshot.selectionRevision()),
                command.stamp().operation(), digest);
        } catch (IOException | RuntimeException rejected) {
            Veiled.LOGGER.warn("Hosted selection failed", rejected);
            failJob(job, Status.INVALID, PackageWorkPhase.FAILED, "error.veiled.setup.selection_failed");
            return;
        }

        job.phase = PackageWorkPhase.COMMITTING;
        job.prepared = null;
        var commit = room.persist(next, prepared);
        commit.whenComplete((ignored, storageFailure) -> {
            if (candidate == job) candidate = null;
            var cause = storageFailure instanceof CompletionException wrapped ? wrapped.getCause() : storageFailure;
            if (cause instanceof HostedMapService.UnresolvedShutdownException) return;

            job.phase = storageFailure == null ? PackageWorkPhase.COMPLETED : PackageWorkPhase.FAILED;
            job.error = storageFailure == null ? "" : "error.veiled.setup.storage_failed";
            complete(job.actor, job.operation, storageFailure == null ? Status.APPLIED : Status.INVALID, job.error);
        });
        progress.run();
    }

    private void failJob(PackagePreparationService.Job job, Status status, PackageWorkPhase phase, String error) {
        candidate = null;
        job.phase = phase;
        job.error = error;
        complete(job.actor, job.operation, status, error);
        if (job.prepared != null) job.prepared.close();
    }

    private static String preparationError(Throwable failure, PackageWorkPhase phase) {
        if (failure instanceof PackageInUseException) return "error.veiled.package.in_use";
        if (failure instanceof StorageBudget.InsufficientStorageException) return "error.veiled.package.insufficient_storage";
        if (failure instanceof MapPackageInstaller.IncompatibleReleaseException) return "hosting.veiled.incompatible";
        if (failure instanceof CancellationException) return "error.veiled.setup.selection_cancelled";
        if (failure instanceof CatalogueException catalogue) return catalogue.reason() == CatalogueException.Reason.UNAVAILABLE
            ? "error.veiled.package.catalogue_unavailable" : "error.veiled.package.descriptor_mismatch";
        return switch (phase) {
            case VERIFYING_ARCHIVE, EXTRACTING, VALIDATING_CONTENT -> "error.veiled.package.validation_failed";
            case PROMOTING_CACHE -> "error.veiled.package.damaged_cache";
            default -> "hosting.veiled.install_failed";
        };
    }

    void cancel(ServerPlayer actor, HostedMapProgressPayload.Cancel request) {
        if (!currentRoom(request.epoch()) || !authorized(actor)) return;
        if (candidate != null && candidate.jobId.equals(request.jobId()) && !room.blocked() && candidate.phase != PackageWorkPhase.COMMITTING)
            cancelJob(candidate, "error.veiled.setup.selection_cancelled");
        progress.run();
    }

    void close() {
        if (candidate != null && candidate.phase != PackageWorkPhase.COMMITTING)
            cancelJob(candidate, "error.veiled.setup.selection_cancelled");
    }

    private void cancelJob(PackagePreparationService.Job job, String error) {
        preparation.cancel(job);
        job.phase = PackageWorkPhase.CANCELLED;
        job.error = error;
        if (candidate == job) candidate = null;
        complete(job.actor, job.operation, Status.INVALID, error);
    }

    void retire(ServerPlayer actor) {
        scopes.retire(actor.getUUID(), actor);
    }

    void pruneScopes() {
        scopes.prune(capabilities.get().roomEpoch().get(), this::authorized);
    }

    private SelectionReplayLedger findScope(ServerPlayer actor, UUID roomEpoch, UUID scope) {
        return currentRoom(roomEpoch) && authorized(actor) ? scopes.find(roomEpoch, actor.getUUID(), actor, scope) : null;
    }

    private boolean currentRoom(UUID roomEpoch) {
        return capabilities.get().roomEpoch().get().equals(roomEpoch);
    }

    private boolean authorized(ServerPlayer actor) {
        return SetupAuthority.mayEdit(server, actor, true);
    }

    private boolean mayAdmit() {
        return !closing.getAsBoolean() && !room.blocked() && capabilities.get().waitingOperational().getAsBoolean();
    }

    private boolean expected(SelectHostedMapPayload command) {
        return command.expectedConfigRevision() == room.snapshot.configRevision()
            && command.expectedSelectionRevision() == room.snapshot.selectionRevision();
    }

    private void complete(ServerPlayer actor, SelectionReplayLedger.Ticket ticket, Status status, String error) {
        var command = ticket.command;
        var receipt = ticket.complete(new SetupApplyResultPayload(command.roomEpoch(), command.stamp().operation(), status,
            room.snapshot.configRevision(), error));
        if (findScope(actor, command.roomEpoch(), command.stamp().scope()) != null) send(actor, receipt);
    }

    private void send(ServerPlayer actor, CustomPacketPayload result) {
        if (server.getPlayerList().getPlayer(actor.getUUID()) != actor) return;
        try {
            capabilities.get().packets().send(actor, result);
        } catch (RuntimeException delivery) {
            Veiled.LOGGER.warn("Map selection response delivery failed", delivery);
        }
    }
}
