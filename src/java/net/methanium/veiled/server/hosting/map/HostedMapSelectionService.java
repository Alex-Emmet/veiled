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
import net.methanium.veiled.network.payload.setup.map.HostedMapProgressPayload;
import net.methanium.veiled.hosting.HostCompatibility;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.map.packageio.InstalledPackageRegistry;
import net.methanium.veiled.server.hosting.HostedRoomStateStore;
import net.methanium.veiled.server.hosting.HostedServerContext;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

final class HostedMapSelectionService {
    private final net.minecraft.server.MinecraftServer server;
    private final RoomCommitCoordinator room;
    private final PackagePreparationService preparation;
    private final java.util.function.Supplier<HostedMapService.Capabilities> capabilities;
    private final java.util.function.BooleanSupplier closing;
    private final Runnable progress;
    PackagePreparationService.Job candidate;
    PackagePreparationService.Job displayed;
    private record Operation(UUID actor, UUID id) {}
    private record Outcome(net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload command,
            net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload result) {}
    private final java.util.Map<Operation, Outcome> outcomes = new java.util.LinkedHashMap<>();
    private static final int MAX_OUTCOMES = 256;

    HostedMapSelectionService(net.minecraft.server.MinecraftServer server, RoomCommitCoordinator room,
            PackagePreparationService preparation, java.util.function.Supplier<HostedMapService.Capabilities> capabilities,
            java.util.function.BooleanSupplier closing, Runnable progress) {
        this.server = server; this.room = room; this.preparation = preparation; this.capabilities = capabilities;
        this.closing = closing; this.progress = progress;
    }
    void select(net.minecraft.server.level.ServerPlayer actor, net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload command) {
        if (!capabilities.get().roomEpoch().get().equals(command.roomEpoch()) || !SetupAuthority.mayEdit(server, actor, true)) {
            sendUntracked(actor, command, "error.veiled.setup.unavailable"); return;
        }
        var previous = outcomes.get(new Operation(actor.getUUID(), command.operationId()));
        if (previous != null) {
            if (previous.command().equals(command)) sendResult(actor, previous.result());
            else sendUntracked(actor, command, "error.veiled.setup.operation_reused");
            return;
        }
        if (candidate != null && candidate.command.operationId().equals(command.operationId())) {
            if (!candidate.actor.getUUID().equals(actor.getUUID()) || !candidate.command.equals(command))
                sendUntracked(actor, command, "error.veiled.setup.operation_reused");
            else candidate.actor = actor;
            return;
        }
        if (outcomes.size() >= MAX_OUTCOMES) {
            sendUntracked(actor, command, "error.veiled.setup.operation_history_exhausted"); return;
        }
        if (closing.getAsBoolean() || (room.busy || room.uncertain != null) || !capabilities.get().waitingOperational().getAsBoolean()) {
            reply(actor, command, "error.veiled.setup.saving"); return;
        }
        if (!expected(command)) { reply(actor, command, "error.veiled.setup.conflict"); return; }
        if(candidate!=null)cancelJob(candidate,"error.veiled.setup.selection_superseded");
        var job=new PackagePreparationService.Job(actor,command);candidate=displayed=job;
        try { preparation.submit(job, this::finish); }
        catch (java.util.concurrent.RejectedExecutionException full) { candidate = null; job.phase = PackageWorkPhase.FAILED; job.error = "error.veiled.setup.saving"; reply(actor, command, job.error); }
    }

    private void finish(PackagePreparationService.Job job,Throwable failure) {
        preparation.finished(job);var prepared=job.prepared;var command=job.command;var actor=job.actor;
        if(job.cancelled || candidate!=job || closing.getAsBoolean()){if(prepared!=null)prepared.close();return;}
        if(failure!=null){
            if(prepared!=null)prepared.close();candidate=null;
            job.error=preparationError(failure,job.phase);
            job.phase=failure instanceof java.util.concurrent.CancellationException?PackageWorkPhase.CANCELLED:PackageWorkPhase.FAILED;
            net.methanium.veiled.Veiled.LOGGER.warn("Hosted package preparation failed",failure);
            reply(actor,command,job.error);return;
        }
        if(!capabilities.get().roomEpoch().get().equals(command.roomEpoch()) || !expected(command)
                || !SetupAuthority.mayEdit(server,actor,capabilities.get().waitingOperational().getAsBoolean()) || (room.busy || room.uncertain != null)){
            prepared.close();candidate=null;job.phase=PackageWorkPhase.FAILED;job.error="error.veiled.setup.conflict";reply(actor,command,job.error);return;
        }
        try {
                for (var stem : prepared.release().compatibility().requiredStemIds()) {
                    if (!server.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.LEVEL_STEM)
                            .containsKey(net.minecraft.resources.Identifier.parse(stem))) throw new IOException("Required dimension stem is missing");
                }
                var config = new WaitingConfig(prepared.selection().mapId(), capabilities.get().configuration().waitingConfig().roster(),
                    command.clearOverrides() ? GameConfigOverrides.none() : capabilities.get().configuration().waitingConfig().gameOverrides());
                capabilities.get().configuration().resolveGameConfig(prepared.definition(), config.gameOverrides());
                String digest = PackageHashes.sha256(StrictJson.GSON.toJson(command).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                var next = new HostedRoomStateStore.Snapshot(1, UUID.randomUUID(), command.releaseId(), command.selection(), config,
                    room.snapshot.configRevision() + 1, room.snapshot.selectionRevision() + (command.selection().equals(room.snapshot.selection()) ? 0 : 1),
                    command.operationId(), digest);
                job.phase=PackageWorkPhase.COMMITTING;
                progress.run();
                room.persist(next, prepared).whenComplete((ignored, storageFailure) -> {
                    candidate = null;
                    job.phase=storageFailure==null?PackageWorkPhase.COMPLETED:PackageWorkPhase.FAILED;
                    job.error=storageFailure==null?"":"error.veiled.setup.storage_failed";
                    reply(job.actor, command, job.error);
                });
            } catch (IOException | RuntimeException rejected) {
                // Persist owns a candidate once its write begins, including an uncertain write.
                if (room.source != prepared && room.uncertainSource != prepared) prepared.close();
                candidate = null;job.phase=PackageWorkPhase.FAILED;job.error=room.uncertain != null ? "error.veiled.setup.storage_uncertain" : "error.veiled.setup.selection_failed";reply(actor,command,job.error);
                net.methanium.veiled.Veiled.LOGGER.warn("Hosted selection failed", rejected);
            }
    }

