package net.methanium.veiled.server.lobby.bootstrap;

import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;

import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.time.Duration;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.runtime.Minecraft263PrimaryLobbyAdapter;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.mixin.persistence.MinecraftServerWorldAccess;
import net.methanium.veiled.server.assembly.ServerStorageServices;
import net.methanium.veiled.server.hosting.HostedServerContexts;
import net.methanium.veiled.server.lobby.content.HostContentSnapshot;
import net.methanium.veiled.server.lobby.LobbyHealthCheckpoint;
import net.methanium.veiled.server.lobby.LobbyReleaseStore;
import net.methanium.veiled.server.lobby.PrimaryLobbyHostContract;
import net.methanium.veiled.server.lobby.PublicLobbyConfig;
import net.methanium.veiled.server.lifecycle.DrainOutcome;
import net.methanium.veiled.server.lifecycle.ShutdownDeadline;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;

public final class PrimaryLobbyBootstrap {
    private static final Map<MinecraftServer, PrimaryLobbyBootstrap> BOOTSTRAPS = new IdentityHashMap<>();
    private static final Map<MinecraftServer, Startup> STARTUPS = new IdentityHashMap<>();
    private static final Map<Path, PrimaryLobbyAttempt> ATTEMPTS = new HashMap<>();
    private static final Duration SETTLEMENT_TIMEOUT = Duration.ofSeconds(30);

    private final WorldIoExecutor worker;
    private final Path primary;
    private final PrimaryLobbyAttempt attempt;
    private boolean closing;
    private WorldIoExecutor.Submission<Void> closeJob;
    private final PrimaryLobbyInstaller installer;
    private final SpatialArtifactPins pins;
    private final InstalledLobby installed;
    private final PrimaryLobbyHostContract hostContract;
    private final long requiredHealthyNanos;
    private final StableLobbyReceipt lastStable;

    public record Startup(boolean applicable, PublicLobbyConfig config, boolean enrolled) {
        private static final Startup DISABLED = new Startup(false, new PublicLobbyConfig(false, ""), false);

        public Startup(boolean applicable, PublicLobbyConfig config) {
            this(applicable, config, false);
        }
    }

    PrimaryLobbyBootstrap(Path primary, PrimaryLobbyAttempt attempt, PrimaryLobbyInstaller installer,
            InstalledLobby installed, PrimaryLobbyHostContract hostContract, long requiredHealthyNanos,
            StableLobbyReceipt lastStable) {
        this.hostContract = hostContract;
        this.requiredHealthyNanos = requiredHealthyNanos;
        this.lastStable = lastStable;
        this.primary = primary;
        this.attempt = attempt;
        this.worker = attempt.worker;
        this.installer = installer;
        this.pins = attempt.pins;
        this.installed = installed;
    }

