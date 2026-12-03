package net.methanium.veiled.infrastructure.world.runtime;

import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.preparation.MinecraftWorldHost;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.minecraft.gametest.framework.GameTestHelper;

public final class RuntimeSnapshotCancellationGameTests {
    @GameTest(maxTicks = 50000) public void cancelledCloneKeepsSourcePinnedUntilWorkerExit(GameTestHelper helper) {
        checkClone(helper, false);
    }

    @GameTest(maxTicks = 50000) public void terminatedCloneKeepsSourcePinnedUntilWorkerExit(GameTestHelper helper) {
        checkClone(helper, true);
    }

    @GameTest(maxTicks = 50000) public void cancelledPublicationKeepsSourcePinnedUntilWorkerExit(GameTestHelper helper) {
        checkPublication(helper, false);
    }

    @GameTest(maxTicks = 50000) public void terminatedPublicationKeepsSourcePinnedUntilWorkerExit(GameTestHelper helper) {
        checkPublication(helper, true);
    }

    @GameTest(maxTicks = 50000)
    public void nativePublicationCancellationDiscardsStagingAfterCopyReturns(GameTestHelper helper) {
        var fixture = snapshotFixture(helper, "editor-snapshot-cancel-");
        var backend = fixture.backend();
        var root = FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/gametest/" + fixture.id());
        var artifacts = new net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore(root.resolve("acoustics"));
        var config = new net.methanium.veiled.infrastructure.world.VeiledWorldConfig("minecraft:overworld",
            new net.methanium.veiled.map.model.position.PositionRegion(.5, 80, .5, 0, 0, 1), "minecraft:overworld");
        var host = new MinecraftWorldHost(fixture.server(), backend, config, artifacts);
        try {
            var runtime = host.createNewEditorWorldAsync("cancelled_capture", UUID.randomUUID(), 5);
            fixture.await(host, runtime::isDone);
            var editor = runtime.join();
            fixture.gate().armed.set(true);
            var cancellation = new IoCancellation();
            var capture = host.captureEditorWorld(editor, editor.definition(),
                net.methanium.veiled.map.publication.PublicationProgress.NONE, cancellation);
            fixture.await(host, () -> capture.isDone() || fixture.gate().started.getCount() == 0);
            cancellation.request();
            helper.assertFalse(capture.isDone(), "Editor snapshot settled before the worker was released");
            helper.assertTrue(backend.diagnostics().sourceSnapshots() == 1, "Cancellation released the editor source before worker return");
            fixture.gate().release.countDown();
            var staging = artifacts.worldRoot().resolve("publication-staging");
            fixture.await(host, capture::isDone);
            helper.assertTrue(capture.isCompletedExceptionally(), "Cancelled snapshot produced an editor world");
            helper.assertTrue(backend.diagnostics().sourceSnapshots() == 0, "Cancelled snapshot retained the editor source");
            try (var entries = java.nio.file.Files.list(staging)) {
                helper.assertTrue(entries.findAny().isEmpty(), "Cancelled snapshot settled with a staged editor world");
            } catch (java.io.IOException failure) {
                throw new java.io.UncheckedIOException(failure);
            }
            host.release(editor);
        } finally {
            fixture.gate().release.countDown();
            host.shutdown();
        }
        helper.succeed();
    }

    @GameTest(maxTicks = 50000)
    public void cancellationBeforeFlushReleasesSourceWithoutCopying(GameTestHelper helper) {
        var fixture = snapshotFixture(helper, "snapshot-cancel-flush-");
        var backend = fixture.backend();
        var level = backend.cloneWorld(new WorldSource.Generated("minecraft:overworld"), fixture.id());
        boolean noSave = level.noSave();
        try {
            var cancellation = new IoCancellation();
            var staging = new WorldTemplateStore(FabricLoader.getInstance().getGameDir()
                .resolve("veiled-worlds/gametest/" + fixture.id() + "/staging"));
            var pending = backend.stageTemplateRevisionAsync(fixture.id(), 1, fixture.id(), staging,
                net.methanium.veiled.map.publication.PublicationProgress.NONE, cancellation);
            helper.assertTrue(backend.diagnostics().sourceSnapshots() == 1 && !pending.isDone(),
                "Flush preparation must own the source before the copy is submitted");
            cancellation.request();
            fixture.server().managedBlock(() -> {
                backend.tick();
                return pending.isDone();
            });
            helper.assertTrue(pending.isCompletedExceptionally(), "Cancelled flush returned a template");
            helper.assertTrue(backend.diagnostics().sourceSnapshots() == 0, "Cancelled flush retained its source");
            helper.assertTrue(level.noSave() == noSave, "Cancellation did not restore the source saving policy");
            helper.assertFalse(staging.exists(fixture.id(), 1), "Cancelled preparation copied a template");
        } finally {
            backend.deleteWorld(fixture.id());
            backend.shutdown();
        }
        helper.succeed();
    }

