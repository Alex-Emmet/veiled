package net.methanium.veiled.server.lobby.bootstrap;

import java.nio.file.Path;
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
import net.methanium.veiled.server.lobby.LobbyReleaseStore;
import net.methanium.veiled.server.lobby.PublicLobbyConfig;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;

public final class PrimaryLobbyBootstrap implements AutoCloseable {
    private static final Map<MinecraftServer, PrimaryLobbyBootstrap> BOOTSTRAPS = new IdentityHashMap<>();
    private static final Map<Path, PrimaryLobbyAttempt> ATTEMPTS = new HashMap<>();
    private static final Duration INSTALL_PHASE_TIMEOUT = Duration.ofMinutes(10);
    private static final Duration SETTLEMENT_TIMEOUT = Duration.ofSeconds(30);

    private final WorldIoExecutor worker;
    private boolean closed;
    private final PrimaryLobbyInstaller installer;
    private final SpatialArtifactPins pins;
    private final InstalledLobby installed;

    private PrimaryLobbyBootstrap(WorldIoExecutor worker, PrimaryLobbyInstaller installer,
            SpatialArtifactPins pins, InstalledLobby installed) {
        this.worker = worker;
        this.installer = installer;
        this.pins = pins;
        this.installed = installed;
    }

    public static void beforeLevelsOpen(MinecraftServer server) {
        if (HostedServerContexts.get(server) != null) return;
        if (server.getLevel(Level.OVERWORLD) != null) {
            throw new IllegalStateException("Primary lobby installation requires an unopened Overworld");
        }
        var primary = ((MinecraftServerWorldAccess) server).veiled$storageAccess().getDimensionPath(Level.OVERWORLD)
            .toAbsolutePath().normalize();
        var paths = ServerStorageServices.paths(null);
        var attempt = new PrimaryLobbyAttempt(INSTALL_PHASE_TIMEOUT, SETTLEMENT_TIMEOUT);
        synchronized (ATTEMPTS) {
            var previous = ATTEMPTS.putIfAbsent(primary, attempt);
            if (previous != null) {
                throw new IllegalStateException("Primary lobby installation still owns this save (" + previous.diagnostics() + ")");
            }
        }

        try {
            var deployment = attempt.await("installer construction", cancellation -> {
                var templates = net.methanium.veiled.infrastructure.world.template.WorldTemplateStore.readOnly(
                    paths.worldRoot().resolve("templates"));
                var acoustics = net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore.readOnly(
                    paths.worldRoot().resolve("acoustics"));
                var releases = new LobbyReleaseStore(paths.worldRoot().resolveSibling("lobby-releases"),
                    paths.worldRoot(), templates, acoustics, attempt.pins, cancellation);
                var installer = new PrimaryLobbyInstaller(primary, releases, paths.worldRoot(), attempt.pins,
                    checkpoint -> attempt.checkpoint = checkpoint);
                attempt.installer = installer;
                return installer;
            });
            attempt.await("journal recovery", cancellation -> { deployment.recover(cancellation); return null; });
            var selected = attempt.await("release selection", cancellation -> {
                var config = PublicLobbyConfig.load(paths.worldConfigPath());
                cancellation.check();
                boolean enrolled = PrimaryLobbyOwnership.isEnrolled(primary);
                if (!enrolled && !server.isDedicatedServer()) return null;
                if (enrolled && !config.enabled()) {
                    throw new IllegalStateException("The enrolled primary lobby requires an enabled release or offline decommission");
                }
                if (config.enabled() && !enrolled) {
                    throw new IllegalStateException("Enroll the primary save before enabling the public lobby");
                }
                return config.enabled() ? config.release() : null;
            });
            if (selected == null) {
                forgetWhenSettled(primary, attempt, attempt.finishWithoutInstallation());
                return;
            }

            var resources = server.getResourceManager();
            var staged = attempt.await("staging", cancellation -> {
                Minecraft263PrimaryLobbyAdapter.validateGenerationResources(resources);
                return deployment.stage(selected, cancellation);
            });
            attempt.phase = "server-thread validation";
            Minecraft263PrimaryLobbyAdapter.validateBeforeOpen(server, staged);
            var installed = attempt.await("cutover", cancellation -> deployment.commit(staged, cancellation));
            attempt.phase = "server-thread initialization";
            Minecraft263PrimaryLobbyAdapter.initializeBeforeLevelsOpen(server, installed);
            attempt.state.set(PrimaryLobbyAttempt.State.INSTALLED);
            synchronized (BOOTSTRAPS) {
                BOOTSTRAPS.put(server, new PrimaryLobbyBootstrap(attempt.worker, deployment, attempt.pins, installed));
            }
            forget(primary, attempt);
        } catch (InterruptedException | ExecutionException | TimeoutException | RuntimeException failure) {
            Throwable cause = failure instanceof ExecutionException ? failure.getCause() : failure;
            var settlement = attempt.settleFailure();
            forgetWhenSettled(primary, attempt, settlement);
            attempt.waitForSettlement(settlement, cause);
            throw new IllegalStateException("Primary lobby bootstrap failed (" + attempt.diagnostics() + ")", cause);
        }
    }

    private static void forgetWhenSettled(Path primary, PrimaryLobbyAttempt attempt, CompletableFuture<Void> settlement) {
        settlement.whenComplete((ignored, failure) -> {
            if (failure == null) forget(primary, attempt);
            else net.methanium.veiled.Veiled.LOGGER.error("Primary lobby recovery required (" + attempt.diagnostics() + ")", failure);
        });
    }

    private static void forget(Path primary, PrimaryLobbyAttempt attempt) {
        synchronized (ATTEMPTS) {
            ATTEMPTS.remove(primary, attempt);
        }
    }

    public static PrimaryLobbyBootstrap find(MinecraftServer server) {
        synchronized (BOOTSTRAPS) {
            return BOOTSTRAPS.get(server);
        }
    }

    public static void release(MinecraftServer server) {
        PrimaryLobbyBootstrap bootstrap;
        synchronized (BOOTSTRAPS) {
            bootstrap = BOOTSTRAPS.remove(server);
        }
        if (bootstrap != null) bootstrap.close();
    }

    public InstalledLobby installed() { return installed; }
    public SpatialArtifactPins pins() { return pins; }

    public synchronized CompletableFuture<Void> markReady() {
        if (closed) return CompletableFuture.failedFuture(new IllegalStateException("Primary lobby is closed"));
        return worker.<Void>submit(() -> {
            installer.markReady(installed);
            return null;
        }).completion();
    }

    @Override
    public void close() {
        WorldIoExecutor.Submission<Void> closing;
        synchronized (this) {
            if (closed) return;
            closed = true;
            closing = worker.submit(() -> {
                installer.close();
                return null;
            });
            worker.drain();
        }
        closing.workerFinished().join();
        closing.completion().join();
    }
}
