package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticLocatorTestAccess;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticPlayerLocator;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import net.minecraft.core.BlockPos;

class AcousticPlayerLocatorTest {
    @Test void doorwayUsesPreviousNormalCellButNightHasNoFallback() {
        var cells = AcousticPathfinderTest.line(2, AcousticCellType.AIR);
        var border = new BlockPos(1, 0, 0);
        cells.set(cells.index(border), AcousticCellType.ROOM_BORDER);
        var topology = AcousticTestGrid.topology(cells);
        var locator = new AcousticPlayerLocator(topology);
        UUID player = UUID.randomUUID();
        var previous = locator.locate(player, BlockPos.ZERO, BlockPos.ZERO, AcousticMedium.AIR);
        assertEquals(previous, locator.locate(player, border, border, AcousticMedium.AIR));
        assertNull(topology.nightRooms().roomAt(border));
        assertNotNull(locator.locate(UUID.randomUUID(), border, border, AcousticMedium.AIR));
    }

    @Test void underwaterUsesEyeAndAirUsesBodyThenEye() {
        var body = BlockPos.ZERO;
        var eye = body.above();
        var grid = AcousticTestGrid.line(0, AcousticCellType.WATER);
        grid.set(grid.index(eye), AcousticCellType.AIR);
        var topology = AcousticTestGrid.topology(grid);
        var locator = new AcousticPlayerLocator(topology);
        UUID id = UUID.randomUUID();
        assertEquals(eye, locator.locate(id, body, eye, AcousticMedium.AIR).pos());
        assertEquals(body, locator.locate(id, body, eye, AcousticMedium.WATER).pos());
        assertEquals(body, locator.locate(id, eye, body, AcousticMedium.WATER).pos());
    }

    @Test void solidSampleUsesOnlyPositiveHitboxOverlapAndRetainsOnlyIntersectedRooms() {
        var grid = new AcousticGrid(-1, 3, 0, 1, 0, 0);
        for (int y = 0; y <= 1; y++) {
            grid.set(grid.index(-1, y, 0), AcousticCellType.AIR);
            grid.set(grid.index(1, y, 0), AcousticCellType.AIR);
            grid.set(grid.index(3, y, 0), AcousticCellType.AIR);
        }
        var topology = AcousticTestGrid.topology(grid);
        var locator = new AcousticPlayerLocator(topology);
        var id = UUID.randomUUID();
        var solid = BlockPos.ZERO;
        var eye = solid.above();
        var left = new net.minecraft.world.phys.AABB(-0.2, 0.1, 0.1, 0.5, 1.8, 0.9);
        var overlap = locator.locate(id, solid, eye, left, AcousticMedium.AIR, AcousticMode.NIGHT);
        assertEquals(-1, overlap.pos().getX());
        assertEquals(topology.nightRooms().roomAt(overlap.pos()), AcousticLocatorTestAccess.physicalOverlapRoom(locator, left, AcousticMedium.AIR, AcousticMode.NIGHT));
        var both = new net.minecraft.world.phys.AABB(-0.1, 0.1, 0.1, 1.4, 1.8, 0.9);
        // Larger overlap is on the right, but the previous room still intersects on the left.
        assertEquals(-1, locator.locate(id, solid, eye, both, AcousticMedium.AIR, AcousticMode.NIGHT).pos().getX());
        assertNull(AcousticLocatorTestAccess.physicalOverlapRoom(locator, both, AcousticMedium.AIR, AcousticMode.NIGHT));
        assertEquals(1, locator.locate(UUID.randomUUID(), solid, eye, both, AcousticMedium.AIR, AcousticMode.NIGHT).pos().getX());
        var right = new net.minecraft.world.phys.AABB(0.5, 0.1, 0.1, 1.2, 1.8, 0.9);
        assertEquals(1, locator.locate(id, solid, eye, right, AcousticMedium.AIR, AcousticMode.NIGHT).pos().getX());
        var teleport = new net.minecraft.world.phys.AABB(2.5, 0.1, 0.1, 3.2, 1.8, 0.9);
        assertEquals(3, locator.locate(id, solid.east(2), eye.east(2), teleport, AcousticMedium.AIR, AcousticMode.NIGHT).pos().getX());
        var touchingOnly = new net.minecraft.world.phys.AABB(0, 0, 0, 1, 1.8, 1);
        assertNull(locator.locate(id, solid, eye, touchingOnly, AcousticMedium.AIR, AcousticMode.NIGHT));
        assertEquals(0, AcousticLocatorTestAccess.overlapVolume(touchingOnly, solid.east()));
    }

    @Test void overlapIsDeterministicAndMediumCompatible() {
        var grid = AcousticTestGrid.line(2, AcousticCellType.AIR);
        grid.set(grid.index(1, 0, 0), AcousticCellType.SOLID);
        grid.set(grid.index(1, 1, 0), AcousticCellType.SOLID);
        var locator = new AcousticPlayerLocator(AcousticTestGrid.topology(grid));
        var box = new net.minecraft.world.phys.AABB(0.75, 0.1, 0.1, 2.25, 0.9, 0.9);
        var solid = new BlockPos(1, 0, 0);
        var selected = locator.locate(UUID.randomUUID(), solid, solid, box, AcousticMedium.AIR, AcousticMode.NIGHT);
        for (int i = 0; i < 5; i++) assertEquals(selected,
            locator.locate(UUID.randomUUID(), solid, solid, box, AcousticMedium.AIR, AcousticMode.NIGHT));
        assertNull(locator.locate(UUID.randomUUID(), solid, solid, box, AcousticMedium.WATER, AcousticMode.NIGHT));
        var waterGrid = AcousticTestGrid.line(1, AcousticCellType.WATER);
        waterGrid.set(waterGrid.index(BlockPos.ZERO), AcousticCellType.SOLID);
        var waterLocator = new AcousticPlayerLocator(AcousticTestGrid.topology(waterGrid));
        var wetBox = new net.minecraft.world.phys.AABB(0.7, 0.1, 0.1, 1.3, 0.9, 0.9);
        assertEquals(BlockPos.ZERO.east(), waterLocator.locate(UUID.randomUUID(), BlockPos.ZERO, BlockPos.ZERO,
            wetBox, AcousticMedium.WATER, AcousticMode.NIGHT).pos());
    }
}
