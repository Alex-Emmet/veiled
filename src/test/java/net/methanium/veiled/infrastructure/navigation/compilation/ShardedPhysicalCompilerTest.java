package net.methanium.veiled.infrastructure.navigation.compilation;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticClassifierTest;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedValidator;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeKind;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler.PartitionWindow;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShardedPhysicalCompilerTest {
    @TempDir Path root;

    @BeforeAll static void bootstrap() { AcousticClassifierTest.loadActualClassificationTags(); }

    @Test void detachedWindowsOverlapOnWorkersAndMatchSerialBytes() throws Exception {
        var geometry = geometry();
        var expectedPath = root.resolve("serial.bin");
        int format = PagedNavigationFile.ALL_APPROACHES_FORMAT;
        String expected = ShardedPhysicalCompiler.compile(geometry, expectedPath, null, format, () -> {});
        var entered = new CountDownLatch(2);
        var proceed = new CountDownLatch(1);
        var firstCheckpoint = ThreadLocal.withInitial(() -> true);
        Runnable checkpoint = () -> {
            if (Thread.currentThread().getName().startsWith("physical-cpu") && firstCheckpoint.get()) {
                firstCheckpoint.set(false);
                entered.countDown();
                await(proceed);
            }
        };
        try (var cpu = Executors.newFixedThreadPool(2, task -> new Thread(task, "physical-cpu"));
                var io = Executors.newSingleThreadExecutor()) {
            var partitions = new PartitionWindow(cpu, io, 2, 1);
            var target = root.resolve("parallel.bin");
            var compilation = ShardedPhysicalCompiler.compileAsync(geometry, target, null, format,
                cpu, io, checkpoint, null, partitions, null);
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS), "Both detached traversals must enter before either is released");
                assertFalse(compilation.isDone());
                assertEquals(2, arcSpools());
                var next = partitions.reserve();
                assertFalse(next.isDone(), "Another resident batch must wait for the current batch and its spools");
                proceed.countDown();
                assertEquals(expected, compilation.get(30, TimeUnit.SECONDS));
                try (var ignored = next.get(5, TimeUnit.SECONDS)) { assertEquals(0, arcSpools()); }
                assertArrayEquals(Files.readAllBytes(expectedPath), Files.readAllBytes(target));
                try (var file = ShardedNavigationFile.open(target, expected, () -> {})) {
                    file.validatePageStructure(true, () -> {});
                    compareIndexedSeedsWithFullScan(file, new Vec3(16, 1, .2));
                }
            } finally { proceed.countDown(); }
        }
    }

    private static void compareIndexedSeedsWithFullScan(ShardedNavigationFile file, Vec3 origin) throws IOException {
        var expected = new HashSet<ShardedNavigationPage.Seed>();
        for (var coordinate : NavigationSeedValidator.candidatePages(origin)) {
            for (long shard = 0; file.read(ShardedNavigationPage.Key.nodes(coordinate, shard), () -> {})
                    instanceof ShardedNavigationPage.Nodes nodes; shard++) {
                for (var node : nodes.entries()) {
                    var point = node.geometry();
                    if (point.kind() == NavigationNodeKind.GROUND && withinSeedBounds(origin, point.position())) {
                        expected.add(new ShardedNavigationPage.Seed(new NavigationNodeRef(coordinate, shard, point.id()), point.position()));
                    }
                }
            }
        }
        var actual = new HashSet<ShardedNavigationPage.Seed>();
        for (var key : NavigationSeedValidator.candidateSeedPages(origin, false)) {
            for (long first = 0; file.read(ShardedNavigationPage.Key.seeds(key.coordinate(), key.localNode(), first), () -> {})
                    instanceof ShardedNavigationPage.Seeds seeds; first += ShardedNavigationPage.ADJACENCY_PER_PAGE) {
                for (var seed : seeds.entries()) if (withinSeedBounds(origin, seed.position())) assertTrue(actual.add(seed));
            }
        }
        assertFalse(expected.isEmpty());
        assertEquals(expected, actual);
    }

    private static boolean withinSeedBounds(Vec3 origin, Vec3 candidate) {
        return origin.distanceToSqr(candidate) <= NavigationSeedValidator.RADIUS * NavigationSeedValidator.RADIUS
            && Math.abs(origin.y - candidate.y) <= NavigationSeedValidator.VERTICAL;
    }

    @Test void reversedCpuCompletionStillUsesCanonicalPageOrder() throws Exception {
        var geometry = geometry();
        var expected = root.resolve("ordered.bin");
        ShardedPhysicalCompiler.compile(geometry, expected, () -> {});
        var cpu = new ArrayDeque<Runnable>();
        var io = new ArrayDeque<Runnable>();
        var partitions = new PartitionWindow(cpu::addLast, io::addLast, 2, 1);
        var target = root.resolve("reversed.bin");
        var compilation = ShardedPhysicalCompiler.compileAsync(geometry, target, null,
            cpu::addLast, io::addLast, () -> {}, null, partitions);
        io.removeFirst().run();
        assertEquals(2, cpu.size());
        while (!compilation.isDone()) {
            assertTrue(cpu.size() <= 2, "The compilation exceeded its reserved resident window count");
            assertFalse(io.isEmpty() && cpu.isEmpty(), "The compilation lost its continuation");
            if (!io.isEmpty()) io.removeFirst().run();
            else cpu.removeLast().run();
        }
        compilation.join();
        assertArrayEquals(Files.readAllBytes(expected), Files.readAllBytes(target));
        assertEquals(0, arcSpools());
    }

    @Test void oneWorkerWaitsForTheSharedReservationWithoutBlockingAnExecutor() throws Exception {
        var cpu = new ArrayDeque<Runnable>();
        var io = new ArrayDeque<Runnable>();
        var partitions = new PartitionWindow(cpu::addLast, io::addLast, 1, 1);
        var acousticClassification = partitions.reserve().join();
        var compilation = ShardedPhysicalCompiler.compileAsync(geometry(), root.resolve("one-worker.bin"), null,
            cpu::addLast, io::addLast, () -> {}, null, partitions);
        assertFalse(compilation.isDone());
        assertTrue(cpu.isEmpty() && io.isEmpty(), "Waiting for admission must not occupy either executor");
        acousticClassification.close();
        while (!compilation.isDone()) {
            assertTrue(cpu.size() <= 1);
            assertFalse(io.isEmpty() && cpu.isEmpty(), "The single-worker compilation lost its continuation");
            (io.isEmpty() ? cpu : io).removeFirst().run();
        }
        compilation.join();
        try (var ignored = partitions.reserve().join()) { assertEquals(0, arcSpools()); }
    }

    @Test void cancellationKeepsSpoolsAndAdmissionUntilEveryChildReturns() throws Exception {
        failedSiblingWaitsForRunningChild(false);
    }

    @Test void rejectionKeepsSpoolsAndAdmissionUntilEveryAdmittedChildReturns() throws Exception {
        failedSiblingWaitsForRunningChild(true);
    }

    @Test void admissionErrorKeepsSpoolsAndAdmissionUntilEveryAdmittedChildReturns() throws Exception {
        failedSiblingWaitsForRunningChild(true, true);
    }

    private void failedSiblingWaitsForRunningChild(boolean reject) throws Exception {
        failedSiblingWaitsForRunningChild(reject, false);
    }

    private void failedSiblingWaitsForRunningChild(boolean reject, boolean admissionError) throws Exception {
        var entered = new CountDownLatch(1);
        var proceed = new CountDownLatch(1);
        var cancelled = new AtomicBoolean();
        var submissions = new AtomicInteger();
        var pending = new ArrayDeque<Runnable>();
        var firstCheckpoint = new AtomicBoolean(true);
        Runnable checkpoint = () -> {
            if (Thread.currentThread().getName().equals("blocked-physical-cpu") && firstCheckpoint.getAndSet(false)) {
                entered.countDown();
                await(proceed);
            }
            if (cancelled.get()) throw new CancellationException("cancelled while a sibling was running");
        };
        try (var running = Executors.newSingleThreadExecutor(task -> new Thread(task, "blocked-physical-cpu"))) {
            Executor cpu = task -> {
                if (submissions.getAndIncrement() == 0) running.execute(task);
                else if (reject) {
                    if (admissionError) throw new AssertionError("second window admission failed");
                    throw new RejectedExecutionException("second window rejected");
                }
                else pending.addLast(task);
            };
            Executor io = Runnable::run;
            var partitions = new PartitionWindow(cpu, io, 2, 1);
            var compilation = ShardedPhysicalCompiler.compileAsync(geometry(), root.resolve("failed.bin"), null,
                cpu, io, checkpoint, null, partitions);
            var sourceReleased = new AtomicBoolean();
            compilation.whenComplete((ignored, failure) -> sourceReleased.set(true));
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                if (!reject) {
                    cancelled.set(true);
                    pending.removeFirst().run();
                }
                var next = partitions.reserve();
                assertFalse(compilation.isDone());
                assertFalse(sourceReleased.get(), "The caller must retain captured inputs while an admitted child is running");
                assertFalse(next.isDone());
                assertEquals(2, arcSpools());
                proceed.countDown();
                var failure = assertThrows(Exception.class, () -> compilation.get(30, TimeUnit.SECONDS));
                var cause = failure.getCause() == null ? failure : failure.getCause();
                while (cause instanceof CompletionException) cause = cause.getCause();
                if (admissionError) assertInstanceOf(AssertionError.class, cause);
                else if (reject) assertInstanceOf(RejectedExecutionException.class, cause);
                else assertInstanceOf(CancellationException.class, cause);
                try (var ignored = next.get(5, TimeUnit.SECONDS)) { assertEquals(0, arcSpools()); }
            } finally { proceed.countDown(); }
        }
    }

    private long arcSpools() throws IOException {
        try (var files = Files.list(root)) {
            return files.filter(path -> path.getFileName().toString().startsWith("navigation-arcs-")).count();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) throw new AssertionError("Timed out waiting to release the compiler fixture");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while waiting to release the physical compiler", interrupted);
        }
    }

    private static CapturedMapGeometry geometry() {
        var palette = new PalettedContainer<>(Blocks.AIR.defaultBlockState(),
            Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) palette.set(x, 0, z, Blocks.STONE.defaultBlockState());
        var snapshot = new AcousticSectionSnapshot(palette);
        var sections = new HashMap<Long, AcousticSectionSnapshot>();
        for (int x = 0; x <= 1; x++) for (int z = -1; z <= 0; z++)
            sections.put(SectionPos.asLong(x, 0, z), snapshot);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "parallel", "Parallel", "parallel",
            new CircularPlayArea(15.5, 5, 6), new VerticalPlayBounds(0, 3), null, List.of(), List.of(),
            GameConfigs.standard(), 1, null);
        return new CapturedMapGeometry(map, sections);
    }
}