    public static void beforeLevelsOpen(MinecraftServer server) {
        var primary = ((MinecraftServerWorldAccess) server).veiled$storageAccess().getDimensionPath(Level.OVERWORLD)
            .toAbsolutePath().normalize();
        boolean managedPrivate = HostedServerContexts.get(server) != null;
        boolean dedicated = server.isDedicatedServer();
        if (server.getLevel(Level.OVERWORLD) != null) {
            throw new IllegalStateException("Primary lobby installation requires an unopened Overworld");
        }
        var paths = ServerStorageServices.paths(null);
        var attempt = new PrimaryLobbyAttempt(SETTLEMENT_TIMEOUT);
        claim(primary, attempt);

        try {
            var enrollment = attempt.await("deployment applicability", cancellation -> PrimaryLobbyOwnership.enrollment(primary));
            if (managedPrivate && enrollment != PrimaryLobbyOwnership.Enrollment.UNENROLLED) {
                throw new IllegalStateException("A managed private room cannot open a public-lobby save");
            }
            if (DeploymentApplicability.resolve(managedPrivate, dedicated, enrollment) == DeploymentApplicability.NOT_APPLICABLE) {
                forgetWhenSettled(primary, attempt, attempt.finishWithoutInstallation());
                return;
            }
            var releases = attempt.await("release readers", cancellation -> deploymentReleases(paths, attempt.pins));
            var config = attempt.await("release selection", cancellation -> PublicLobbyConfig.load(paths.worldConfigPath(), releases));
            boolean enrolled = enrollment == PrimaryLobbyOwnership.Enrollment.ENROLLED;
            if (enrolled && !config.enabled()) {
                throw new IllegalStateException("The enrolled primary lobby requires an enabled release or offline decommission");
            }
            if (config.enabled() && !enrolled) {
                throw new IllegalStateException("Enroll the primary save before enabling the public lobby");
            }
            if (!config.enabled()) {
                synchronized (BOOTSTRAPS) {
                    STARTUPS.put(server, new Startup(true, config, enrolled));
                }
                forgetWhenSettled(primary, attempt, attempt.finishWithoutInstallation());
                return;
            }

            var deployment = new PrimaryLobbyInstaller(primary, releases, paths.worldRoot(), attempt.pins,
                checkpoint -> attempt.checkpoint = checkpoint);
            attempt.installer = deployment;
            var resources = server.getResourceManager();
            var contract = Minecraft263PrimaryLobbyAdapter.captureHostContract(server);
            var content = HostContentSnapshot.capture(server);
            var candidate = attempt.await("candidate assessment", cancellation ->
                deployment.resolveCandidate(config.release(), config.pinnedIdentity(), contract, content, cancellation));
            var lastStable = attempt.await("stable receipt", cancellation -> deployment.lastStable());
            var staged = attempt.await("staging", cancellation -> deployment.stageResolved(candidate, cancellation));
            attempt.phase = "server-thread validation";
            if (resources != server.getResourceManager()
                    || !contract.equals(Minecraft263PrimaryLobbyAdapter.captureHostContract(server))
                    || !content.sameCapabilitiesAs(HostContentSnapshot.capture(server))) {
                throw new IllegalStateException("Primary lobby host changed during staging");
            }
            var installed = attempt.await("cutover", cancellation -> deployment.commit(staged, cancellation));
            attempt.phase = "server-thread initialization";
            Minecraft263PrimaryLobbyAdapter.initializeBeforeLevelsOpen(server, installed);
            attempt.state.set(PrimaryLobbyAttempt.State.INSTALLED);
            synchronized (BOOTSTRAPS) {
                STARTUPS.put(server, new Startup(true, config, enrolled));
                BOOTSTRAPS.put(server, new PrimaryLobbyBootstrap(primary, attempt, deployment, installed, contract,
                    TimeUnit.MILLISECONDS.toNanos(config.stabilityMillis()), lastStable));
            }
        } catch (InterruptedException | ExecutionException | TimeoutException | RuntimeException failure) {
            Throwable cause = failure instanceof ExecutionException ? failure.getCause() : failure;
            var settlement = attempt.settleFailure();
            forgetWhenSettled(primary, attempt, settlement);
            attempt.waitForSettlement(settlement, cause);
            throw new IllegalStateException("Primary lobby bootstrap failed (" + attempt.diagnostics() + ")", cause);
        }
    }

    static LobbyReleaseStore deploymentReleases(ServerStorageServices.Paths paths, SpatialArtifactPins pins) {
        var worlds = paths.worldRoot();
        var templates = net.methanium.veiled.infrastructure.world.template.WorldTemplateStore.readOnly(worlds.resolve("templates"));
        var acoustics = net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore.readOnly(worlds.resolve("acoustics"));
        return new LobbyReleaseStore(worlds.resolveSibling("lobby-releases"), worlds, templates, acoustics, pins,
            LobbyReleaseStore.InventoryStartup.IGNORE, null, paths.standalonePathSourceDirectory());
    }

    static void claim(Path primary, PrimaryLobbyAttempt attempt) {
        var normalized = primary.toAbsolutePath().normalize();
        synchronized (ATTEMPTS) {
            requireUnclaimed(normalized);
            ATTEMPTS.put(normalized, attempt);
        }
    }

    private static void requireUnclaimed(Path primary) {
        var previous = ATTEMPTS.get(primary);
        if (previous != null) {
            throw new IllegalStateException("Primary lobby installation still owns this save (" + previous.diagnostics() + ")");
        }
    }

    private static void forgetWhenSettled(Path primary, PrimaryLobbyAttempt attempt, CompletableFuture<Void> settlement) {
        settlement.whenComplete((ignored, failure) -> {
            if (failure == null) forget(primary, attempt);
            else net.methanium.veiled.Veiled.LOGGER.error("Primary lobby recovery required (" + attempt.diagnostics() + ")", failure);
        });
    }

    static void forget(Path primary, PrimaryLobbyAttempt attempt) {
        synchronized (ATTEMPTS) {
            ATTEMPTS.remove(primary.toAbsolutePath().normalize(), attempt);
        }
    }

