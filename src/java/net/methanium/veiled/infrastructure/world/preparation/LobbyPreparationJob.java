package net.methanium.veiled.infrastructure.world.preparation;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticSearchMode;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.worker.OwnerResultMailbox;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.map.validation.MapCompilationException;
import net.methanium.veiled.map.validation.MapWorldValidationJob;
import net.methanium.veiled.map.validation.MapWorldValidator;
import net.methanium.veiled.server.lobby.LobbyPreparationStage;
import net.methanium.veiled.server.lobby.bootstrap.InstalledLobby;
import net.methanium.veiled.server.spatial.VoiceContributionSink;
import net.methanium.veiled.spatial.SpatialContextId;

final class LobbyPreparationJob {
    static final class ArtifactCleanup {
        private final Function<AutoCloseable, CompletableFuture<Void>> release;
        private final List<CompletableFuture<Void>> receipts = new ArrayList<>();
        private CompletableFuture<Void> producers;
        private CompletableFuture<Void> settled;
        private boolean sealed;

        ArtifactCleanup(Function<AutoCloseable, CompletableFuture<Void>> release) {
            this.release = release;
        }

        synchronized void retire(AutoCloseable resource) {
            if (sealed) throw new IllegalStateException("Artifact cleanup registration is closed");
            receipts.add(release.apply(resource));
        }

        synchronized CompletableFuture<Void> finishAfter(CompletableFuture<Void> fence) {
            if (producers != null && producers != fence) throw new IllegalArgumentException("Artifact producer fence changed");
            if (settled == null) {
                producers = fence;
                settled = fence.handle((ignored, failure) -> seal())
                    .thenCompose(resources -> CompletableFuture.allOf(fence, resources));
            }
            return settled.copy();
        }

        private synchronized CompletableFuture<Void> seal() {
            sealed = true;
            return CompletableFuture.allOf(receipts.toArray(CompletableFuture[]::new));
        }
    }

    private final RuntimeMap runtime;
    private final InstalledLobby installed;
    private final SpatialContextId context;
    private final VoiceContributionSink sink;
    private final IoCancellation cancellation;
    private final OwnerResultMailbox<RuntimeArtifactResidency.LoadedArtifacts> read;
    private final OwnedSpatialPreparation handle;
    private RuntimeArtifactResidency.LoadedArtifacts retained;
    private final ArtifactCleanup cleanup;
    private final CompletableFuture<Void> decisionFinished = new CompletableFuture<>();
    private LobbyChunkPreparation chunks;
    private MapWorldValidationJob validation;
    private CompletableFuture<Void> chunkRetirement = CompletableFuture.completedFuture(null);
    private AcousticRuntime acoustic;
    private java.util.Iterator<Long> requiredMembership;

    LobbyPreparationJob(RuntimeMap runtime, InstalledLobby installed, SpatialContextId context,
            VoiceContributionSink sink, IoCancellation cancellation,
            OwnerResultMailbox<RuntimeArtifactResidency.LoadedArtifacts> read, ArtifactCleanup cleanup,
            LongSupplier clock) {
        this.runtime = runtime;
        this.installed = installed;
        this.context = context;
        this.sink = sink;
        this.cancellation = cancellation;
        this.read = read;
        this.cleanup = cleanup;
        var worker = read.workerReturned();
        handle = new OwnedSpatialPreparation(worker,
            cleanup.finishAfter(CompletableFuture.allOf(worker, read.settled(), decisionFinished)), this::cancel, clock);
    }

    RuntimeMap runtime() { return runtime; }
    OwnedSpatialPreparation handle() { return handle; }

    Supplier<CompletableFuture<Void>> otherArtifactWorkers(WorldIoExecutor executor) {
        var mailbox = read;
        return () -> mailbox.otherWorkers(executor);
    }

