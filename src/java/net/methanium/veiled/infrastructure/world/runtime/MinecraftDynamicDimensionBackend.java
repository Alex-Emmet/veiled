package net.methanium.veiled.infrastructure.world.runtime;

import net.methanium.veiled.infrastructure.world.storage.IoProgress;

import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.WorldState;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.server.lifecycle.DrainOutcome;
import net.methanium.veiled.server.lifecycle.ShutdownDeadline;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.LevelStem;
import net.methanium.veiled.mixin.persistence.MinecraftServerWorldAccess;

/** Coordinates runtime recovery, cloning, level lifecycle, and template publication. */
public final class MinecraftDynamicDimensionBackend implements DynamicDimensionBackend {

    private final MinecraftServer server;
    private final WorldTemplateStore templates;
    private final RuntimeLevelRegistry runtimes;
    private final TemplateRevisionPublisher publisher;
    private final WorldIoExecutor io;
    private final WorldIoExecutor releaseIo = new WorldIoExecutor("Veiled-Runtime-Release", 64);
    private final CompletableFuture<Void> recoveryReady;
    private boolean stopping;
    private final RuntimeDimensionCloner cloner;

    public MinecraftDynamicDimensionBackend(MinecraftServer server) {
        this(server, new MinecraftServerLevelLifecycle(server), new WorldTemplateStore(FabricLoader.getInstance().getGameDir()
            .resolve("veiled-worlds").resolve("templates")),
            FabricLoader.getInstance().getGameDir().resolve("veiled-worlds").resolve("runtime"));
    }

    public MinecraftDynamicDimensionBackend(MinecraftServer server, ServerLevelLifecycle lifecycle,
            WorldTemplateStore templates, Path runtimeRoot) {
        this(server, lifecycle, templates, runtimeRoot, new WorldIoExecutor());
    }

    MinecraftDynamicDimensionBackend(MinecraftServer server, ServerLevelLifecycle lifecycle,
            WorldTemplateStore templates, Path runtimeRoot, WorldIoExecutor io) {
        this.server = server;
        this.runtimes = new RuntimeLevelRegistry(server, lifecycle, runtimeRoot, runtimeRoot.resolveSibling("trash"), releaseIo);
        Path trashRoot = runtimeRoot.resolveSibling("trash");
        this.templates = templates;
        WorldTemplateStore matchTemplates = templates.matchVariants();
        publisher = new TemplateRevisionPublisher(server, runtimes, templates, matchTemplates, io);
        this.io = io;
        var primaryRoot = ((MinecraftServerWorldAccess) server).veiled$storageAccess().getDimensionPath(Level.OVERWORLD);
        recoveryReady = RuntimeStorageRelease.workersForRoot(runtimeRoot).thenCompose(ignored -> io.run(() -> {
            refusePrimaryStorage(primaryRoot, runtimeRoot);
            refusePrimaryStorage(primaryRoot, trashRoot);
            Files.createDirectories(runtimeRoot);
            RuntimeStorageRelease.recover(runtimeRoot, trashRoot);
            try (var worlds = Files.newDirectoryStream(runtimeRoot)) {
                for (Path world : worlds) FileTreeOps.deleteTree(world);
            }
            FileTreeOps.deleteTree(trashRoot);
        }));
        cloner = new RuntimeDimensionCloner(server, runtimes, templates, matchTemplates, io, recoveryReady, runtimeRoot);
        recoveryReady.whenComplete((ignored, failure) -> {
            if (failure != null) Veiled.LOGGER.error("Veiled runtime recovery failed; world allocation is blocked", failure);
        });
    }

    private static void refusePrimaryStorage(Path primary, Path disposable) throws IOException {
        if (Files.isSymbolicLink(disposable))
            throw new IOException("Disposable world storage is a symbolic link: " + disposable);
        var primaryRoot = primary.toRealPath();
        var canonical = Files.exists(disposable) ? disposable.toRealPath()
            : disposable.toAbsolutePath().normalize();
        if (primaryRoot.startsWith(canonical) || primary.toAbsolutePath().normalize().startsWith(disposable.toAbsolutePath().normalize()))
            throw new IOException("Primary world is inside disposable world storage: " + disposable);
    }

    @Override
    public ServerLevel cloneWorld(WorldSource source, String targetId) {
        CompletableFuture<ServerLevel> ready = cloneWorldAsync(source, targetId);
        server.managedBlock(ready::isDone);
        return ready.join();
    }

    @Override
    public CompletableFuture<ServerLevel> cloneWorldAsync(WorldSource source, String targetId) {
        return cloner.cloneWorldAsync(source, targetId);
    }

    @Override
    public CompletableFuture<ServerLevel> cloneWorldAsync(WorldSource source, String targetId,
            java.util.function.Consumer<IoProgress> progress) {
        return cloner.cloneWorldAsync(source, targetId, progress);
    }

    @Override
    public void cancelClone(String runtimeId) {
        cloner.cancelClone(runtimeId);
    }

    @Override
    public boolean ownsRuntime(String id, ServerLevel level) {
        RuntimeServerThread.require(server);
        return RuntimeDimensionIds.isRuntime(level) && runtimes.contains(id, level);
    }