    public static Startup startup(MinecraftServer server) {
        synchronized (BOOTSTRAPS) {
            return STARTUPS.getOrDefault(server, Startup.DISABLED);
        }
    }

    public static void clearStartup(MinecraftServer server) {
        synchronized (BOOTSTRAPS) {
            STARTUPS.remove(server);
        }
    }

    public static PrimaryLobbyBootstrap find(MinecraftServer server) {
        synchronized (BOOTSTRAPS) {
            return BOOTSTRAPS.get(server);
        }
    }

    public static CompletableFuture<Void> releaseAfter(MinecraftServer server, CompletableFuture<Void> dependencies) {
        var bootstrap = find(server);
        if (bootstrap == null) return dependencies.copy();
        return bootstrap.releaseWhenClosed(dependencies, () -> {
            synchronized (BOOTSTRAPS) {
                BOOTSTRAPS.remove(server, bootstrap);
            }
        });
    }

    public InstalledLobby installed() { return installed; }
    public SpatialArtifactPins pins() { return pins; }

    public PrimaryLobbyHostContract hostContract() { return hostContract; }
    public PrimaryLobbyReceipt lastStableReceipt() { return lastStable == null ? null : lastStable.installation(); }
    public Set<LobbyReleaseIdentity> retainedReleases() { return installer.retainedReleases(); }
    public boolean deploymentRetentionComplete() { return installer.retentionComplete(); }

    public StableLobbyWriteIntent acceptStableCheckpoint(LobbyHealthCheckpoint checkpoint, long generation) {
        if (!installed.receipt().installationId().equals(checkpoint.installationId()) || checkpoint.generation() != generation
                || checkpoint.requiredHealthyNanos() != requiredHealthyNanos
                || !hostContract.equals(checkpoint.hostValidation())) {
            throw new IllegalArgumentException("Stale primary lobby health checkpoint");
        }
        return new StableLobbyWriteIntent(installed.receipt(), lastStable, checkpoint);
    }

    public synchronized WorldIoExecutor.Submission<PrimaryLobbyInstaller.StablePromotion> markStableJob(
            StableLobbyWriteIntent intent) {
        if (!installed.receipt().equals(intent.candidate().installation())) {
            throw new IllegalArgumentException("Primary lobby stable write belongs to another installation");
        }
        if (closing) return new WorldIoExecutor.Submission<>(false,
            CompletableFuture.failedFuture(new IllegalStateException("Primary lobby is closing")),
            CompletableFuture.completedFuture(null));

        return worker.submit(() -> installer.markStable(intent));
    }

    public synchronized void beginShutdown() {
        closing = true;
    }

    public synchronized WorldIoExecutor.Submission<Void> beginClose() {
        if (closeJob == null) {
            beginShutdown();
            attempt.phase = "installer close";
            closeJob = worker.submit(() -> {
                installer.close();
                return null;
            });
            worker.drain();
        }
        return closeJob;
    }

    public DrainOutcome finishShutdown(MinecraftServer server, ShutdownDeadline deadline, DrainOutcome prerequisites) {
        if (!prerequisites.isSettled()) return DrainOutcome.retained("primary lobby installer", prerequisites.resource());

        var job = beginClose();
        deadline.await(server, () -> job.workerFinished().isDone() && job.completion().isDone());
        return pollClose();
    }

    CompletableFuture<Void> releaseWhenClosed(Runnable forgetOwner) {
        var job = beginClose();
        return CompletableFuture.allOf(job.workerFinished(), job.completion()).thenRun(() -> {
            forgetOwner.run();
            forget(primary, attempt);
        });
    }

    CompletableFuture<Void> releaseWhenClosed(CompletableFuture<Void> dependencies, Runnable forgetOwner) {
        return dependencies.thenCompose(ignored -> releaseWhenClosed(forgetOwner));
    }

    private synchronized DrainOutcome pollClose() {
        if (closeJob == null || !closeJob.workerFinished().isDone() || !closeJob.completion().isDone()) {
            return DrainOutcome.retained("primary lobby installer", "The installer worker has yet to return");
        }
        try {
            closeJob.workerFinished().join();
            closeJob.completion().join();
            return DrainOutcome.settled("primary lobby installer");
        } catch (RuntimeException failure) {
            return DrainOutcome.failed("primary lobby installer", failure);
        }
    }
}
