package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticValidationReceipt;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler.PartitionWindow;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.validation.MapCompilationException;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PagedAcousticTopologyCompilerTest {
    @TempDir Path directory;

    private final AcousticGrid grid = new AcousticGrid(-1, 3, 14, 17, -1, 1);
    private final BlockPos lower = new BlockPos(1, 15, 0);
    private final MapDefinition map = map();

    @BeforeAll static void bootstrap() { AcousticClassifierTest.loadActualClassificationTags(); }

    @Test
    void detachedCompilationMatchesDensePortalAndRoomSemanticsAcrossPages() throws IOException {
        for (boolean redundant : List.of(false, true)) {
            var states = states(Direction.EAST, redundant);
            var reference = AcousticTopologyCompiler.compile(map, grid, Map.of(), states);
            assertEquals(redundant, reference.portalAt(lower).decorative());

            var store = new AcousticArtifactStore(directory.resolve("acoustics"));
            var binding = binding();
            var staged = store.stagePagedCompilation(binding, map, AcousticBounds.from(grid), sections(states), new IoCancellation());
            assertFalse(store.exists(map.worldTemplateId(), binding.artifactRevision()));

            try (var opened = PagedAcousticFile.open(staged, map.worldTemplateId(), binding.artifactRevision(), () -> {})) {
                var view = new PagedAcousticView(opened, 1024 * 1024);
                assertTopologyMatches(reference, view);
            }
            store.discardStaging(binding);
        }
    }

    @Test
    void partitionWindowPreservesBytesAndCrossPageDoorsWithReversedCompletion() throws IOException {
        var states = states(Direction.EAST, true);
        var bounds = AcousticBounds.from(grid);
        var source = sections(states);
        var expected = directory.resolve("serial.bin");
        PagedAcousticTopologyCompiler.compile(map, bounds, source, output(expected), () -> {});

        for (int allowance : List.of(1, 2)) {
            var cpu = new ArrayDeque<Runnable>();
            var io = new ArrayDeque<Runnable>();
            var staged = directory.resolve("parallel-" + allowance + ".bin");
            var result = PagedAcousticTopologyCompiler.compileAsync(map, bounds, source, output(staged),
                new PartitionWindow(cpu::addLast, io::addLast, allowance, 1), new PreparationTrace(UUID.randomUUID()),
                () -> {}, descriptor -> descriptor);
            try (var files = Files.list(directory)) {
                assertEquals(List.of(expected), files.toList());
            }
            assertTrue(cpu.isEmpty());
            int largestBatch = 0;
            while (!result.isDone()) {
                if (!io.isEmpty()) io.removeFirst().run();
                largestBatch = Math.max(largestBatch, cpu.size());
                while (!cpu.isEmpty()) cpu.removeLast().run();
                assertTrue(result.isDone() || !io.isEmpty());
            }
            assertEquals(allowance, largestBatch);
            assertEquals(2, result.join().pageCount());
            assertArrayEquals(Files.readAllBytes(expected), Files.readAllBytes(staged));
            Files.delete(staged);
        }
    }

    @Test
    void cancellationAndRejectionRetireScratchAfterAdmittedPartitionsSettle() throws IOException {
        var cpu = new ArrayDeque<Runnable>();
        var io = new ArrayDeque<Runnable>();
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        var source = sections(states(Direction.EAST, false));
        var window = new PartitionWindow(cpu::addLast, io::addLast, 1, 1);
        var bounds = AcousticBounds.from(grid);
        var first = PagedAcousticTopologyCompiler.compileAsync(map, bounds, source,
            output(directory.resolve("cancelled.bin")), window, new PreparationTrace(UUID.randomUUID()), () -> {
                if (cancelled.get()) throw new CancellationException();
            }, descriptor -> descriptor);
        var second = PagedAcousticTopologyCompiler.compileAsync(map, bounds, source,
            output(directory.resolve("next.bin")), window, new PreparationTrace(UUID.randomUUID()), () -> {}, descriptor -> descriptor);
        var rejected = PagedAcousticTopologyCompiler.compileAsync(map, bounds, source,
            output(directory.resolve("rejected.bin")), window, new PreparationTrace(UUID.randomUUID()), () -> {}, descriptor -> descriptor);
        assertInstanceOf(RejectedExecutionException.class, assertThrows(CompletionException.class, rejected::join).getCause());
        assertEquals(1, io.size());

        io.removeFirst().run();
        assertEquals(1, cpu.size());
        cancelled.set(true);
        assertFalse(first.isDone());
        cpu.removeFirst().run();
        io.removeFirst().run();
        assertInstanceOf(CancellationException.class, assertThrows(CompletionException.class, first::join).getCause());
        while (!second.isDone()) {
            if (!io.isEmpty()) io.removeFirst().run();
            while (!cpu.isEmpty()) cpu.removeFirst().run();
            assertTrue(second.isDone() || !io.isEmpty());
        }
        assertEquals(2, second.join().pageCount());
        try (var files = Files.list(directory)) {
            assertEquals(List.of(directory.resolve("next.bin")), files.toList());
        }
    }

    private PagedAcousticTopologyCompiler.Output output(Path staged) {
        return new PagedAcousticTopologyCompiler.Output(staged, directory, map.artifactRevision(), false, true);
    }

    @Test
    void compilesSparseBoundsBeyondTheLegacyRectangularCellLimit() throws IOException {
        var bounds = new AcousticBounds(-256, 255, 0, 512, -256, 255);
        assertThrows(IllegalArgumentException.class, bounds::denseCellCount);

        var store = new AcousticArtifactStore(directory.resolve("acoustics"));
        var binding = binding();
        var artifacts = sections(states(Direction.EAST, false));
        var staged = store.stagePagedCompilation(binding, map, bounds, artifacts, new IoCancellation());
        try (var source = PagedAcousticFile.open(staged, map.worldTemplateId(), binding.artifactRevision(), () -> {})) {
            assertEquals(bounds, source.descriptor().bounds());
            assertEquals(2, source.descriptor().pageCount());
            assertEquals(6, source.descriptor().nonSolidCells());
        }
    }

    @Test
    void publishesAndReopensThePagedArtifactThroughTheStore() throws IOException {
        var store = new AcousticArtifactStore(directory.resolve("acoustics"));
        var cancellation = new IoCancellation();
        var binding = binding();
        AcousticValidationReceipt receipt;
        Path staged;
        try (var compiled = store.compilePaged(map, AcousticBounds.from(grid), sections(states(Direction.EAST, false)), cancellation::check)) {
            staged = compiled.stagedAcoustics();
            receipt = store.publishValidated(binding, compiled, cancellation);
        }

        assertFalse(Files.exists(staged));
        assertEquals(PagedAcousticFile.FORMAT_VERSION, receipt.format());
        assertEquals(receipt, store.validate(binding, cancellation));
        store.verifyPublishedBytes(receipt, cancellation);
        try (var loaded = store.load(binding.templateId(), binding.artifactRevision(), cancellation)) {
            assertTrue(loaded.paged());
            assertEquals(AcousticCellSource.Pending.INSTANCE, loaded.sampleAt(lower));
            loaded.loadPage(AcousticPageKey.containing(lower));
            assertEquals(AcousticCellType.PORTAL, loaded.typeAt(lower));
            assertTrue(new net.methanium.veiled.infrastructure.acoustic.compilation.AcousticMapValidator().validate(map, loaded).valid());
        }
    }

    @Test
    void rejectsMalformedSectionsAndCancelsWithoutLeavingStaging() throws IOException {
        var store = new AcousticArtifactStore(directory.resolve("acoustics"));
        var binding = binding();
        var broken = states(Direction.EAST, false);
        broken[grid.index(lower.above())] = Blocks.AIR.defaultBlockState();
        var failure = assertThrows(MapCompilationException.class, () ->
            store.stagePagedCompilation(binding, map, AcousticBounds.from(grid), sections(broken), new IoCancellation()));
        assertEquals("map.acoustic.malformed_door", failure.issues().getFirst().code());

        var checkpoints = new AtomicInteger();
        var cancellation = new IoCancellation(() -> checkpoints.incrementAndGet() == 10);
        assertThrows(CancellationException.class, () ->
            store.stagePagedCompilation(binding, map, AcousticBounds.from(grid), sections(states(Direction.EAST, false)), cancellation));
        var staged = store.stagePagedCompilation(binding, map, AcousticBounds.from(grid), sections(states(Direction.EAST, false)),
            new IoCancellation());
        try (var files = Files.list(staged.getParent())) {
            assertEquals(List.of(staged), files.toList());
        }
    }

    private void assertTopologyMatches(AcousticTopology dense, PagedAcousticView view) throws IOException {
        var denseToPaged = new HashMap<AcousticRoomId, AcousticRoomId>();
        var pagedToDense = new HashMap<AcousticRoomId, AcousticRoomId>();
        for (int index = 0; index < grid.cellCount(); index++) {
            var pos = new BlockPos(grid.xAt(index), grid.yAt(index), grid.zAt(index));
            view.load(AcousticPageKey.containing(pos));
            var ready = (AcousticCellSource.Ready) view.sampleAt(pos);
            assertEquals(dense.typeAt(pos), ready.type(), pos.toString());
            assertEquals(dense.portalAt(pos), ready.portal(), pos.toString());
            var expected = dense.roomAt(pos);
            var actual = ((AcousticGeometryView.KnownRoom) view.lookupRoom(pos)).room();
            if (expected == null) {
                assertNull(actual);
                continue;
            }
            assertEquals(actual, denseToPaged.computeIfAbsent(expected, ignored -> actual));
            assertEquals(expected, pagedToDense.computeIfAbsent(actual, ignored -> expected));
        }
    }

    private static MapDefinition map() {
        var house = new PositionRegion(.5, 15, .5, 0, 0, 1);
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, "entrance", "Entrance", "entrance",
            new CircularPlayArea(0, 0, 6), house, List.of(new PlayerSlot(house, house)), List.of(house), GameConfigs.standard(), 1);
    }

    private AcousticValidationReceipt.Binding binding() {
        return new AcousticValidationReceipt.Binding(UUID.randomUUID(), map.worldTemplateId(), map.revision(),
            map.artifactRevision(), "digest", false, false);
    }

    private BlockState[] states(Direction facing, boolean redundant) {
        var states = new BlockState[grid.cellCount()];
        Arrays.fill(states, Blocks.STONE.defaultBlockState());
        var door = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing);
        for (int y = 15; y <= 16; y++) {
            states[grid.index(0, y, 0)] = Blocks.AIR.defaultBlockState();
            states[grid.index(2, y, 0)] = Blocks.AIR.defaultBlockState();
            states[grid.index(1, y, 0)] = door.setValue(DoorBlock.HALF, y == 15 ? DoubleBlockHalf.LOWER : DoubleBlockHalf.UPPER);
        }
        if (redundant) {
            states[grid.index(1, 15, 1)] = Blocks.OAK_FENCE_GATE.defaultBlockState().setValue(FenceGateBlock.FACING, Direction.EAST);
            for (var pos : List.of(new BlockPos(0, 15, 1), new BlockPos(1, 16, 1), new BlockPos(2, 16, 1)))
                states[grid.index(pos)] = Blocks.AIR.defaultBlockState();
        }
        return states;
    }

    private PagedAcousticTopologyCompiler.Sections sections(BlockState[] states) {
        return key -> {
            var palette = new PalettedContainer<>(Blocks.STONE.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
            for (int local = 0; local < AcousticPageKey.CELL_COUNT; local++) {
                var pos = key.position(local);
                int index = grid.index(pos);
                if (index >= 0) palette.set(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15, states[index]);
            }
            return new AcousticSectionSnapshot(palette);
        };
    }
}