    @GameTest(maxTicks = 50000) public void offThreadCancellationDuringAttachRetriesRelease(GameTestHelper helper) {
        checkAttachCancellation(helper, false);
    }

    @GameTest(maxTicks = 50000) public void delayedCancelledCleanupDoesNotReleaseReplacement(GameTestHelper helper) {
        checkAttachCancellation(helper, true);
    }

    private static void checkAttachCancellation(GameTestHelper helper, boolean replace) {
        var server = helper.getLevel().getServer();
        String id = "snapshot-attach-" + UUID.randomUUID();
        Path root = FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/gametest/" + id);
        var delegate = new MinecraftServerLevelLifecycle(server);
        var result = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.CompletableFuture<net.minecraft.server.level.ServerLevel>>();
        var failOnce = new AtomicBoolean(true);
        var cancelOnAttach = new AtomicBoolean(true);
        var lifecycle = new ServerLevelLifecycle() {
            @Override public net.minecraft.server.level.ServerLevel attach(
                    net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess storage,
                    net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> key,
                    net.minecraft.world.level.dimension.LevelStem stem) {
                var level = delegate.attach(storage, key, stem);
                if (cancelOnAttach.getAndSet(false)) {
                    var thread = new Thread(() -> result.get().cancel(false));
                    thread.start();
                    try { thread.join(); }
                    catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IllegalStateException(failure); }
                }
                return level;
            }
            @Override public void notifyLoaded(net.minecraft.server.level.ServerLevel level) { delegate.notifyLoaded(level); }
            @Override public void unregister(net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> key,
                    net.minecraft.server.level.ServerLevel level) {
                if (failOnce.getAndSet(false)) throw new IllegalStateException("synthetic unregister failure");
                delegate.unregister(key, level);
            }
            @Override public void close(net.minecraft.server.level.ServerLevel level) { delegate.close(level); }
        };
        var backend = new MinecraftDynamicDimensionBackend(server, lifecycle,
            new WorldTemplateStore(root.resolve("templates")), root.resolve("runtime"));
        try {
            var clone = backend.cloneWorldOwned(new WorldSource.Generated("minecraft:overworld"), id, ignored -> {});
            result.set(clone.result());
            server.managedBlock(clone.quiesced()::isDone);
            clone.quiesced().join();
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
            server.managedBlock(() -> {
                if (failOnce.get()) backend.tick();
                return !failOnce.get() || System.nanoTime() >= deadline;
            });
            if (failOnce.get()) throw new AssertionError("Cancelled runtime cleanup was not attempted");
            if (!result.get().isCancelled() || backend.diagnostics().activeRuntimes() != 1)
                throw new AssertionError("Failed cleanup did not retain the cancelled runtime for retry");
            if (clone.settled().isDone()) throw new AssertionError("Clone settled before attached runtime cleanup");
            if (replace) {
                backend.deleteWorld(id);
                var replacement = backend.cloneWorld(new WorldSource.Generated("minecraft:overworld"), id);
                backend.tick();
                if (server.getLevel(replacement.dimension()) != replacement)
                    throw new AssertionError("Delayed cleanup released a replacement runtime");
                backend.deleteWorld(id);
            } else {
                server.managedBlock(() -> {
                    backend.tick();
                    return backend.diagnostics().activeRuntimes() == 0 || System.nanoTime() >= deadline;
                });
                if (backend.diagnostics().activeRuntimes() != 0)
                    throw new AssertionError("Retry left the cancelled attached runtime behind");
            }
            clone.settled().join();
        } finally {
            backend.tick();
            backend.shutdown();
        }
        helper.succeed();
    }

    private static void checkClone(GameTestHelper helper, boolean terminate) {
        var fixture = snapshotFixture(helper, "snapshot-clone-");
        var server = fixture.server();
        var gate = fixture.gate();
        var io = fixture.io();
        String id = fixture.id();
        var backend = fixture.backend();
        server.managedBlock(() -> backend.diagnostics().recoveryState().equals("READY"));
        try {
            gate.armed.set(true);
            var clone = backend.cloneWorldOwned(new WorldSource.ExistingLevel(helper.getLevel().dimension().identifier().toString()),
                id, ignored -> {});
            server.managedBlock(() -> gate.started.getCount() == 0);
            if (backend.diagnostics().sourceSnapshots() != 1) throw new AssertionError("Clone did not pin its source");
            if (terminate) io.terminate(); else clone.result().cancel(false);
            if (backend.diagnostics().sourceSnapshots() != 1 || backend.diagnostics().preparingRuntimes() != 1)
                throw new AssertionError("Clone released its source before the worker exited");
            if (clone.quiesced().isDone() || clone.settled().isDone())
                throw new AssertionError("Clone reported cleanup while the worker still owned its source");
            gate.release.countDown();
            server.managedBlock(() -> {
                backend.tick();
                return clone.settled().isDone();
            });
            clone.settled().join();
            if (backend.diagnostics().sourceSnapshots() != 0 || backend.diagnostics().preparingRuntimes() != 0)
                throw new AssertionError("Clone settled with retained source work");
            if (backend.diagnostics().activeRuntimes() != 0) throw new AssertionError("Cancelled clone attached a runtime");
        } finally {
            gate.release.countDown();
            backend.shutdown();
        }
        helper.succeed();
    }

    private static void checkPublication(GameTestHelper helper, boolean terminate) {
        var fixture = snapshotFixture(helper, "snapshot-publish-");
        var server = fixture.server();
        var gate = fixture.gate();
        var io = fixture.io();
        String id = fixture.id();
        var backend = fixture.backend();
        backend.cloneWorld(new WorldSource.Generated("minecraft:overworld"), id);
        try {
            gate.armed.set(true);
            var publication = backend.publishTemplateRevisionAsync(id, 1, id);
            server.managedBlock(() -> {
                backend.tick();
                return publication.isDone() || gate.started.getCount() == 0;
            });
            if (publication.isDone()) publication.join();
            if (backend.diagnostics().sourceSnapshots() != 1) throw new AssertionError("Publication did not pin its source");
            if (terminate) io.terminate(); else publication.cancel(false);
            if (backend.diagnostics().sourceSnapshots() != 1) throw new AssertionError("Publication released its source before the worker exited");
            gate.release.countDown();
            server.managedBlock(() -> backend.diagnostics().sourceSnapshots() == 0);
        } finally {
            gate.release.countDown();
            backend.deleteWorld(id);
            backend.shutdown();
        }
        helper.succeed();
    }

    private record SnapshotFixture(net.minecraft.server.MinecraftServer server, Gate gate, WorldIoExecutor io,
            String id, MinecraftDynamicDimensionBackend backend) {
        void await(MinecraftWorldHost host, BooleanSupplier done) {
            server.managedBlock(() -> {
                backend.tick();
                host.tick();
                return done.getAsBoolean();
            });
        }
    }

    private static SnapshotFixture snapshotFixture(GameTestHelper helper, String prefix) {
        var server = helper.getLevel().getServer();
        var gate = new Gate();
        var io = new WorldIoExecutor(gate);
        String id = prefix + UUID.randomUUID();
        return new SnapshotFixture(server, gate, io, id, backend(helper, io, id));
    }

    private static MinecraftDynamicDimensionBackend backend(GameTestHelper helper, WorldIoExecutor io, String id) {
        Path root = FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/gametest/" + id);
        var server = helper.getLevel().getServer();
        return new MinecraftDynamicDimensionBackend(server, new MinecraftServerLevelLifecycle(server),
            new WorldTemplateStore(root.resolve("templates")), root.resolve("runtime"), io);
    }

    private static final class Gate extends ThreadPoolExecutor {
        private final AtomicBoolean armed = new AtomicBoolean();
        private final CountDownLatch started = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        private Gate() { super(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(64)); }

        @Override protected void beforeExecute(Thread thread, Runnable task) {
            super.beforeExecute(thread, task);
            if (!armed.compareAndSet(true, false)) return;
            started.countDown();
            boolean interrupted = false;
            while (true) {
                try { release.await(); break; }
                catch (InterruptedException ignored) { interrupted = true; }
            }
            if (interrupted) thread.interrupt();
        }
    }
}
