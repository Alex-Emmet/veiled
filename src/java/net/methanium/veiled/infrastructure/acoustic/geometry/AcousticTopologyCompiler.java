package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticClassifier;

import java.util.ArrayList;
import java.util.Map;
import net.methanium.veiled.map.model.MapDefinition;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;

public final class AcousticTopologyCompiler {
    private AcousticTopologyCompiler() {}

    public static AcousticTopology compile(MapDefinition map, AcousticGrid bounds,
            Map<Long, AcousticSectionSnapshot> sections, BlockState[] cells) {
        int last = bounds.cellCount() - 1;
        var grid = new AcousticGrid(bounds.xAt(0), bounds.xAt(last), bounds.yAt(0), bounds.yAt(last), bounds.zAt(0), bounds.zAt(last));
        var borders = new ArrayList<BlockPos>();
        var portals = new ArrayList<PortalDescriptor>();
        var classifier = new AcousticClassifier();
        long started = System.nanoTime();
        for (int index = 0; index < grid.cellCount(); index++) {
            if ((index & 4095) == 0 && Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
            int x = grid.xAt(index), y = grid.yAt(index), z = grid.zAt(index);
            if (!map.playArea().contains(x, z)) continue;
            BlockState state = cells == null
                ? sections.get(SectionPos.asLong(x >> 4, y >> 4, z >> 4)).stateAt(x, y, z) : cells[index];
            var type = classifier.classify(state);
            grid.set(index, type);
            if (type == AcousticCellType.ROOM_BORDER) borders.add(new BlockPos(x, y, z));
            if (type == AcousticCellType.PORTAL)
                portals.add(PortalDescriptor.capture(new BlockPos(x, y, z), state));
        }
        grid.seal();
        java.util.function.Function<BlockPos, BlockState> stateAt = pos -> {
            int index = grid.index(pos);
            if (index < 0) throw PortalBoundaryCompiler.failure("door_outside_bounds", pos);
            return cells == null ? sections.get(SectionPos.asLong(pos)).stateAt(pos.getX(), pos.getY(), pos.getZ()) : cells[index];
        };
        PortalBoundaryCompiler.resolve(map, grid, portals, stateAt);
        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.record(
            net.methanium.veiled.debug.performance.PerformanceStage.ACOUSTIC_CLASSIFY, System.nanoTime() - started);
        net.methanium.veiled.Veiled.LOGGER.info("Map {} acoustic classification completed in {} ms", map.id(), (System.nanoTime() - started) / 1_000_000.0);
        started = System.nanoTime();
        var rooms = NightRoomIndexBuilder.buildAll(grid, new PublishedAcousticGeometry(grid, portals));
        // Restoring doorway cells can join rooms that were separate during axis discovery.
        while (PortalBoundaryCompiler.removeRedundantBoundaries(portals, rooms)) {
            if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
            rooms = NightRoomIndexBuilder.buildAll(grid, new PublishedAcousticGeometry(grid, portals));
        }
        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.record(
            net.methanium.veiled.debug.performance.PerformanceStage.ACOUSTIC_BUILD_ROOMS, System.nanoTime() - started);
        net.methanium.veiled.Veiled.LOGGER.info("Map {} room construction completed in {} ms", map.id(), (System.nanoTime() - started) / 1_000_000.0);
        var topology = new AcousticTopology(grid, rooms, borders, portals);
        DoorBoundaryValidator.validate(map, topology, stateAt);
        return topology;
    }
}
