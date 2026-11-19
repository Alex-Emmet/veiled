package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.runtime.DoorGeometry;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;

class DoorGeometryTest {
    @BeforeAll static void bootstrap() { AcousticClassifierTest.loadActualClassificationTags(); }

    @Test void panelGeometryTracksClosedAndRotatedPhysicalFaces() {
        for (Direction facing : Direction.Plane.HORIZONTAL) for (DoorHingeSide hinge : DoorHingeSide.values()) {
            var closed = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing)
                .setValue(DoorBlock.HINGE, hinge).setValue(DoorBlock.OPEN, false);
            var open = closed.setValue(DoorBlock.OPEN, true);
            var closedGeometry = DoorGeometry.panelGeometry(closed, true);
            var openGeometry = DoorGeometry.panelGeometry(open, false);
            assertEquals(DoorGeometry.blockedFace(closed), closedGeometry.face());
            assertEquals(DoorGeometry.blockedFace(open), openGeometry.face());
            assertEquals(closedGeometry.face(), DoorGeometry.closedPanelFace(open));
            assertEquals(closedGeometry.face().getAxis(), facing.getAxis());
            assertNotNull(closedGeometry.bounds());
            assertNotNull(openGeometry.bounds());
            assertEquals(DoorGeometry.freeSpaceFace(closed), closedGeometry.face().getOpposite());
            var descriptor = PortalDescriptor.capture(BlockPos.ZERO, open);
            assertEquals(closedGeometry.face(), descriptor.closedPanelFace());
        }
    }

    @Test void playerHitboxMustClearThePublishedPanel() {
        var door = BlockPos.ZERO;
        var panel = new net.minecraft.world.phys.AABB(15.0 / 16, 0, 0, 1, 1, 1);
        assertEquals(net.methanium.veiled.infrastructure.acoustic.access.DoorSide.INTERIOR,
            net.methanium.veiled.infrastructure.acoustic.access.DoorSpaceResolver.classify(
                new net.minecraft.world.phys.AABB(.2, 0, .2, .5, 1.8, .8), door,
                Direction.EAST, panel));
        assertEquals(net.methanium.veiled.infrastructure.acoustic.access.DoorSide.EXTERIOR,
            net.methanium.veiled.infrastructure.acoustic.access.DoorSpaceResolver.classify(
                new net.minecraft.world.phys.AABB(1.05, 0, .2, 1.65, 1.8, .8), door,
                Direction.EAST, panel));
        assertEquals(net.methanium.veiled.infrastructure.acoustic.access.DoorSide.OVERLAPPING,
            net.methanium.veiled.infrastructure.acoustic.access.DoorSpaceResolver.classify(
                new net.minecraft.world.phys.AABB(.5, 0, .2, 1.1, 1.8, .8), door,
                Direction.EAST, panel));
    }
}
