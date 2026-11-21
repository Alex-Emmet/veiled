package net.methanium.veiled.server.lobby.bootstrap;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.runtime.Minecraft263PrimaryLobbyAdapter;
import net.methanium.veiled.mixin.persistence.MinecraftServerWorldAccess;
import net.methanium.veiled.server.assembly.ServerStorageServices;
import net.methanium.veiled.server.hosting.HostedServerContexts;
import net.methanium.veiled.server.lobby.LobbyReleaseStore;
import net.methanium.veiled.server.lobby.PublicLobbyConfig;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;

public final class PrimaryLobbyBootstrap implements AutoCloseable {
    private static final Map<MinecraftServer, PrimaryLobbyBootstrap> BOOTSTRAPS = new IdentityHashMap<>();
    private static final long INSTALL_PHASE_TIMEOUT_MINUTES = 10;

    private final ExecutorService worker;
    private final PrimaryLobbyInstaller installer;
    private final SpatialArtifactPins pins;
    private final InstalledLobby installed;

    private PrimaryLobbyBootstrap(ExecutorService worker, PrimaryLobbyInstaller installer,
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
        var primary = ((MinecraftServerWorldAccess) server).veiled$storageAccess().getDimensionPath(Level.OVERWORLD);
        var paths = ServerStorageServices.paths(null);
        var worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("veiled-primary-lobby").factory());
        var pins = new SpatialArtifactPins();
        PrimaryLobbyInstaller installer = null;
        boolean transferred = false;
        try {
            var deployment = worker.submit(() -> {
                var templates = net.methanium.veiled.infrastructure.world.template.WorldTemplateStore.readOnly(
                    paths.worldRoot().resolve("templates"));
                var acoustics = net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore.readOnly(
                    paths.worldRoot().resolve("acoustics"));
                var releases = new LobbyReleaseStore(paths.worldRoot().resolveSibling("lobby-releases"),
                    paths.worldRoot(), templates, acoustics, pins);
                return new PrimaryLobbyInstaller(primary, releases, paths.worldRoot(), pins);
            }).get();
            installer = deployment;
            awaitPhase(worker, () -> { deployment.recover(); return null; });
            var selected = worker.submit(() -> {
                var config = PublicLobbyConfig.load(paths.worldConfigPath());
                boolean enrolled = PrimaryLobbyOwnership.isEnrolled(primary);
                if (!enrolled && !server.isDedicatedServer()) return null;
                if (enrolled && !config.enabled()) {
                    throw new IllegalStateException("The enrolled primary lobby requires an enabled release or offline decommission");
                }
                if (config.enabled() && !enrolled) {
                    throw new IllegalStateException("Enroll the primary save before enabling the public lobby");
                }
                return config.enabled() ? config.release() : null;
            }).get();
            if (selected == null) return;

            var resources = server.getResourceManager();
            var staged = awaitPhase(worker, () -> {
                Minecraft263PrimaryLobbyAdapter.validateGenerationResources(resources);
                return deployment.stage(selected);
            });
            Minecraft263PrimaryLobbyAdapter.validateBeforeOpen(server, staged);
            var installed = awaitPhase(worker, () -> deployment.commit(staged));
            Minecraft263PrimaryLobbyAdapter.initializeBeforeLevelsOpen(server, installed);
            synchronized (BOOTSTRAPS) {
                BOOTSTRAPS.put(server, new PrimaryLobbyBootstrap(worker, installer, pins, installed));
            }
            transferred = true;
        } catch (InterruptedException failure) {
            recoverFailed(worker, installer, failure);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Primary lobby bootstrap interrupted", failure);
        } catch (ExecutionException failure) {
            recoverFailed(worker, installer, failure.getCause());
            throw new IllegalStateException("Primary lobby bootstrap failed", failure.getCause());
        } catch (RuntimeException failure) {
            recoverFailed(worker, installer, failure);
            throw failure;
        } finally {
            if (!transferred) {
                worker.close();
                if (installer != null) installer.close();
            }
        }
    }

    private static <T> T awaitPhase(ExecutorService worker, Callable<T> operation)
            throws ExecutionException, InterruptedException {
        var task = worker.submit(operation);
        try {
            return task.get(INSTALL_PHASE_TIMEOUT_MINUTES, TimeUnit.MINUTES);
        } catch (TimeoutException failure) {
            task.cancel(true);
            throw new IllegalStateException("Primary lobby installation phase timed out", failure);
        } catch (InterruptedException failure) {
            task.cancel(true);
            throw failure;
        }
    }

    private static void recoverFailed(ExecutorService worker, PrimaryLobbyInstaller installer, Throwable failure) {
        if (installer == null) return;
        // The worker runs recovery only after the earlier operation has actually returned.
        try {
            CompletableFuture.runAsync(() -> {
                try { installer.recover(); }
                catch (java.io.IOException error) { throw new java.util.concurrent.CompletionException(error); }
            }, worker).join();
        } catch (java.util.concurrent.CompletionException recovery) {
            if (recovery.getCause() != failure) failure.addSuppressed(recovery.getCause());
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

    public CompletableFuture<Void> markReady() {
        var completion = new CompletableFuture<Void>();
        worker.execute(() -> {
            try {
                installer.markReady(installed);
                completion.complete(null);
            } catch (Exception failure) {
                completion.completeExceptionally(failure);
            }
        });
        return completion;
    }

    @Override
    public void close() {
        worker.close();
        installer.close();
    }
}
