package net.methanium.veiled.infrastructure.world.preparation;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.NightRoomIndexBuilder;
import net.methanium.veiled.infrastructure.acoustic.geometry.PublishedAcousticGeometry;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ArtifactResidencyTest {
    @Test void activeAndTransferOwnersSurviveInvalidationAndOptionalEviction() {
        var cache = new ArtifactResidency<String, String>(10);
        var first = cache.admit("editable/map@1", "shared graph and bytes", new ArtifactResidency.Weight(2, 6));
        var transfer = first.retain();
        first.close();
        cache.invalidate("editable/map@1");
        assertNull(cache.acquire("editable/map@1"));
        assertEquals(8, cache.status().activeBytes());
        assertEquals(0, cache.status().optionalBytes());
        transfer.close(); transfer.close();
        assertEquals(0, cache.status().estimatedResidentBytes());
    }

    @Test void largeEntryEvictsSmallOptionalEntriesAndNamespacesRemainSeparate() {
        var cache = new ArtifactResidency<String, String>(10);
        cache.admit("editable/a", "a", new ArtifactResidency.Weight(0, 4)).close();
        cache.admit("package/a", "b", new ArtifactResidency.Weight(0, 4)).close();
        try (var large = cache.admit("editable/large", "large", new ArtifactResidency.Weight(0, 10))) {
            assertEquals(18, cache.status().estimatedResidentBytes());
            assertEquals(10, cache.status().activeBytes());
        }
        assertEquals(10, cache.status().optionalBytes());
        assertNull(cache.acquire("editable/a"));
        assertNull(cache.acquire("package/a"));
    }
    @Test void duplicateAndEvictionDisposeExactlyOnceAfterTheLastSend() throws Exception {
        var cache = new ArtifactResidency<String, String>(10);
        var originalDisposals = new AtomicInteger();
        var duplicateDisposals = new AtomicInteger();
        var weight = new ArtifactResidency.Weight(2, 6);
        var original = cache.admit("map@1", "original", weight, (data, retain) -> data, originalDisposals::incrementAndGet);
        try (var duplicate = cache.admit("map@1", "duplicate", weight, (data, retain) -> data, duplicateDisposals::incrementAndGet)) {
            assertEquals("original", duplicate.value());
            assertEquals(1, duplicateDisposals.get());
        }

        try (var send = original.retain()) {
            original.close();
            cache.evictOptional();
            cache.invalidate("map@1");
            assertEquals(0, originalDisposals.get());
            assertEquals("original", send.value());
        }
        cache.clear();
        assertEquals(1, originalDisposals.get());
        assertEquals(1, duplicateDisposals.get());
    }

    @Test void sharedReadDiscardsCancelledSubscribersAndSendsOutliveRuntime(@TempDir Path root) throws Exception {
        var store = new AcousticArtifactStore(root.resolve("acoustics"));
        var grid = new AcousticGrid(0, 0, 0, 0, 0, 0);
        var topology = new AcousticTopology(grid,
            NightRoomIndexBuilder.buildAll(grid, new PublishedAcousticGeometry(grid, List.of())), List.of(), List.of());
        store.save("map", 1, topology);
        store.navigationArtifacts().save("map", 1, new NavigationGraph(1, NavigationGraph.STANDARD_PLAYER,
            List.of(new NavigationNode(0, Vec3.ZERO)), List.of(List.of()), List.of()));

        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "map", "Map", "map",
            new CircularPlayArea(0, 0, 1), new PositionRegion(0, 0, 0, 0, 0, 1), List.of(), List.of(),
            GameConfigs.standard(), 1);
        var firstRuntime = new RuntimeMap(map, "first", null, WorldPurpose.MATCH);
        var secondRuntime = new RuntimeMap(map, "second", null, WorldPurpose.MATCH);
        var tasks = new ArrayDeque<Runnable>();
        var rejectOnce = new java.util.concurrent.atomic.AtomicBoolean(true);
        var submitter = new RuntimeArtifactResidency.Submitter() {
            @Override public <T> CompletableFuture<T> submit(PerformanceStage stage, Callable<T> operation) {
                if (rejectOnce.getAndSet(false)) return CompletableFuture.failedFuture(new java.util.concurrent.RejectedExecutionException());
                var future = new CompletableFuture<T>();
                tasks.add(() -> {
                    try { future.complete(operation.call()); }
                    catch (Exception failure) { future.completeExceptionally(failure); }
                });
                return future;
            }
        };
        var residency = new RuntimeArtifactResidency(0, (template, revision) -> false, store, submitter, null, Runnable::run, ignored -> null);
        var before = residency.navigationUsage();
        try {
            var first = new MatchChunkPreparation(null, null);
            var second = new MatchChunkPreparation(null, null);
            var cancelled = residency.load(firstRuntime, first);
            var surviving = residency.load(secondRuntime, second);
            assertTrue(tasks.isEmpty());
            assertFalse(surviving.isDone());
            residency.tick();
            assertEquals(1, tasks.size());
            residency.releasePreparation(first);
            assertTrue(cancelled.isCancelled());

            tasks.remove().run();
            assertNotNull(surviving.join().navigation());
            var attached = residency.retainRuntime(secondRuntime, second);
            try (var send = attached.source().retain()) {
                residency.releasePreparation(second);
                residency.releaseRuntime(secondRuntime.runtimeId());
                residency.invalidate("map", 1);
                assertEquals(before, residency.navigationUsage());
                assertEquals(send.metadata().encodedBytes(), send.read(0, attached.navigation().length()).length);
            }
            assertEquals(before, residency.navigationUsage());

            var abandoned = new MatchChunkPreparation(null, null);
            var result = residency.load(firstRuntime, abandoned);
            residency.releasePreparation(abandoned);
            tasks.remove().run();
            assertTrue(result.isCancelled());
            assertEquals(before, residency.navigationUsage());

            var failedBeforeAttach = new MatchChunkPreparation(null, null);
            var decoded = residency.load(firstRuntime, failedBeforeAttach);
            tasks.remove().run();
            assertNotNull(decoded.join().source());
            residency.releasePreparation(failedBeforeAttach);
            assertEquals(before, residency.navigationUsage());
        } finally {
            residency.clear();
        }
    }
}
