package net.methanium.veiled.server.lobby;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.world.WorldLocation;
import net.methanium.veiled.infrastructure.world.api.LobbyWorlds;
import net.methanium.veiled.infrastructure.world.preparation.PreparationLimits;
import net.methanium.veiled.infrastructure.world.runtime.Minecraft263PrimaryLobbyAdapter;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;
import net.methanium.veiled.server.lifecycle.DrainOutcome;
import net.methanium.veiled.server.lifecycle.ShutdownDeadline;
import net.methanium.veiled.server.lobby.LobbyStatus.Lifecycle;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyBootstrap;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyInstaller;
import net.methanium.veiled.server.lobby.bootstrap.StableLobbyWriteIntent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;

public final class PublicLobbyCoordinator implements LobbyDestinationProvider, LobbyAdministrationService.RecoveryActions {
    private final MinecraftServer server;
    private final LobbyWorlds worlds;
    private final PrimaryLobbyBootstrap bootstrap;
    private final LongSupplier clock;
    private final LobbyHostContractProbe hostContract;
    private final LobbySceneController scenes;
    private final LobbyFinalizationController finalization;
    private final WorldLocation recoveryLocation;
    private final LobbyRecoveryScene recoveryScene;

    public enum Stability { NOT_OBSERVED, OBSERVING, CHECKPOINTED }
    public enum FinalizationStatus { NOT_REQUIRED, PENDING, RUNNING, RETRY_WAIT, COMPLETE, ATTENTION_REQUIRED }
    public enum FailureReason { ARTIFACT_VERIFICATION, PREPARATION, CLEANUP, FINALIZATION, CAPACITY_BUSY, CAPACITY_LIMIT }
    public record Diagnostic(FailureReason reason, UUID incidentId) {}

    public PublicLobbyCoordinator(MinecraftServer server, LobbyWorlds worlds, PrimaryLobbyBootstrap bootstrap,
            PublicLobbyConfig config) {
        this(server, worlds, bootstrap, System::nanoTime, TimeUnit.MILLISECONDS.toNanos(config.stabilityMillis()));
    }

    PublicLobbyCoordinator(MinecraftServer server, LobbyWorlds worlds, PrimaryLobbyBootstrap bootstrap,
            LongSupplier clock, long stabilityNanos) {
        this(server, worlds, bootstrap, clock, stabilityNanos,
            () -> Minecraft263PrimaryLobbyAdapter.captureHostContract(server));
    }

    PublicLobbyCoordinator(MinecraftServer server, LobbyWorlds worlds, PrimaryLobbyBootstrap bootstrap,
            LongSupplier clock, long stabilityNanos, LobbyHostContractProbe hostContract) {
        this.server = server;
        this.worlds = worlds;
        this.bootstrap = bootstrap;
        this.clock = clock;
        this.hostContract = hostContract;

        var priorStable = bootstrap == null ? null : bootstrap.lastStableReceipt();
        StableInstallationPort port = bootstrap == null ? null : new BootstrapFinalization(bootstrap);
        finalization = new LobbyFinalizationController(port, clock, this::requireServerThread,
            priorStable == null ? null : priorStable.identity().releaseId());
        scenes = new LobbySceneController(server, worlds, bootstrap == null ? null : bootstrap.installed(),
            bootstrap == null ? null : bootstrap.hostContract(), clock, stabilityNanos, finalization::sceneRetired);

        WorldLocation anchor = null;
        LobbyRecoveryScene recovery = null;
        try {
            anchor = worlds.recoveryLocation();
            if (bootstrap != null) recovery = LobbyRecoveryScene.create(bootstrap.installed(), anchor);
        } catch (RuntimeException error) {
            Veiled.LOGGER.error("Could not validate the lobby recovery destination", error);
        }
        this.recoveryLocation = anchor;
        this.recoveryScene = recovery;
    }

    private record BootstrapFinalization(PrimaryLobbyBootstrap bootstrap) implements StableInstallationPort {
        @Override public UUID installationId() { return bootstrap.installed().receipt().installationId(); }

        @Override public StableLobbyWriteIntent accept(LobbyHealthCheckpoint checkpoint, long generation) {
            return bootstrap.acceptStableCheckpoint(checkpoint, generation);
        }

        @Override public WorldIoExecutor.Submission<PrimaryLobbyInstaller.StablePromotion> submit(
                StableLobbyWriteIntent intent) {
            return bootstrap.markStableJob(intent);
        }
    }

    public boolean enabled() { return bootstrap != null; }
    public boolean owns(Level level) { return enabled() && level == server.overworld(); }

    public LobbyStatus lifecycleStatus() {
        var active = scenes.active();
        return new LobbyStatus(scenes.lifecycle(),
            enabled() ? bootstrap.installed().release().releaseId() : null,
            active == null ? null : active.release().releaseId(), finalization.stableRelease(), scenes.stability(),
            scenes.stage(), scenes.generation());
    }

