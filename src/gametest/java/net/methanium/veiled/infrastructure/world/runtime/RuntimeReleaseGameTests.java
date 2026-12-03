package net.methanium.veiled.infrastructure.world.runtime;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.infrastructure.lifecycle.ReleaseState;
import net.methanium.veiled.infrastructure.world.RuntimeBackendGameTestFixture;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.storage.LevelStorageSource;

public final class RuntimeReleaseGameTests {
    private enum FailureStage { UNREGISTER, CLOSE, LOAD_AND_CLOSE }

    @GameTest(maxTicks = 50000)
    public void cancelledCreationRetainsRetirementUntilRejectedStorageWorkRetries(GameTestHelper helper) {
        String id = "release-rejection-" + UUID.randomUUID();
        var server = helper.getLevel().getServer();
        var root = RuntimeBackendGameTestFixture.root(id);
        var reject = new AtomicBoolean();
        var executor = new ThreadPoolExecutor(1, 1, 0,
            TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(64), Thread.ofPlatform().daemon().factory()) {
            @Override public void execute(Runnable task) {
                if (reject.compareAndSet(true, false)) {
                    throw new RejectedExecutionException("Expected test rejection");
                }
                super.execute(task);
            }
        };
        var backend = new MinecraftDynamicDimensionBackend(server, new MinecraftServerLevelLifecycle(server),
            new WorldTemplateStore(root.resolve("templates")), root.resolve("runtime"),
            new WorldIoExecutor(), new WorldIoExecutor(executor));
        var host = RuntimeBackendGameTestFixture.host(server, backend);
        var creation = host.openNewEditorWorld(id, UUID.randomUUID(), 5, new WorldSource.Generated("minecraft:overworld"));
        server.managedBlock(() -> creation.result().isDone());
        var runtime = creation.result().join();
        var directory = root.resolve("runtime").resolve(runtime.runtimeId());
        reject.set(true);
        creation.cancel();

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        server.managedBlock(() -> {
            host.tickRetirementDuringShutdown();
            return creation.releaseStatus().stream().anyMatch(status -> status.state()
                == ReleaseState.RETRYABLE_FAILURE)
                || System.nanoTime() >= deadline;
        });
        helper.assertTrue(!reject.get() && !creation.settled().isDone() && Files.isDirectory(directory),
            "Rejected storage release must leave the creation and its retirement retained");

        server.managedBlock(() -> {
            host.tickRetirementDuringShutdown();
            return creation.settled().isDone() || System.nanoTime() >= deadline;
        });
        helper.assertTrue(creation.settlementState() == Future.State.SUCCESS
            && !Files.exists(directory) && host.diagnostics().retirements().isEmpty(),
            "Retry should settle the same runtime after physical release");
        host.shutdown();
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

    @GameTest(maxTicks = 100)
    public void failedLoadRetainsStorageUntilLevelCloses(GameTestHelper helper) {
        String id = "failed-load-" + UUID.randomUUID();
        var server = helper.getLevel().getServer();
        Path root = RuntimeBackendGameTestFixture.root(id);
        var lifecycle = new FaultLifecycle(new MinecraftServerLevelLifecycle(server), FailureStage.LOAD_AND_CLOSE);
        var backend = new MinecraftDynamicDimensionBackend(server, lifecycle,
            new WorldTemplateStore(root.resolve("templates")), root.resolve("runtime"));
        var clone = backend.cloneWorldOwned(new WorldSource.Generated("minecraft:overworld"), id, ignored -> {});
        try {
            server.managedBlock(clone.quiesced()::isDone);
            clone.quiesced().join();
            try {
                clone.result().join();
                throw new AssertionError("Expected load notification to fail");
            } catch (CompletionException failure) {
                if (!"synthetic load failure".equals(failure.getCause().getMessage())) throw failure;
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            server.managedBlock(() -> {
                if (!lifecycle.failed) backend.tick();
                return lifecycle.failed || System.nanoTime() >= deadline;
            });

            Path directory = root.resolve("runtime").resolve(id);
            helper.assertTrue(lifecycle.failed && Files.isDirectory(directory) && !clone.settled().isDone(),
                "Failed level close must retain clone storage and settlement");
            backend.shutdown();
            helper.assertTrue(clone.settled().isDone() && !Files.exists(directory),
                "Successful close must settle and remove clone storage");
            clone.settled().join();
            helper.succeed();
        } finally {
            backend.shutdown();
        }
    }

    private static void assertReleaseRetry(GameTestHelper helper, FailureStage stage) {
        String id = "retry-" + stage.name().toLowerCase() + "-" + UUID.randomUUID();
        var server = helper.getLevel().getServer();
        Path root = RuntimeBackendGameTestFixture.root(id);
        var backend = new MinecraftDynamicDimensionBackend(server,
            new FaultLifecycle(new MinecraftServerLevelLifecycle(server), stage),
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

    private static final class FaultLifecycle implements ServerLevelLifecycle {
        private final ServerLevelLifecycle delegate;
        private final FailureStage stage;
        private int closeFailuresLeft;
        private boolean failed;

        private FaultLifecycle(ServerLevelLifecycle delegate, FailureStage stage) {
            this.delegate = delegate;
            this.stage = stage;
            closeFailuresLeft = stage == FailureStage.LOAD_AND_CLOSE ? 2 : 1;
        }

        @Override
        public ServerLevel attach(LevelStorageSource.LevelStorageAccess storage, ResourceKey<Level> key,
                LevelStem stem) {
            return delegate.attach(storage, key, stem);
        }

        @Override
        public void notifyLoaded(ServerLevel level) {
            delegate.notifyLoaded(level);
            if (stage == FailureStage.LOAD_AND_CLOSE) throw new IllegalStateException("synthetic load failure");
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
            if (stage != FailureStage.UNREGISTER && closeFailuresLeft > 0) {
                closeFailuresLeft--;
                failed = true;
                throw new IllegalStateException("synthetic close failure");
            }
            delegate.close(level);
        }
    }
}
