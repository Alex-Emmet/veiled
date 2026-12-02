package net.methanium.veiled.infrastructure.acoustic.compilation;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticBounds;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyCompiler;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticClassifierTest;


import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

class AcousticCompilationTest {
    @Test void incrementalAndFullCapturesProduceEquivalentTopologyAfterRoomMerge() {
        var definition = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "reuse", "Reuse", "reuse", new CircularPlayArea(0, 0, 40),
            new VerticalPlayBounds(0, 1), null, List.of(), List.of(), net.methanium.veiled.config.model.GameConfigs.standard(), 1, null);
        var grid = new AcousticGrid(-40, 40, 0, 1, -40, 40);
        var palettes = new java.util.HashMap<Long, net.minecraft.world.level.chunk.PalettedContainer<net.minecraft.world.level.block.state.BlockState>>();
        var previous = new java.util.HashMap<Long, AcousticSectionSnapshot>();
        var cursor = new AcousticSectionPlan.Cursor(AcousticBounds.from(grid), definition.playArea());
        while (!cursor.complete()) {
            var key = cursor.advance();
            if (key == null) continue;
            var palette = new net.minecraft.world.level.chunk.PalettedContainer<>(Blocks.AIR.defaultBlockState(),
                net.minecraft.world.level.chunk.Strategy.createForBlockStates(net.minecraft.world.level.block.Block.BLOCK_STATE_REGISTRY));
            if (key.x() == 0) for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++)
                palette.set(0, y, z, net.methanium.veiled.block.VeiledBlocks.ROOM_BORDER.defaultBlockState());
            long packed = net.minecraft.core.SectionPos.asLong(key.x(), key.y(), key.z());
            palettes.put(packed, palette); previous.put(packed, new AcousticSectionSnapshot(palette));
        }
        var store = new GeometrySnapshotStore();
        var firstCapture = store.snapshots.beginCapture(new GeometryRevision(definition.playArea(), definition.verticalBounds(), 0));
        previous.forEach(firstCapture::retain);
        firstCapture.install();
        store.dirty.markCapturedRevision();
        palettes.get(net.minecraft.core.SectionPos.asLong(0, 0, 0)).set(0, 0, 0, Blocks.AIR.defaultBlockState());
        store.dirty.blockChanged(BlockPos.ZERO);
        var reusable = store.snapshots.reusable(new GeometryRevision(definition.playArea(), definition.verticalBounds(), 1), store.dirty);
        var incremental = new java.util.HashMap<Long, AcousticSectionSnapshot>();
        var full = new java.util.HashMap<Long, AcousticSectionSnapshot>();
        var dirty = store.dirty.dirtySections();
        int reused = 0;
        for (var entry : palettes.entrySet()) {
            var captured = new AcousticSectionSnapshot(entry.getValue()); full.put(entry.getKey(), captured);
            if (!dirty.contains(entry.getKey())) { incremental.put(entry.getKey(), reusable.get(entry.getKey())); reused++; }
            else incremental.put(entry.getKey(), captured);
        }
        assertTrue(reused > 0 && reused < palettes.size());
        var complete = AcousticTopologyCompiler.compile(definition, grid, full, null);
        var changed = AcousticTopologyCompiler.compile(definition, grid, incremental, null);
        net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGeometryAssertions.assertSameCellsAndRooms(complete, changed);
        assertEquals(complete.portals(), changed.portals());
        assertEquals(complete.roomBorderPositions(), changed.roomBorderPositions());
        assertEquals(changed.nightRooms().roomAt(new BlockPos(-1, 0, 0)), changed.nightRooms().roomAt(new BlockPos(1, 0, 0)));
        assertTrue(store.snapshots.reusable(new GeometryRevision(definition.playArea(), new VerticalPlayBounds(0, 3), 1), store.dirty).isEmpty());
    }
    @Test void sharedCaptureAllowanceRotatesAndWorkerPollingCannotBeStarved() {
        var large = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "large", "Large", "large", new CircularPlayArea(0, 0, 50),
            new VerticalPlayBounds(0, 0), null, List.of(), List.of(), net.methanium.veiled.config.model.GameConfigs.standard(), 1, null);
        var first = new AcousticCompilationJob(large, pos -> Blocks.AIR.defaultBlockState(), -64, 319);
        var second = new AcousticCompilationJob(large, pos -> Blocks.AIR.defaultBlockState(), -64, 319);
        var compiler = new AcousticCompilationCoordinator(new AcousticCompilationBudget(4096, 1_000_000_000));
        compiler.submit(AcousticCompilationKey.editor("one", 0, 0), () -> first);
        compiler.submit(AcousticCompilationKey.editor("two", 0, 0), () -> second);
        compiler.tick();
        assertEquals(4096, first.progress().scannedCells());
        assertEquals(0, second.progress().scannedCells());
        compiler.tick();
        assertEquals(4096, second.progress().scannedCells());
        while (!first.future().isDone() || !second.future().isDone()) compiler.tick();
        assertEquals(0, compiler.jobCount());
    }

    @Test void exhaustedTickHeadroomPausesCaptureButDoesNotBlockAdoption() {
        var tasks = new java.util.ArrayDeque<Runnable>();
        var reads = new AtomicInteger();
        var job = new AcousticCompilationJob(map(), pos -> {
            reads.incrementAndGet();
            return Blocks.AIR.defaultBlockState();
        }, -64, 319, tasks::addLast);
        var coordinator = new AcousticCompilationCoordinator(new AcousticCompilationBudget(4096, 1_000_000_000));
        var completion = coordinator.submit(AcousticCompilationKey.editor("headroom", 0, 0), () -> job);

        coordinator.tick(AcousticScanMode.BUDGETED, 0);
        assertEquals(0, reads.get());
        coordinator.tick(AcousticScanMode.BUDGETED, 1_000_000_000);
        assertTrue(reads.get() > 0);
        tasks.removeFirst().run();
        assertFalse(completion.isDone());
        coordinator.tick(AcousticScanMode.BUDGETED, 0);
        assertTrue(completion.isDone());
    }

    @Test void rejectedWorkerCompletesCompilationExceptionally() {
        var job = new AcousticCompilationJob(map(), pos -> Blocks.AIR.defaultBlockState(), -64, 319,
            task -> { throw new java.util.concurrent.RejectedExecutionException("full"); });
        job.step(new AcousticCompilationBudget(1000, Long.MAX_VALUE));
        assertTrue(job.future().isCompletedExceptionally());
        assertEquals(AcousticCompilationJob.Phase.FAILED, job.phase());
    }
    @org.junit.jupiter.api.BeforeAll static void loadTags() { AcousticClassifierTest.loadActualClassificationTags(); }
    private static MapDefinition map() {
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "Test", "test", new CircularPlayArea(0, 0, 2),
            new VerticalPlayBounds(-1, 1), null, List.of(), List.of(), net.methanium.veiled.config.model.GameConfigs.standard(), 1, null);
    }

    private static AcousticCompilationJob airJob(AtomicInteger reads) {
        return new AcousticCompilationJob(map(), pos -> {
            reads.incrementAndGet();
            assertTrue(map().playArea().contains(pos.getX(), pos.getZ()));
            assertTrue(pos.getY() >= -1 && pos.getY() <= 1);
            return Blocks.AIR.defaultBlockState();
        }, -64, 319);
    }

    @Test void boundedScanAndRoomsRequireMultipleStepsAndOutsideCylinderStaysSolid() {
        var reads = new AtomicInteger();
        var job = airJob(reads);
        var budget = new AcousticCompilationBudget(2, 1_000_000_000);
        assertEquals(AcousticCompilationJob.Phase.SCANNING, job.phase());
        job.step(budget);
        assertFalse(job.future().isDone());
        while (job.phase() == AcousticCompilationJob.Phase.SCANNING) {
            int before = reads.get();
            job.step(budget);
            assertTrue(reads.get() - before <= 2);
        }
        assertEquals(AcousticCompilationJob.Phase.BUILDING_ROOMS, job.phase());
        assertFalse(job.future().isDone());
        while (!job.future().isDone()) job.step(budget);
        assertEquals(AcousticCompilationJob.Phase.COMPLETE, job.phase());
        var topology = job.future().join().topology();
        assertEquals(39, reads.get());
        assertEquals(AcousticCellType.AIR, topology.typeAt(BlockPos.ZERO));
        assertEquals(AcousticCellType.SOLID, topology.typeAt(new BlockPos(2, 0, 2)));
        assertEquals(AcousticCellType.SOLID, topology.typeAt(new BlockPos(0, 2, 0)));
        assertNotNull(topology.nightRooms().roomAt(BlockPos.ZERO));
    }

    @Test void bordersAndPortalDescriptorsAreRecordedDuringScanAndListsAreImmutable() {
        var border = new BlockPos(-1, 0, 0);
        var door = BlockPos.ZERO;
        var secondDoor = new BlockPos(1, 0, 0);
        var gate = new BlockPos(0, 0, 1);
        var job = new AcousticCompilationJob(map(), pos -> {
            if (pos.equals(border)) return net.methanium.veiled.block.VeiledBlocks.ROOM_BORDER.defaultBlockState();
            if (pos.equals(door) || pos.equals(secondDoor)) return Blocks.OAK_DOOR.defaultBlockState();
            if (pos.equals(door.above()) || pos.equals(secondDoor.above())) return Blocks.OAK_DOOR.defaultBlockState()
                .setValue(net.minecraft.world.level.block.DoorBlock.HALF,
                    net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER);
            if (pos.equals(gate)) return Blocks.OAK_FENCE_GATE.defaultBlockState();
            return Blocks.AIR.defaultBlockState();
        }, -64, 319);
        while (!job.future().isDone()) job.step(new AcousticCompilationBudget(5, 1_000_000_000));
        var topology = job.future().join().topology();
        assertEquals(List.of(border), topology.roomBorderPositions());
        assertSame(topology.roomBorderPositions(), topology.roomBorderPositions());
        assertEquals(4, topology.portals().size());
        assertEquals(AcousticCellType.AIR, topology.typeAt(gate));
        assertNull(topology.portalAt(gate));
        assertEquals(4, topology.portals().stream().filter(portal -> portal.kind() == PortalKind.DOOR).count());
        assertThrows(UnsupportedOperationException.class, () -> topology.roomBorderPositions().clear());
        assertThrows(UnsupportedOperationException.class, () -> topology.portals().clear());
    }

    @Test void failuresAndCancellationCompleteFuturesExceptionally() {
        var job = new AcousticCompilationJob(map(), pos -> { throw new IllegalStateException("read failed"); }, -64, 319);
        job.step(new AcousticCompilationBudget(75, 1_000_000_000));
        assertEquals(AcousticCompilationJob.Phase.FAILED, job.phase());
        assertTrue(job.future().isCompletedExceptionally());
        var reads = new AtomicInteger();
        var cancelled = airJob(reads);
        cancelled.cancel();
        cancelled.step(new AcousticCompilationBudget(75, 1_000_000_000));
        assertEquals(AcousticCompilationJob.Phase.CANCELLED, cancelled.phase());
        assertTrue(cancelled.future().isCompletedExceptionally());
        assertEquals(0, reads.get());
    }

    @Test void editorRevisionsDeduplicateCacheAndRuntimeReleaseClearsAllWork() {
        var compiler = new AcousticCompilationCoordinator(new AcousticCompilationBudget(5, 1_000_000_000));
        var key = AcousticCompilationKey.editor("editor_test", 0, 0);
        var reads = new AtomicInteger();
        var first = compiler.submit(key, () -> airJob(reads));
        var duplicate = compiler.submit(key, () -> { fail("Duplicate job created"); return null; });
        var cancelled = compiler.submit(key, () -> { fail("Duplicate job created"); return null; });
        cancelled.cancel(false);
        assertFalse(first.isCancelled());
        assertFalse(duplicate.isCancelled());
        assertEquals(1, compiler.jobCount());
        while (!first.isDone()) compiler.tick();
        assertSame(first.join(), duplicate.join());
        assertSame(first.join(), compiler.submit(key, () -> { fail("Cache miss"); return null; }).join());
        var worldKey = AcousticCompilationKey.editor("editor_test", 0, 1);
        var worldChanged = compiler.submit(worldKey, () -> airJob(reads));
        assertFalse(worldChanged.isDone());
        while (!worldChanged.isDone()) compiler.tick();
        assertTrue(compiler.cachedOwned(key).isEmpty());
        assertEquals(1, compiler.cacheCount());
        var draftKey = AcousticCompilationKey.editor("editor_test", 1, 1);
        var draftChanged = compiler.submit(draftKey, () -> airJob(reads));
        compiler.invalidateRuntime("editor_test");
        assertTrue(draftChanged.isCompletedExceptionally());
        assertEquals(0, compiler.jobCount());
        assertEquals(0, compiler.cacheCount());
        int before = reads.get();
        compiler.tick();
        assertEquals(before, reads.get());
    }

    @Test void roomWorkerCannotCompletePublicTopologyUntilServerStepsAgain() {
        var fixture = queuedRoomJob();
        var tasks = fixture.tasks();
        var job = fixture.job();
        assertEquals(AcousticCompilationJob.Phase.BUILDING_ROOMS, job.progress().phase());
        assertEquals(1, tasks.size());
        assertFalse(job.future().isDone());
        tasks.getFirst().run();
        assertFalse(job.future().isDone());
        job.step(new AcousticCompilationBudget(1000, 1_000_000_000));
        assertTrue(job.future().isDone());
    }

    @Test void cancelledQueuedRoomWorkerNeverPublishesTopology() {
        var fixture = queuedRoomJob();
        var tasks = fixture.tasks();
        var job = fixture.job();
        job.cancel();
        assertTrue(job.workerFinished().isDone());
        tasks.getFirst().run();
        assertTrue(job.future().isCompletedExceptionally());
        assertEquals(AcousticCompilationJob.Phase.CANCELLED, job.phase());
    }

    private record QueuedRoomJob(java.util.List<Runnable> tasks, AcousticCompilationJob job) {}
    private static QueuedRoomJob queuedRoomJob() {
        var tasks = new java.util.ArrayList<Runnable>();
        var job = new AcousticCompilationJob(map(), pos -> Blocks.AIR.defaultBlockState(), -64, 319, tasks::add);
        job.step(new AcousticCompilationBudget(1000, 1_000_000_000));
        return new QueuedRoomJob(tasks, job);
    }

    @Test void classificationUsesCapturedStatesAfterTheLiveReaderChanges() {
        var tasks = new java.util.ArrayList<Runnable>();
        var state = new java.util.concurrent.atomic.AtomicReference<>(Blocks.AIR.defaultBlockState());
        Thread serverThread = Thread.currentThread();
        var job = new AcousticCompilationJob(map(), pos -> {
            assertSame(serverThread, Thread.currentThread(), "Live reads belong to the capture thread");
            return state.get();
        }, -64, 319, tasks::add);
        job.step(new AcousticCompilationBudget(1000, 1_000_000_000));
        state.set(Blocks.STONE.defaultBlockState());
        tasks.getFirst().run();
        job.step(new AcousticCompilationBudget(1000, 1_000_000_000));
        assertEquals(AcousticCellType.AIR, job.future().join().topology().typeAt(BlockPos.ZERO));
    }
}