    @Override
    public void saveWorld(String id) {
        runtimes.saveWorld(id);
    }

    @Override
    public void deleteWorld(String id) {
        runtimes.deleteWorld(id);
    }

    @Override
    public boolean advanceDeleteWorld(String id) {
        return runtimes.advanceDeleteWorld(id);
    }

    @Override
    public void rollbackClone(String id, ServerLevel level) {
        cloner.retireClone(id, level);
    }

    @Override
    public void shutdown() {
        var outcome = finishShutdown(ShutdownDeadline.after(java.time.Duration.ofMillis(
            net.methanium.veiled.infrastructure.world.VeiledWorldConfig.DEFAULT_SHUTDOWN_MILLIS), System::nanoTime));
        if (!outcome.isSettled()) throw new IllegalStateException(outcome.toString());
    }

    @Override
    public void beginShutdown() {
        RuntimeServerThread.require(server);
        if (stopping) return;
        stopping = true;
        cloner.stop();
    }

    @Override
    public DrainOutcome finishShutdown(ShutdownDeadline deadline) {
        beginShutdown();
        if (!deadline.await(server, () -> cloner.isSettled() && !runtimes.hasSourceSnapshots())) {
            return DrainOutcome.retained("dimension backend", "Runtime clones or source snapshots still own storage");
        }
        deadline.await(server, () -> !cloner.retryCancelledReleases() || !cloner.hasCancelledReleases());
        if (cloner.hasCancelledReleases()) {
            return DrainOutcome.retained("dimension backend", "Cancelled runtime cleanup remains pending");
        }
        var drained = CompletableFuture.allOf(io.drain(), releaseIo.drain());
        if (!deadline.await(server, drained::isDone)) {
            return DrainOutcome.retained("dimension backend", "Backend workers still own storage");
        }
        return DrainOutcome.settled("dimension backend");
    }

    @Override public void tick() { cloner.retryCancelledReleases(); }

    @Override
    public DynamicWorldDiagnostics diagnostics() {
        RuntimeServerThread.require(server);
        return runtimes.diagnostics(cloner.preparingCount(), stopping ? "STOPPING" : recoveryReady.isCompletedExceptionally() ? "FAILED"
            : recoveryReady.isDone() ? "READY" : "RECOVERING");
    }

    @Override public void publishTemplateRevision(String id, long revision, String source) {
        publisher.publishTemplateRevision(id, revision, source);
    }
    @Override public void deleteTemplateRevision(String id, long revision) { publisher.deleteTemplateRevision(id, revision); }
    @Override public boolean hasMatchTemplate(String id, long revision) { return publisher.hasMatchTemplate(id, revision); }
    @Override public CompletableFuture<Void> publishMatchTemplateAsync(String id, long revision, String source) {
        return publisher.publishMatchTemplateAsync(id, revision, source);
    }
    @Override public CompletableFuture<Void> publishTemplateRevisionAsync(String id, long revision, String source) {
        return publisher.publishTemplateRevisionAsync(id, revision, source);
    }
    @Override public CompletableFuture<Void> publishTemplateRevisionAsync(String id, long revision, String source,
            net.methanium.veiled.map.publication.PublicationProgress progress) {
        return publisher.publishTemplateRevisionAsync(id, revision, source, progress);
    }
    @Override public CompletableFuture<Void> stageTemplateRevisionAsync(String id, long revision, String source,
            WorldTemplateStore staging, net.methanium.veiled.map.publication.PublicationProgress progress) {
        return publisher.publishTemplateRevisionAsync(id, revision, source, staging, progress);
    }
    @Override public java.util.Set<Long> templateRevisions(String id) { return publisher.templateRevisions(id); }

    @Override
    public WorldState templateState(String id, long revision) {
        return templateState(id, revision, false);
    }

    @Override
    public WorldState templateState(String id, long revision, boolean allowLegacyEditor) {
        try {
            if (recoveryReady.isCompletedExceptionally() || stopping) return WorldState.FAILED;
            if (!recoveryReady.isDone()) return WorldState.UNAVAILABLE;
            if (templates.exists(id, revision) && (!allowLegacyEditor || templates.hasManifest(id, revision))
                    && !templates.validate(id, revision).valid()) return WorldState.FAILED;
            RuntimeTemplateSource template = RuntimeTemplateSource.find(templates, id, revision);
            if (template == null) return WorldState.UNAVAILABLE;
            return hasStem(template.stemSourceId()) ? WorldState.AVAILABLE : WorldState.UNAVAILABLE;
        } catch (RuntimeException exception) {
            Veiled.LOGGER.error("Failed to inspect template {}@{}", id, revision, exception);
            return WorldState.FAILED;
        }
    }


    private boolean hasStem(String id) {
        try {
            ResourceKey<LevelStem> key = ResourceKey.create(Registries.LEVEL_STEM, Identifier.parse(id));
            return server.registryAccess().lookupOrThrow(Registries.LEVEL_STEM).getValue(key) != null;
        } catch (RuntimeException exception) {
            return false;
        }
    }

}
