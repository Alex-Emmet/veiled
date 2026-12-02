package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticLocation;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalRuntimeState;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalStateTracker;

import net.methanium.veiled.infrastructure.acoustic.search.AcousticDistanceField;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticPathTrace;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticPathfinder;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import net.minecraft.core.BlockPos;

class AcousticPathfinderTest {
    @Test void nightBlocksOpenPortalsAndBordersWithoutChangingDayRouting() {
        for (var boundary : java.util.List.of(AcousticCellType.PORTAL, AcousticCellType.ROOM_BORDER)) {
            var grid = line(2, AcousticCellType.AIR);
            grid.set(grid.index(1, 0, 0), boundary);
            var pathfinder = fixture(grid, true).pathfinder();
            var source = new AcousticLocation(BlockPos.ZERO, AcousticMedium.AIR);
            var target = new AcousticLocation(new BlockPos(2, 0, 0), AcousticMedium.AIR);
            for (var mode : java.util.List.of(AcousticMode.DAY, AcousticMode.NIGHT, AcousticMode.DAY)) {
                int expected = mode == AcousticMode.DAY ? 7 : AcousticConstants.IMPASSABLE;
                assertEquals(expected, pathfinder.search(source, mode).costAt(target.pos()));
                assertEquals(expected, pathfinder.trace(source, target, mode).cost());
            }
        }
    }

    static AcousticGrid line(int length, AcousticCellType type) {
        return AcousticTestGrid.line(length, type);
    }
    static AcousticDistanceField search(AcousticGrid cells, boolean open, AcousticMedium medium) {
        return fixture(cells, open).pathfinder().search(new AcousticLocation(BlockPos.ZERO, medium), AcousticMode.DAY);
    }

    private record PathfinderFixture(AcousticTopology topology, AcousticPathfinder pathfinder) {}
    private static PathfinderFixture fixture(AcousticGrid cells, boolean open) {
        var topology = AcousticTestGrid.topology(cells);
        var tracker = new PortalStateTracker(topology.portals(), ignored -> new PortalRuntimeState(true, open ? FaceMask.NONE : FaceMask.ALL, AcousticMedium.AIR));
        tracker.tick();
        return new PathfinderFixture(topology, new AcousticPathfinder(topology, tracker));
    }

    @Test void thirtyIsAudibleAndThirtyOneIsExcluded() {
        var field = search(line(31, AcousticCellType.AIR), false, AcousticMedium.AIR);
        assertEquals(30, field.costAt(new BlockPos(30, 0, 0)));
        assertEquals(AcousticConstants.IMPASSABLE, field.costAt(new BlockPos(31, 0, 0)));
        assertTrue(field.distances().values().stream().allMatch(cost -> cost <= 30));
    }

    @Test void eachBorderAddsFiveToOrdinarySteps() {
        var cells = line(4, AcousticCellType.AIR);
        cells.set(cells.index(2, 0, 0), AcousticCellType.ROOM_BORDER);
        assertEquals(9, search(cells, false, AcousticMedium.AIR).costAt(new BlockPos(4, 0, 0)));
        cells = line(4, AcousticCellType.AIR);
        cells.set(cells.index(2, 0, 0), AcousticCellType.ROOM_BORDER);
        cells.set(cells.index(1, 0, 0), AcousticCellType.ROOM_BORDER);
        assertEquals(14, search(cells, false, AcousticMedium.AIR).costAt(new BlockPos(4, 0, 0)));
    }

    @Test void solidWallBlocksVoiceWithoutAlternateRoute() {
        var cells = line(4, AcousticCellType.AIR);
        cells.set(cells.index(2, 0, 0), AcousticCellType.SOLID);
        assertEquals(AcousticConstants.IMPASSABLE, search(cells, true, AcousticMedium.AIR).costAt(new BlockPos(4, 0, 0)));
        assertFalse(trace(cells, true, new BlockPos(4, 0, 0)).reachable());
    }

    @Test void closedPortalBlocksVoiceWithoutAlternateRoute() {
        var cells = line(2, AcousticCellType.AIR);
        cells.set(cells.index(1, 0, 0), AcousticCellType.PORTAL);
        assertEquals(AcousticConstants.IMPASSABLE, search(cells, false, AcousticMedium.AIR).costAt(new BlockPos(2, 0, 0)));
        assertFalse(trace(cells, false, new BlockPos(2, 0, 0)).reachable());
    }