    private static String preparationError(Throwable failure,PackageWorkPhase phase) {
        if(failure instanceof net.methanium.veiled.map.packageio.PackageInUseException)return "error.veiled.package.in_use";
        if(failure instanceof StorageBudget.InsufficientStorageException)return "error.veiled.package.insufficient_storage";
        if(failure instanceof net.methanium.veiled.map.packageio.MapPackageInstaller.IncompatibleReleaseException)return "hosting.veiled.incompatible";
        if(failure instanceof java.util.concurrent.CancellationException)return "error.veiled.setup.selection_cancelled";
        if(failure instanceof CatalogueException catalogue)return catalogue.reason()==CatalogueException.Reason.UNAVAILABLE
            ?"error.veiled.package.catalogue_unavailable":"error.veiled.package.descriptor_mismatch";
        return switch(phase) {
            case VERIFYING_ARCHIVE,EXTRACTING,VALIDATING_CONTENT -> "error.veiled.package.validation_failed";
            case PROMOTING_CACHE -> "error.veiled.package.damaged_cache";
            default -> "hosting.veiled.install_failed";
        };
    }

    void cancel(net.minecraft.server.level.ServerPlayer actor,HostedMapProgressPayload.Cancel request){
        if(!request.epoch().equals(capabilities.get().roomEpoch().get()) || !SetupAuthority.mayEdit(server,actor,true))return;
        if(candidate!=null && candidate.command.operationId().equals(request.operation()) && !room.busy)cancelJob(candidate,"error.veiled.setup.selection_cancelled");
        progress.run();
    }

    private void cancelJob(PackagePreparationService.Job job,String error){preparation.cancel(job);job.phase=PackageWorkPhase.CANCELLED;job.error=error;if(candidate==job)candidate=null;reply(job.actor,job.command,error);}

    private boolean expected(net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload command) {
        return command.expectedConfigRevision() == room.snapshot.configRevision() && command.expectedSelectionRevision() == room.snapshot.selectionRevision();
    }

    private void reply(net.minecraft.server.level.ServerPlayer actor,
            net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload command, String error) {
        respond(actor, command, error, true);
    }

    private void sendUntracked(net.minecraft.server.level.ServerPlayer actor, SelectHostedMapPayload command, String error) {
        respond(actor, command, error, false);
    }

    private void respond(net.minecraft.server.level.ServerPlayer actor, SelectHostedMapPayload command, String error, boolean record) {
        var status = error.isEmpty() ? net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload.Status.APPLIED
            : error.equals("error.veiled.setup.conflict") ? net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload.Status.CONFLICT
            : net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload.Status.INVALID;
        var result = new net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload(capabilities.get().roomEpoch().get(), command.operationId(), status,
            room.snapshot.configRevision(), error);
        // Do not replace a successful recorded result on inconsistent operation-ID reuse.
        var operation = new Operation(actor.getUUID(), command.operationId());
        if (record && !error.equals("error.veiled.setup.operation_reused") && !error.equals("error.veiled.setup.storage_uncertain")
                && !error.equals("error.veiled.setup.saving") && !outcomes.containsKey(operation) && outcomes.size() < MAX_OUTCOMES)
            outcomes.put(operation, new Outcome(command, result));
        sendResult(actor, result);
    }

    private void sendResult(net.minecraft.server.level.ServerPlayer actor,
            net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload result) {
        if (server.getPlayerList().getPlayer(actor.getUUID()) == actor) {
            try { capabilities.get().packets().send(actor, new net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload.Result(result)); }
            catch (RuntimeException delivery) { net.methanium.veiled.Veiled.LOGGER.warn("Map selection result delivery failed; retry the same operation", delivery); }
        }
    }
}