    void tick(WorldPreparationService worlds, RuntimeArtifactResidency artifacts, AcousticSearchMode searchMode,
            ExecutorService acousticWorkers, java.util.Map<String, RuntimePreparationCoordinator.SpatialRuntime> runtimes,
            WorldWorkBudget budget) {
        if (handle.terminal()) return;

        try {
            cancellation.check();
            switch (handle.stage()) {
                case VERIFYING_ARTIFACTS -> acceptRead(worlds, artifacts);
                case LOADING_CHUNKS -> pollChunks();
                case VALIDATING_WORLD -> validate(budget);
                case ATTACHING_SCENE -> attach(searchMode, acousticWorkers, runtimes);
            }
        } catch (RuntimeException failure) {
            ResourceCleanup.closeAfterFailure(this::cancel, failure);
            handle.fail(failure);
        }
    }

    private void attach(AcousticSearchMode searchMode, ExecutorService acousticWorkers,
            java.util.Map<String, RuntimePreparationCoordinator.SpatialRuntime> runtimes) {
        if (acoustic == null) {
            requiredMembership = chunks.requiredMembership();
            acoustic = AcousticRuntime.forLobby(runtime.level(), retained.topology(), searchMode, acousticWorkers, context, sink);
            if (retained.topology().paged()) acoustic.retainArtifact(retained.retain().get());
        }

        if (!acoustic.prepareMembership(requiredMembership)) return;
        var archive = retained.cartography();
        var cartography = archive == null ? null : new PreparedSpatialRuntime.Cartography(archive.document(), retained.retain());
        var prepared = new PreparedSpatialRuntime(runtime, acoustic, retained.navigation(), runtime.definition().spatial(), cartography);
        runtimes.put(runtime.runtimeId(),
            new RuntimePreparationCoordinator.SpatialRuntime(acoustic, chunks.transferToRuntime()));
        acoustic = null;
        chunks = null;
        retained = null;
        handle.complete(prepared);
    }

    private void acceptRead(WorldPreparationService worlds, RuntimeArtifactResidency artifacts) {
        var result = read.takeAfterWorkerReturned();
        if (result == null) return;
        try {
            if (result.failure() != null) {
                handle.fail(result.failure());
                return;
            }
            var loaded = result.value();
            try {
                cancellation.check();
            } catch (RuntimeException failure) {
                cleanup.retire(loaded);
                throw failure;
            }
            retained = artifacts.retainLobby(runtime, loaded, installed, cleanup::retire);
            chunks = worlds.prepareLobby(runtime.level(), retained.lobbyPlan());
            handle.advance(LobbyPreparationStage.LOADING_CHUNKS);
        } finally {
            decisionFinished.complete(null);
        }
    }

    private void pollChunks() {
        handle.progressed(chunks.completedRequiredChunks());
        var required = chunks.requiredReady();
        if (!required.isDone()) return;
        required.join();

        validation = new MapWorldValidationJob(runtime.level(), runtime.definition(),
            new MapWorldValidationJob.Identity(runtime.runtimeId(), 0, runtime.definition().revision()));
        handle.advance(LobbyPreparationStage.VALIDATING_WORLD);
    }

    private void validate(WorldWorkBudget budget) {
        validation.step(budget);
        handle.progressed(validation.checked());
        if (!validation.done()) return;

        var report = validation.report();
        if (!report.valid()) throw new MapCompilationException(report.issues());
        if (!budget.tryProbe()) return;
        MapWorldValidator.requireSafeStanding(runtime.level(), runtime.definition().daySpawn());
        validation = null;
        handle.advance(LobbyPreparationStage.ATTACHING_SCENE);
    }

    private void cancel() {
        cancellation.request();
        try {
            read.close();
        } finally {
            decisionFinished.complete(null);
        }
        if (acoustic != null) {
            acoustic.release();
            acoustic = null;
        }
        if (validation != null) {
            validation.cancel();
            validation = null;
        }
        if (chunks != null) {
            chunkRetirement = chunks.settlement();
            chunks.close();
            chunks = null;
        }
        retained = null;
    }

    CompletableFuture<Void> chunkSettlement() {
        return chunks == null ? chunkRetirement : chunks.settlement();
    }
}