    @Test void openPortalAppliesBorderPenalty() {
        var cells = line(2, AcousticCellType.AIR);
        cells.set(cells.index(1, 0, 0), AcousticCellType.PORTAL);
        int expectedCost = 2 * AcousticConstants.STEP_COST + AcousticConstants.ROOM_BORDER_PENALTY;
        assertEquals(expectedCost, search(cells, true, AcousticMedium.AIR).costAt(new BlockPos(2, 0, 0)));
        assertEquals(expectedCost, trace(cells, true, new BlockPos(2, 0, 0)).cost());
    }

    private static AcousticPathTrace trace(AcousticGrid cells, boolean open, BlockPos target) {
        var fixture = fixture(cells, open);
        var topology = fixture.topology();
        var pathfinder = fixture.pathfinder();
        var source = new AcousticLocation(BlockPos.ZERO, AcousticMedium.AIR);
        var trace = pathfinder.trace(source, new AcousticLocation(target, AcousticMedium.AIR), AcousticMode.DAY);
        assertEquals(pathfinder.search(source, AcousticMode.DAY).costAt(target), trace.cost());
        for (BlockPos pos : trace.path()) assertNotEquals(AcousticCellType.SOLID, topology.typeAt(pos));
        return trace;
    }

    @Test void traceUsesTheSameCostAsDistanceField() {
        var cells = line(4, AcousticCellType.AIR);
        cells.set(cells.index(2, 0, 0), AcousticCellType.ROOM_BORDER);
        var target = new BlockPos(4, 0, 0);
        var trace = trace(cells, false, target);
        assertTrue(trace.reachable());
        assertEquals(BlockPos.ZERO, trace.path().getFirst());
        assertEquals(target, trace.path().getLast());
        assertThrows(UnsupportedOperationException.class, () -> trace.path().clear());
        for (int i = 1; i < trace.path().size(); i++)
            assertEquals(1, trace.path().get(i - 1).distManhattan(trace.path().get(i)));
    }

    @Test void traceFindsAlternateRouteAroundSolidWall() {
        var cells = line(4, AcousticCellType.AIR);
        cells.set(cells.index(2, 0, 0), AcousticCellType.SOLID);
        for (int x = 0; x <= 4; x++) cells.set(cells.index(x, 0, 1), AcousticCellType.AIR);
        var trace = trace(cells, false, new BlockPos(4, 0, 0));
        assertTrue(trace.reachable());
        assertEquals(6 * AcousticConstants.STEP_COST, trace.cost());
        assertTrue(trace.path().stream().anyMatch(pos -> pos.getZ() == 1));
    }

    @Test void traceRejectsDifferentMediaInvalidSourcesAndOutOfRangeTargets() {
        var cells = line(31, AcousticCellType.AIR);
        var topology = AcousticTestGrid.topology(cells);
        var pathfinder = new AcousticPathfinder(topology, new PortalStateTracker(topology.portals(), ignored -> PortalRuntimeState.invalid()));
        assertFalse(pathfinder.trace(new AcousticLocation(BlockPos.ZERO, AcousticMedium.AIR),
            new AcousticLocation(BlockPos.ZERO, AcousticMedium.WATER), AcousticMode.DAY).reachable());
        assertFalse(pathfinder.trace(new AcousticLocation(BlockPos.ZERO, AcousticMedium.WATER),
            new AcousticLocation(new BlockPos(1, 0, 0), AcousticMedium.WATER), AcousticMode.DAY).reachable());
        assertFalse(trace(cells, false, new BlockPos(31, 0, 0)).reachable());
        assertTrue(trace(cells, false, new BlockPos(30, 0, 0)).reachable());
    }

    @Test void airAndWaterNeverConnect() {
        var cells = line(2, AcousticCellType.WATER);
        assertEquals(2, search(cells, false, AcousticMedium.WATER).costAt(new BlockPos(2, 0, 0)));
        cells = line(2, AcousticCellType.WATER);
        cells.set(cells.index(BlockPos.ZERO), AcousticCellType.AIR);
        assertEquals(AcousticConstants.IMPASSABLE, search(cells, false, AcousticMedium.AIR).costAt(new BlockPos(2, 0, 0)));
        assertEquals(AcousticConstants.IMPASSABLE, search(cells, false, AcousticMedium.WATER).costAt(new BlockPos(2, 0, 0)));
    }

    @Test void longerRouteWithoutBordersCanWin() {
        var cells = line(4, AcousticCellType.AIR);
        cells.set(cells.index(1, 0, 0), AcousticCellType.ROOM_BORDER);
        cells.set(cells.index(3, 0, 0), AcousticCellType.ROOM_BORDER);
        for (int x = 0; x <= 4; x++) cells.set(cells.index(x, 0, 1), AcousticCellType.AIR);
        assertEquals(6, search(cells, false, AcousticMedium.AIR).costAt(new BlockPos(4, 0, 0)));
    }
}
