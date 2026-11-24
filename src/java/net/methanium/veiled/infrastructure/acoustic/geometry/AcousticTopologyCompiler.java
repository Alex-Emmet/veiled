package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionPlan;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticClassifier;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.CancellationException;
import net.methanium.veiled.map.model.MapDefinition;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;

public final class AcousticTopologyCompiler {
    private AcousticTopologyCompiler() {}

    public static AcousticTopology compile(MapDefinition map, AcousticGrid bounds,
            Map<Long, AcousticSectionSnapshot> sections, BlockState[] cells) {
        return compile(map, AcousticBounds.from(bounds), sections, cells);
    }

    public static AcousticTopology compile(MapDefinition map, AcousticBounds bounds,
            Map<Long, AcousticSectionSnapshot> sections, BlockState[] cells) {
        bounds.denseCellCount();
        var grid = new AcousticGrid(bounds.minX(), bounds.maxX(), bounds.minY(), bounds.maxY(), bounds.minZ(), bounds.maxZ());
        var classification = new Classification(map, grid);
        long started = System.nanoTime();
        if (cells == null) {
            classifySections(bounds, sections, classification);
        } else {
            for (int index = 0; index < grid.cellCount(); index++) {
                if ((index & 4095) == 0) checkCancelled();
                classification.add(grid.xAt(index), grid.yAt(index), grid.zAt(index), cells[index]);
            }
        }
        var portals = classification.portals;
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
        var topology = new AcousticTopology(grid, rooms, classification.borders, portals);
        DoorBoundaryValidator.validate(map, topology, stateAt);
        return topology;
    }

    private static void classifySections(AcousticBounds bounds, Map<Long, AcousticSectionSnapshot> sections, Classification result) {
        var cursor = new AcousticSectionPlan.Cursor(bounds, result.map.playArea());
        while (!cursor.complete()) {
            checkCancelled();
            var key = cursor.advance();
            if (key == null) continue;
            var section = sections.get(SectionPos.asLong(key.x(), key.y(), key.z()));
            if (section == null) throw new IllegalStateException("Missing acoustic capture section " + key);
            int x = key.x() << 4, y = key.y() << 4, z = key.z() << 4;
            section.forEachState((dx, dy, dz, state) -> result.add(x + dx, y + dy, z + dz, state));
        }
        var byIndex = Comparator.comparingInt((BlockPos position) -> result.grid.index(position));
        result.borders.sort(byIndex);
        result.portals.sort(Comparator.comparing(PortalDescriptor::position, byIndex));
    }

    private static void checkCancelled() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException("Acoustic compilation cancelled");
    }

    private static final class Classification {
        private final MapDefinition map;
        private final AcousticGrid grid;
        private final AcousticClassifier classifier = new AcousticClassifier();
        private final ArrayList<BlockPos> borders = new ArrayList<>();
        private final ArrayList<PortalDescriptor> portals = new ArrayList<>();

        Classification(MapDefinition map, AcousticGrid grid) {
            this.map = map;
            this.grid = grid;
        }

        void add(int x, int y, int z, BlockState state) {
            int index = grid.index(x, y, z);
            if (index < 0 || !map.playArea().contains(x, z)) return;
            var type = classifier.classify(state);
            grid.set(index, type);
            if (type == AcousticCellType.ROOM_BORDER) borders.add(new BlockPos(x, y, z));
            if (type == AcousticCellType.PORTAL) portals.add(PortalDescriptor.capture(new BlockPos(x, y, z), state));
        }
    }
}
