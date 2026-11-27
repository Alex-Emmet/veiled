package net.methanium.veiled.infrastructure.world.runtime;

import net.methanium.veiled.infrastructure.world.RuntimeBackendGameTestFixture;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.connection.*;
import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.infrastructure.world.VeiledWorldConfig;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.WorldState;
import net.methanium.veiled.infrastructure.world.preparation.MinecraftWorldHost;
import net.methanium.veiled.infrastructure.world.preparation.WorldPreparationService;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.game.session.state.MatchId;
import java.util.List;
import net.methanium.veiled.server.connection.PlayerDataSafety;
import net.methanium.veiled.server.connection.PlayerPersistenceAnchor;

public final class RuntimeWorldGameTests {
    private enum FailureStage { UNREGISTER, CLOSE }

    @GameTest(maxTicks = 50000)
    public void acousticChunkCallbacksUseTheLevelOwner(GameTestHelper helper) {
        var fixture = runtimeFixture(helper, "acoustic-chunks-");
        var server = helper.getLevel().getServer();
        var backend = fixture.backend();
        var runtime = backend.cloneWorld(new WorldSource.Generated("minecraft:overworld"), fixture.id());
        var position = new ChunkPos(32, 32);
        var levels = List.of(runtime, server.overworld());
        var owners = levels.stream().map(ServerLevel::dimension).collect(java.util.stream.Collectors.toUnmodifiableSet());
        var observedServer = new java.lang.ref.WeakReference<>(server);
        var loads = new java.util.HashSet<ResourceKey<Level>>();
        var promotions = new java.util.HashSet<ResourceKey<Level>>();
        var demotions = new java.util.HashSet<ResourceKey<Level>>();
        var unloads = new java.util.HashSet<ResourceKey<Level>>();
        var unloadEarly = new java.util.HashSet<ResourceKey<Level>>();
        var threadFailure = new java.util.concurrent.atomic.AtomicBoolean();
        var orderFailure = new java.util.concurrent.atomic.AtomicBoolean();
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> {
            if (observedServer.get() != level.getServer() || !chunk.getPos().equals(position) || !owners.contains(level.dimension())) return;
            if (!level.getServer().isSameThread()) threadFailure.set(true);
            else loads.add(level.dimension());
        });
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents.FULL_CHUNK_STATUS_CHANGE.register((level, chunk, oldStatus, newStatus) -> {
            if (observedServer.get() != level.getServer() || !chunk.getPos().equals(position) || !owners.contains(level.dimension())) return;
            if (!level.getServer().isSameThread()) { threadFailure.set(true); return; }
            if (oldStatus == net.minecraft.server.level.FullChunkStatus.INACCESSIBLE) {
                if (!loads.contains(level.dimension())) orderFailure.set(true);
                promotions.add(level.dimension());
            }
            if (newStatus == net.minecraft.server.level.FullChunkStatus.INACCESSIBLE) {
                if (!promotions.contains(level.dimension())) orderFailure.set(true);
                demotions.add(level.dimension());
                if (level.getChunkSource().getChunkNow(position.x(), position.z()) == chunk) unloadEarly.add(level.dimension());
            }
        });
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            if (observedServer.get() != level.getServer() || !chunk.getPos().equals(position) || !owners.contains(level.dimension())) return;
            if (!level.getServer().isSameThread()) { threadFailure.set(true); return; }
            if (!demotions.contains(level.dimension())) orderFailure.set(true);
            unloads.add(level.dimension());
        });
        var preparation = new WorldPreparationService();
        helper.onEachTick(() -> preparation.tick(server.getTickCount()));
        var result = levels.stream().map(level -> preparation.prepareRequiredChunks(level, java.util.Set.of(net.minecraft.world.level.ChunkPos.pack(position.x(), position.z()))).future()).toList();
        var loaded = java.util.concurrent.CompletableFuture.allOf(result.toArray(java.util.concurrent.CompletableFuture[]::new));
        helper.startSequence().thenWaitUntil(() -> {
            helper.assertTrue(loaded.isDone(), "Waiting for chunk preparation");
            loaded.join();
            if (threadFailure.get() || !loads.equals(owners) || !promotions.equals(owners))
                throw new IllegalStateException("Chunk loads and promotions did not run on the server thread");
            for (var level : levels) if (level.getChunkSource().getChunkNow(position.x(), position.z()) == null)
                throw new IllegalStateException("Preparation did not make the promoted chunk accessible");
        }).thenExecute(() -> result.forEach(future -> future.join().release())).thenWaitUntil(() -> {
            if (threadFailure.get()) throw new IllegalStateException("Chunk removal ran off the server thread");
            helper.assertTrue(demotions.equals(owners) && unloads.equals(owners), "Waiting for chunk removal");
        }).thenExecuteAfter(1, () -> {
            helper.assertFalse(orderFailure.get(), "Expected chunk load, promotion, demotion, then unload");
            for (var level : levels) helper.assertTrue(level.getChunkSource().getChunkNow(position.x(), position.z()) == null,
                "Unloaded chunk remained accessible");
            net.methanium.veiled.Veiled.LOGGER.info("Acoustic callback test saw the old chunk during demotion in {}", unloadEarly);
            observedServer.clear();
            backend.deleteWorld(fixture.id());
            backend.shutdown();
        }).thenSucceed();
    }

    @GameTest(maxTicks = 50000)
    public void legacyTemplateRequiresAnEditorUpgradeBeforeMatchUse(GameTestHelper helper) throws Exception {
        String id = "legacy-upgrade-" + UUID.randomUUID();
        Path root = RuntimeBackendGameTestFixture.root(id);
        Path source = Files.createDirectories(root.resolve("source/region")).getParent();
        Files.write(source.resolve("region/r.0.0.mca"), new byte[8192]);
        var templates = new WorldTemplateStore(root.resolve("templates"));
        templates.publish(id, 1, source, "minecraft:overworld");
        Files.delete(templates.require(id, 1).dimension().getParent().resolve("manifest.json"));
        var server = helper.getLevel().getServer();
        var backend = new MinecraftDynamicDimensionBackend(server, new MinecraftServerLevelLifecycle(server), templates,
            root.resolve("runtime"));
        var rejected = backend.cloneWorldAsync(new WorldSource.Template(id, 1), id + "-match");
        server.managedBlock(rejected::isDone);
        if (!rejected.isCompletedExceptionally() || backend.templateState(id, 1) != WorldState.FAILED
                || backend.templateState(id, 1, true) != WorldState.AVAILABLE)
            throw new AssertionError("Legacy revision was accepted for match use or rejected for editor migration");
        backend.cloneWorld(new WorldSource.Template(id, 1, true), id + "-editor");
        backend.deleteWorld(id + "-editor");
        backend.shutdown();
        helper.succeed();
    }

    @GameTest(maxTicks = 50000)
    public void shutdownDuringPreparationSettlesTheCloneWithoutAttaching(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        String id = "shutdown-preparing-" + UUID.randomUUID();
        Path root = RuntimeBackendGameTestFixture.root(id);
        var io = new WorldIoExecutor();
        var backend = new MinecraftDynamicDimensionBackend(server, new MinecraftServerLevelLifecycle(server),
            new WorldTemplateStore(root.resolve("templates")), root.resolve("runtime"), io);
        var release = new java.util.concurrent.CountDownLatch(1);
        io.run(release::await);
        try {
            var clone = backend.cloneWorldAsync(new WorldSource.Generated("minecraft:overworld"), id);
            server.managedBlock(() -> backend.diagnostics().preparingRuntimes() == 1 || clone.isDone());
            if (clone.isDone()) throw new AssertionError("Clone overtook the blocked I/O job");
            release.countDown();
            backend.shutdown();
            if (!clone.isCompletedExceptionally()) throw new AssertionError("Shutdown left the clone unsettled");
            if (backend.diagnostics().preparingRuntimes() != 0 || backend.diagnostics().activeRuntimes() != 0
                    || backend.diagnostics().sourceSnapshots() != 0 || Files.exists(root.resolve("runtime").resolve(id)))
                throw new AssertionError("Shutdown retained preparation resources");
            helper.succeed();
        } finally { release.countDown(); }
    }

    @GameTest(maxTicks = 50000)
    public void failedStartupCleanupBlocksRuntimeAllocation(GameTestHelper helper) throws Exception {
        var server = helper.getLevel().getServer();
        String id = "failed-recovery-" + UUID.randomUUID();
        Path root = RuntimeBackendGameTestFixture.root(id);
        var io = new WorldIoExecutor();
        var release = new java.util.concurrent.CountDownLatch(1);
        io.run(release::await);
        var backend = new MinecraftDynamicDimensionBackend(server, new MinecraftServerLevelLifecycle(server),
            new WorldTemplateStore(root.resolve("templates")), root.resolve("runtime"), io);
        try {
            // Block recovery after storage initialization without relying on filesystem permissions.
            Files.delete(root.resolve("runtime"));
            Files.writeString(root.resolve("runtime"), "blocked runtime directory");
            release.countDown();
            var clone = backend.cloneWorldAsync(new WorldSource.Generated("minecraft:overworld"), id);
            server.managedBlock(clone::isDone);
            if (!clone.isCompletedExceptionally() || !backend.diagnostics().recoveryState().equals("FAILED")
                    || backend.diagnostics().activeRuntimes() != 0 || backend.diagnostics().preparingRuntimes() != 0)
                throw new AssertionError("Failed recovery was reported as ready");
            helper.succeed();
        } finally {
            release.countDown();
            backend.shutdown();
        }
    }

    @GameTest
    public void clearingNextTickQueueDiscardsScheduledClosures(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var queue = new net.methanium.veiled.server.runtime.ServerNextTickQueue();
        var ran = new java.util.concurrent.atomic.AtomicBoolean();
        queue.schedule(server, () -> ran.set(true));
        if (queue.size() != 1 || queue.clear(server) != 1 || queue.size() != 0)
            throw new AssertionError("Next-tick queue did not discard its callback");
        if (queue.clear(server) != 0) throw new AssertionError("Empty queue discarded tasks");
        queue.runScheduled(server);
        if (ran.get()) throw new AssertionError("Discarded callback ran");
        helper.succeed();
    }

    @GameTest(maxTicks = 50000)
    public void preparationLeaseReleaseIsIdempotent(GameTestHelper helper) {
        var level = helper.getLevel();
        var preparation = new WorldPreparationService();
        helper.onEachTick(() -> preparation.tick(level.getServer().getTickCount()));
        preparation.prepareNewEditorAsync(level,
            new PositionRegion(0.5, 80, 0.5, 0, 0, 1)).future().whenComplete((lease, failure) ->
                helper.runAfterDelay(1, () -> {
                    if (failure != null) throw new IllegalStateException("Preparation failed: " + failure, failure);
                    if (lease.chunkCount() != 1 || lease.released())
                        throw new AssertionError("Unexpected preparation lease state");
                    lease.release();
                    lease.release();
                    helper.startSequence().thenWaitUntil(() ->
                        helper.assertTrue(lease.released(), "Waiting for the preparation release receipt")).thenSucceed();
                }));
    }

    private static final class FailOnceLifecycle implements ServerLevelLifecycle {
        private final ServerLevelLifecycle delegate;
        private final FailureStage stage;
        private boolean failed;

        private FailOnceLifecycle(ServerLevelLifecycle delegate, FailureStage stage) {
            this.delegate = delegate;
            this.stage = stage;
        }

        @Override
        public ServerLevel attach(LevelStorageSource.LevelStorageAccess storage, ResourceKey<Level> key,
                LevelStem stem) {
            return delegate.attach(storage, key, stem);
        }

        @Override
        public void unregister(ResourceKey<Level> key, ServerLevel level) {
            if (stage == FailureStage.UNREGISTER && !failed) {
                failed = true;
                throw new IllegalStateException("synthetic unregister failure");
            }
            delegate.unregister(key, level);
        }

        @Override
        public void close(ServerLevel level) {
            if (stage == FailureStage.CLOSE && !failed) {
                failed = true;
                throw new IllegalStateException("synthetic close failure");
            }
            delegate.close(level);
        }
    }

    @GameTest(maxTicks = 100)
    public void runtimeTicksAndUnloads(GameTestHelper helper) {
        String id = "tick-" + UUID.randomUUID();
        var server = helper.getLevel().getServer();
        Path runtimeRoot = RuntimeBackendGameTestFixture.root(id);
        var backend = new MinecraftDynamicDimensionBackend(server, new MinecraftServerLevelLifecycle(server),
            new WorldTemplateStore(runtimeRoot.resolve("templates")), runtimeRoot.resolve("runtime"));
        ServerLevel runtime = backend.cloneWorld(new WorldSource.Generated("minecraft:overworld"), id);
        RuntimeTickTracker.Watch watch = RuntimeTickTracker.watch(runtime.dimension());

        helper.runAfterDelay(10, () -> {
            try {
                if (watch.ticks() == 0) throw new AssertionError("Runtime level did not tick");
                if (server.getLevel(runtime.dimension()) != runtime)
                    throw new AssertionError("Runtime level was not registered");
                backend.deleteWorld(id);
                if (server.getLevel(runtime.dimension()) != null || server.levelKeys().contains(runtime.dimension()))
                    throw new AssertionError("Runtime level remained registered after unload");
                for (ServerLevel level : server.getAllLevels()) {
                    if (level == runtime) throw new AssertionError("Unloaded level remained in server iteration");
                }
                Path root = runtimeRoot.resolve("runtime").resolve(id);
                if (Files.exists(root)) throw new AssertionError("Runtime storage remained after unload");
                int ticksAtUnload = watch.ticks();
                helper.runAfterDelay(10, () -> {
                    try {
                        if (watch.ticks() != ticksAtUnload)
                            throw new AssertionError("Unloaded level kept ticking");
                        helper.succeed();
                    } finally {
                        watch.close();
                    }
                });
            } catch (Throwable failure) {
                watch.close();
                try {
                    backend.deleteWorld(id);
                } catch (Throwable cleanup) {
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            }
        });
    }

    @GameTest(maxTicks = 50000)
    public void publishedTemplateRestoresSavedBlocks(GameTestHelper helper) {
        var fixture = runtimeFixture(helper, "");
        String id = fixture.id();
        String templateId = "gametest-" + id;
        String sourceId = "source-" + id;
        String restoredId = "restored-" + id;
        var backend = fixture.backend();
        ServerLevel source = backend.cloneWorld(new WorldSource.Generated("minecraft:overworld"), sourceId);
        BlockPos marker = new BlockPos(0, 80, 0);
        source.getChunkSource().addTicketAndLoadWithRadius(TicketType.PLAYER_LOADING, new ChunkPos(0, 0), 2)
            .whenComplete((result, failure) -> helper.runAfterDelay(1, () -> {
                try {
                    if (failure != null) throw new IllegalStateException("Source chunk failed to load", failure);
                    source.setBlockAndUpdate(marker, Blocks.GOLD_BLOCK.defaultBlockState());
                    backend.publishTemplateRevision(templateId, 1, sourceId);
                    if (backend.templateState(templateId, 1) != WorldState.AVAILABLE)
                        throw new AssertionError("Published template is unavailable");
                    backend.deleteWorld(sourceId);
                    ServerLevel restored = backend.cloneWorld(new WorldSource.Template(templateId, 1), restoredId);
                    restored.getChunkSource().addTicketAndLoadWithRadius(TicketType.PLAYER_LOADING, new ChunkPos(0, 0), 2)
                        .whenComplete((restoredResult, restoredFailure) -> helper.runAfterDelay(1, () -> {
                            try {
                                if (restoredFailure != null) throw new IllegalStateException("Restored chunk failed to load", restoredFailure);
                                if (!restored.getBlockState(marker).is(Blocks.GOLD_BLOCK))
                                    throw new AssertionError("Saved block was not restored from the template");
                                backend.deleteWorld(restoredId);
                                backend.deleteTemplateRevision(templateId, 1);
                                helper.succeed();
                            } catch (Throwable error) {
                                helper.fail(error.getMessage());
                            }
                        }));
                } catch (Throwable error) {
                    helper.fail(error.getMessage());
                }
            }));
    }

    @GameTest(maxTicks = 50000)
    public void newEditorWorldPreparesAndMatchWorldLoadsWithoutStalling(GameTestHelper helper) {
        var fixture = runtimeFixture(helper, "editor-");
        var id = fixture.id();
        var server = helper.getLevel().getServer();
        var root = fixture.root();
        var backend = fixture.backend();
        PositionRegion origin = new PositionRegion(0.5, 80, 0.5, 0, 0, 1);
        var artifacts = new net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore(root.resolve("acoustics"));
        var host = new MinecraftWorldHost(server, backend,
            new VeiledWorldConfig("minecraft:overworld", origin, "minecraft:overworld"), artifacts);
        helper.onEachTick(host::tick);
        var editor = host.createNewEditorWorld(id, UUID.randomUUID(), 5);
        completeOnTick(helper, host.prepareEditorWorld(editor), Throwable::getMessage, (ignored, failure) -> {
                if (failure != null) throw new IllegalStateException("Editor preparation failed", failure);
                PositionRegion spawn = host.finishNewEditorWorld(editor);
                BlockPos marker = BlockPos.containing(spawn.x(), spawn.y() - 1, spawn.z());
                var anchor = marker.above();
                for (var pos : BlockPos.betweenClosed(anchor.offset(-1, -1, -1), anchor.offset(3, 2, 1)))
                    editor.level().setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
                for (int y = 0; y <= 1; y++) {
                    editor.level().setBlockAndUpdate(anchor.above(y), Blocks.AIR.defaultBlockState());
                    editor.level().setBlockAndUpdate(anchor.east(2).above(y), Blocks.AIR.defaultBlockState());
                    editor.level().setBlockAndUpdate(anchor.east().above(y), net.methanium.veiled.block.VeiledBlocks.ROOM_BORDER.defaultBlockState());
                }
                editor.level().setBlock(marker, Blocks.GOLD_BLOCK.defaultBlockState(), 2);
                BlockPos border = marker.above().east();
                MapDefinition map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id,
                    new CircularPlayArea(spawn.x(), spawn.z(), 5), spawn,
                    List.of(new PlayerSlot(spawn, spawn)), List.of(spawn),
                    net.methanium.veiled.config.model.GameConfigs.standard(), 1);
                host.compileEditorAcoustics(editor, map,
                    net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey.editor(editor.runtimeId(), 0, 0))
                    .thenCompose(topology -> {
                        artifacts.save(map.worldTemplateId(), map.revision(), topology.topology());
                        host.publishEditorWorld(editor, map);
                        host.release(editor);
                        return host.createMatchWorldAsync(map, MatchId.create());
                    }).thenCompose(host::prepareMatchWorld).whenComplete((ignoredMatch, matchFailure) -> helper.runAfterDelay(1, () -> {
                    try {
                        if (matchFailure != null) throw new IllegalStateException("Match preparation failed", matchFailure);
                        var match = ignoredMatch.world();
                        if (!match.level().getBlockState(marker).is(Blocks.GOLD_BLOCK))
                            throw new AssertionError("Match did not restore the editor block");
                        if (!match.level().getBlockState(border).isAir()
                                || ignoredMatch.acoustics().topology().typeAt(border) != net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType.ROOM_BORDER)
                            throw new AssertionError("Match marker was not removed after topology compilation");
                        if (host.diagnostics().preparationLeases() != 1)
                            throw new AssertionError("Expected one preparation lease");
                        host.releasePreparation(match);
                        host.releasePreparation(match);
                        if (host.diagnostics().preparationLeases() != 0)
                            throw new AssertionError("Preparation lease remained after release");
                        host.release(match);
                        if (host.diagnostics().leases() != 0 || host.diagnostics().backend().activeRuntimes() != 0)
                            throw new AssertionError("Runtime ownership remained after release");
                        host.createPreviewWorldAsync(map, UUID.randomUUID()).thenCompose(preview ->
                            host.preparePreviewWorld(preview).thenApply(ignoredPreview -> preview))
                            .whenComplete((preview, previewFailure) -> helper.runAfterDelay(1, () -> {
                                try {
                                    if (previewFailure != null) throw new IllegalStateException("Preview preparation failed", previewFailure);
                                    if (!preview.level().getBlockState(border).is(net.methanium.veiled.block.VeiledBlocks.ROOM_BORDER))
                                        throw new AssertionError("Match preparation modified the saved template marker");
                                    host.release(preview);
                                    host.shutdown();
                                    helper.succeed();
                                } catch (Throwable error) { helper.fail(error.getMessage()); }
                            }));
                    } catch (Throwable error) {
                        helper.fail(error.getMessage());
                    }
                }));
        });
    }

    @GameTest(maxTicks = 50000)
    public void postCloneAcquisitionFailureRollsBackCloneAndLease(GameTestHelper helper) {
        var fixture = runtimeFixture(helper, "rollback-");
        var id = fixture.id();
        var server = helper.getLevel().getServer();
        var root = fixture.root();
        var delegate = fixture.backend();
        var rollbacks = new java.util.HashSet<String>();
        var backend = new DynamicDimensionBackend() {
            @Override public ServerLevel cloneWorld(WorldSource source, String targetId) {
                return delegate.cloneWorld(source, targetId);
            }
            @Override public java.util.concurrent.CompletableFuture<ServerLevel> cloneWorldAsync(
                    WorldSource source, String targetId) {
                return delegate.cloneWorldAsync(source, targetId);
            }
            @Override public boolean ownsRuntime(String runtimeId, ServerLevel level) {
                return delegate.ownsRuntime(runtimeId, level);
            }
            @Override public void saveWorld(String runtimeId) { delegate.saveWorld(runtimeId); }
            @Override public void deleteWorld(String runtimeId) { delegate.deleteWorld(runtimeId); }
            @Override public void tick() { delegate.tick(); }
            @Override public void rollbackClone(String runtimeId, ServerLevel level) {
                rollbacks.add(runtimeId);
                delegate.rollbackClone(runtimeId, level);
            }
            @Override public void publishTemplateRevision(String templateId, long revision, String sourceRuntimeId) {
                delegate.publishTemplateRevision(templateId, revision, sourceRuntimeId);
            }
            @Override public void deleteTemplateRevision(String templateId, long revision) {
                delegate.deleteTemplateRevision(templateId, revision);
            }
            @Override public java.util.Set<Long> templateRevisions(String templateId) {
                return delegate.templateRevisions(templateId);
            }
            @Override public WorldState templateState(String templateId, long revision) {
                return delegate.templateState(templateId, revision);
            }
            @Override public void shutdown() { delegate.shutdown(); }
        };
        var origin = new PositionRegion(0.5, 80, 0.5, 0, 0, 1);
        var host = new MinecraftWorldHost(server, backend,
            new VeiledWorldConfig("minecraft:overworld", origin, "minecraft:overworld"));
        ServerLevel source = backend.cloneWorld(new WorldSource.Generated("minecraft:overworld"), id + "-source");
        String templateId = "rollback-template-" + UUID.randomUUID();
        completeOnTick(helper,
            source.getChunkSource().addTicketAndLoadWithRadius(TicketType.PLAYER_LOADING, new ChunkPos(0, 0), 1),
            Throwable::toString, (loaded, loadFailure) -> {
                    if (loadFailure != null) throw new IllegalStateException("Source chunk failed to load", loadFailure);
                    backend.publishTemplateRevision(templateId, 1, id + "-source");
                    backend.deleteWorld(id + "-source");
                    attemptBrokenAcquisition(helper, server, host, backend, rollbacks, root, id, templateId);
            });
    }

    private static void attemptBrokenAcquisition(GameTestHelper helper, net.minecraft.server.MinecraftServer server,
            MinecraftWorldHost host, DynamicDimensionBackend backend, java.util.Set<String> rollbacks,
            Path root, String id, String templateId) {
        // A null vertical bounds makes the post-clone lease installation fail inside the host.
        MapDefinition broken = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, templateId,
            new CircularPlayArea(0, 0, 5), null, new PositionRegion(0.5, 80, 0.5, 0, 0, 1), List.of(), List.of(),
            net.methanium.veiled.config.model.GameConfigs.standard(), 1, new PositionRegion(0.5, 80, 0.5, 0, 0, 1));
        int leasesBefore = host.diagnostics().leases();
        host.createPreviewWorldAsync(broken, UUID.randomUUID()).whenComplete((runtime, failure) ->
            helper.runAfterDelay(1, () -> {
                try {
                    if (failure == null) throw new AssertionError("Expected acquisition to fail after cloning");
                    if (rollbacks.isEmpty()) throw new AssertionError("Clone was not rolled back");
                    String runtimeId = rollbacks.iterator().next();
                    if (host.diagnostics().leases() != leasesBefore) throw new AssertionError(
                        "Lease remained after post-clone failure");
                    helper.startSequence().thenWaitUntil(() -> {
                        backend.tick();
                        for (var key : server.levelKeys()) {
                            if (key.identifier().getPath().contains(runtimeId)) helper.fail("Runtime dimension still attached");
                        }
                        if (Files.exists(root.resolve("runtime").resolve(runtimeId))) helper.fail("Runtime storage still present");
                    }).thenExecute(() -> {
                        host.shutdown();
                        backend.deleteTemplateRevision(templateId, 1);
                    }).thenSucceed();
                } catch (Throwable error) {
                    try { host.shutdown(); } catch (Throwable cleanup) { error.addSuppressed(cleanup); }
                    helper.fail(error.getMessage());
                }
            }));
    }

    @GameTest(maxTicks = 100)
    public void stalePlayerDataCanBeReadAfterRepair(GameTestHelper helper) throws Exception {
        var server = helper.getLevel().getServer();
        UUID id = UUID.randomUUID();
        var identity = new net.minecraft.server.players.NameAndId(id, "VeiledRecoveryProbe");
        var storage = ((net.methanium.veiled.mixin.persistence.PlayerListDataAccess) server.getPlayerList())
            .veiled$playerDataStorage();
        Path playerDirectory = ((net.methanium.veiled.mixin.persistence.PlayerDataStorageAccess) storage)
            .veiled$playerDirectory().toPath();
        Files.createDirectories(playerDirectory);
        Path playerFile = playerDirectory.resolve(id + ".dat");

        CompoundTag stale = new CompoundTag();
        stale.putString("Dimension", "veiled:runtime/stale_login");
        stale.put("Pos", StringTag.valueOf("malformed"));
        stale.putString("VeiledSentinel", "preserve-me");
        NbtIo.writeCompressed(stale, playerFile);

        PlayerPersistenceAnchor anchor = new PlayerPersistenceAnchor(net.minecraft.world.level.Level.OVERWORLD,
            new PositionRegion(0.5, 80, 0.5, 0, 0, 1));
        int repaired = PlayerDataSafety.repairDirectory(playerDirectory, anchor);
        if (repaired != 1) throw new AssertionError("Expected one repaired player file, got " + repaired);

        var storageAccess = ((net.methanium.veiled.mixin.persistence.MinecraftServerWorldAccess) server).veiled$storageAccess();
        var freshStorage = new net.minecraft.world.level.storage.PlayerDataStorage(storageAccess, server.getFixerUpper());
        CompoundTag loaded = freshStorage.load(identity)
            .orElseThrow(() -> new AssertionError("Vanilla could not load repaired player data"));
        var savedPosition = loaded.read(ServerPlayer.SavedPosition.MAP_CODEC)
            .orElseThrow(() -> new AssertionError("Vanilla could not decode repaired SavedPosition"));
        if (!savedPosition.dimension().orElseThrow().equals(net.minecraft.world.level.Level.OVERWORLD))
            throw new AssertionError("Repaired player still points at stale runtime dimension");
        if (!"preserve-me".equals(loaded.getString("VeiledSentinel").orElse(null)))
            throw new AssertionError("Repair lost unrelated player NBT");

        Files.deleteIfExists(playerFile);
        Files.deleteIfExists(playerDirectory.resolve(id + ".dat.pre-veiled-repair"));
        helper.succeed();
    }

    @GameTest(maxTicks = 100)
    public void runtimeReleaseRetriesAfterUnregisterFailure(GameTestHelper helper) {
        assertReleaseRetry(helper, FailureStage.UNREGISTER);
    }

    @GameTest(maxTicks = 100)
    public void runtimeReleaseRetriesAfterCloseFailure(GameTestHelper helper) {
        assertReleaseRetry(helper, FailureStage.CLOSE);
    }

    private static void assertReleaseRetry(GameTestHelper helper, FailureStage stage) {
        String id = "retry-" + stage.name().toLowerCase() + "-" + UUID.randomUUID();
        var server = helper.getLevel().getServer();
        Path root = RuntimeBackendGameTestFixture.root(id);
        var backend = new MinecraftDynamicDimensionBackend(server,
            new FailOnceLifecycle(new MinecraftServerLevelLifecycle(server), stage),
            new WorldTemplateStore(root.resolve("templates")), root.resolve("runtime"));
        ServerLevel runtime = backend.cloneWorld(new WorldSource.Generated("minecraft:overworld"), id);
        try {
            try {
                backend.deleteWorld(id);
                throw new AssertionError("Expected first release to fail at " + stage);
            } catch (IllegalStateException expected) {
                if (!expected.getMessage().contains("synthetic")) throw expected;
            }
            boolean attached = server.getLevel(runtime.dimension()) == runtime;
            if (attached != (stage == FailureStage.UNREGISTER)) {
                throw new AssertionError("Unexpected registration state after " + stage + " failure");
            }
            backend.deleteWorld(id);
            if (server.getLevel(runtime.dimension()) != null) {
                throw new AssertionError("Runtime remained attached after release retry");
            }
            if (Files.exists(root.resolve("runtime").resolve(id))) {
                throw new AssertionError("Runtime storage remained after release retry");
            }
            helper.succeed();
        } catch (Throwable failure) {
            try { backend.deleteWorld(id); }
            catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }
    private static <T> void completeOnTick(GameTestHelper helper, java.util.concurrent.CompletableFuture<T> future,
            java.util.function.Function<Throwable, String> message, java.util.function.BiConsumer<T, Throwable> completion) {
        future.whenComplete((value, failure) -> helper.runAfterDelay(1, () -> {
            try { completion.accept(value, failure); }
            catch (Throwable error) { helper.fail(message.apply(error)); }
        }));
    }

    private record RuntimeFixture(String id, Path root, MinecraftDynamicDimensionBackend backend) {}

    private static RuntimeFixture runtimeFixture(GameTestHelper helper, String prefix) {
        String id = prefix + UUID.randomUUID();
        var server = helper.getLevel().getServer();
        Path root = RuntimeBackendGameTestFixture.root(id);
        var backend = RuntimeBackendGameTestFixture.backend(server, root);
        return new RuntimeFixture(id, root, backend);
    }

}
