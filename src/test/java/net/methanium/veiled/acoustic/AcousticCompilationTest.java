package net.methanium.veiled.acoustic;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.methanium.veiled.map.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

class AcousticCompilationTest {
    @org.junit.jupiter.api.BeforeAll static void loadTags() { AcousticClassifierTest.loadActualClassificationTags(); }
    private static MapDefinition map() {
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "Test", "test", new CircularPlayArea(0, 0, 2),
            new VerticalPlayBounds(-1, 1), null, List.of(), List.of(), net.methanium.veiled.config.GameConfigs.standard(), 1, null);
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
        var topology = job.future().join();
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
            if (pos.equals(gate)) return Blocks.OAK_FENCE_GATE.defaultBlockState();
            return Blocks.AIR.defaultBlockState();
        }, -64, 319);
        while (!job.future().isDone()) job.step(new AcousticCompilationBudget(5, 1_000_000_000));
        var topology = job.future().join();
        assertEquals(List.of(border), topology.roomBorderPositions());
        assertSame(topology.roomBorderPositions(), topology.roomBorderPositions());
        assertEquals(3, topology.portals().size());
        assertEquals(2, topology.portals().stream().filter(portal -> portal.kind() == PortalKind.DOOR).count());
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
        assertSame(first, compiler.submit(key, () -> { fail("Duplicate job created"); return null; }));
        while (!first.isDone()) compiler.tick();
        assertSame(first.join(), compiler.submit(key, () -> { fail("Cache miss"); return null; }).join());
        var worldKey = AcousticCompilationKey.editor("editor_test", 0, 1);
        var worldChanged = compiler.submit(worldKey, () -> airJob(reads));
        assertFalse(worldChanged.isDone());
        while (!worldChanged.isDone()) compiler.tick();
        assertTrue(compiler.cached(key).isEmpty());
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
        var tasks = new java.util.ArrayList<Runnable>();
        var job = new AcousticCompilationJob(map(), pos -> Blocks.AIR.defaultBlockState(), -64, 319, tasks::add);
        job.step(new AcousticCompilationBudget(1000, 1_000_000_000));
        assertEquals(AcousticCompilationJob.Phase.BUILDING_ROOMS, job.progress().phase());
        assertEquals(1, tasks.size());
        assertFalse(job.future().isDone());
        tasks.getFirst().run();
        assertFalse(job.future().isDone());
        job.step(new AcousticCompilationBudget(1000, 1_000_000_000));
        assertTrue(job.future().isDone());
    }

    @Test void cancelledQueuedRoomWorkerNeverPublishesTopology() {
        var tasks = new java.util.ArrayList<Runnable>();
        var job = new AcousticCompilationJob(map(), pos -> Blocks.AIR.defaultBlockState(), -64, 319, tasks::add);
        job.step(new AcousticCompilationBudget(1000, 1_000_000_000));
        job.cancel();
        tasks.getFirst().run();
        assertTrue(job.future().isCompletedExceptionally());
        assertEquals(AcousticCompilationJob.Phase.CANCELLED, job.phase());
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
        assertEquals(AcousticCellType.AIR, job.future().join().typeAt(BlockPos.ZERO));
    }
}