    public LobbyRecoveryScene recoveryScene() { return recoveryScene; }

    public LobbyAvailability availability() {
        var destination = LobbyAvailability.Destination.UNAVAILABLE;
        if (!scenes.stopping()) {
            if (scenes.active() != null) destination = LobbyAvailability.Destination.PUBLIC_LOBBY;
            else if (recoveryScene != null && scenes.lifecycle() != Lifecycle.DISABLED) destination = LobbyAvailability.Destination.RECOVERY;
            else if (!enabled() && recoveryLocation != null) destination = LobbyAvailability.Destination.FALLBACK;
        }
        return new LobbyAvailability(destination, lifecycleStatus());
    }

    public UUID installationId() { return enabled() ? bootstrap.installed().receipt().installationId() : null; }
    public FinalizationStatus finalizationStatus() { return finalization.status(); }
    public String operationalFailure() { return scenes.failure(); }
    public String finalizationFailure() { return finalization.failure(); }
    public Diagnostic operationalDiagnostic() { return scenes.diagnostic(); }
    public Diagnostic finalizationDiagnostic() { return finalization.diagnostic(); }

    public boolean canRetryPreparation() { return scenes.canRetryPreparation(); }

    public boolean retryPreparation(long expectedGeneration) {
        requireServerThread();
        return scenes.retryPreparation(expectedGeneration, false);
    }

    public boolean canRecheckPreparation() { return scenes.canRecheckPreparation(); }

    public boolean recheckPreparation(long expectedGeneration) {
        requireServerThread();
        return scenes.retryPreparation(expectedGeneration, true);
    }

    public boolean canReconcileFinalization() { return finalization.canReconcile(); }

    public boolean requestReconciliation(UUID expectedInstallationId) {
        return finalization.requestReconciliation(expectedInstallationId);
    }

    public boolean cleanupPending() { return finalization.cleanupPending(); }
    public CompletableFuture<Void> pendingInstallationWrite() { return finalization.pendingInstallationWrite(); }

    public String status() {
        var status = lifecycleStatus();
        var failure = scenes.failure();
        return "Lobby " + status.lifecycle()
            + ", installed=" + status.installedRelease() + ", ready=" + status.readyRelease()
            + ", last stable=" + status.stableRelease()
            + (status.stage() == null ? "" : ", stage=" + status.stage())
            + (failure == null ? "" : ", last failure=" + failure);
    }

    @Override public WorldLocation recoveryLocation() { return recoveryLocation; }
    @Override public WorldLocation currentDestination() {
        var active = scenes.active();
        return active == null ? recoveryLocation : active.destination();
    }
    @Override public Optional<PublicLobbyRuntime> readyLobby() { return Optional.ofNullable(scenes.active()); }

    public void start() {
        requireServerThread();
        scenes.start();
    }

    public void tick() {
        requireServerThread();
        finalization.settleReturnedWrite();
        scenes.tickPreparationAndRuntime().ifPresent(this::acceptCheckpoint);
        finalization.dispatchDue(clock.getAsLong());
        scenes.finishRetiredCleanup();
    }

    private void acceptCheckpoint(LobbyHealthCheckpoint checkpoint) {
        try {
            if (!bootstrap.hostContract().equals(hostContract.capture())) {
                throw new IllegalStateException("Primary lobby host changed since installation");
            }
            scenes.checkpointed();
            finalization.accept(checkpoint, scenes.generation());
        } catch (RuntimeException error) {
            scenes.failed(error);
        }
    }

    public void beginShutdown() {
        requireServerThread();
        if (scenes.stopping()) return;
        finalization.beginShutdown();
        if (bootstrap != null) bootstrap.beginShutdown();
        scenes.beginShutdown();
    }

    public DrainOutcome finishShutdown(ShutdownDeadline deadline) {
        requireServerThread();
        beginShutdown();
        if (!scenes.awaitPreparation(deadline)) {
            return DrainOutcome.retained("primary lobby", "Preparation workers still own the binding and source pin");
        }
        if (!deadline.await(server, finalization::writerReturned)) {
            return DrainOutcome.retained("primary lobby", "The readiness writer still owns installation storage");
        }

        finalization.settleReturnedWrite();
        if (!scenes.finishShutdown()) return DrainOutcome.retained("primary lobby", "Runtime cleanup is incomplete");
        return DrainOutcome.settled("primary lobby");
    }

    public DetachedStorageDrain detachShutdown() {
        requireServerThread();
        beginShutdown();
        return new DetachedStorageDrain("primary lobby storage",
            CompletableFuture.allOf(scenes.detachShutdown(), finalization.pendingInstallationWrite()));
    }

    public PreparationLimits placementLimits() { return worlds.preparationLimits(); }

    private void requireServerThread() {
        if (!server.isSameThread()) throw new IllegalStateException("Lobby lifecycle requires the server thread");
    }
}
