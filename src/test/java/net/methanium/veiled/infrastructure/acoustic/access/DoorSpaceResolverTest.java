package net.methanium.veiled.infrastructure.acoustic.access;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;

class DoorSpaceResolverTest {
    @Test void classifiesBothSidesAndThePanelOverlapForEveryHorizontalAxis() {
        for (Direction exterior : Direction.Plane.HORIZONTAL) {
            boolean positive = exterior == Direction.EAST || exterior == Direction.SOUTH;
            boolean xAxis = exterior.getAxis() == Direction.Axis.X;
            double panelMin = positive ? 15.0 / 16 : 0;
            double panelMax = positive ? 1 : 1.0 / 16;
            AABB panel = xAxis
                ? new AABB(panelMin, 0, 0, panelMax, 1, 1)
                : new AABB(0, 0, panelMin, 1, 1, panelMax);
            AABB interior = sideBox(xAxis, positive ? .2 : .2, positive ? .6 : .6);
            AABB exteriorBox = sideBox(xAxis, positive ? 1.1 : -.6, positive ? 1.6 : -.1);
            AABB overlap = xAxis
                ? new AABB(positive ? .6 : 0, 0, .2, positive ? 1.1 : .5, 1.8, .8)
                : new AABB(.2, 0, positive ? .6 : 0, .8, 1.8, positive ? 1.1 : .5);
            assertEquals(DoorSide.INTERIOR, DoorSpaceResolver.classify(interior, BlockPos.ZERO, exterior, panel));
            assertEquals(DoorSide.EXTERIOR, DoorSpaceResolver.classify(exteriorBox, BlockPos.ZERO, exterior, panel));
            assertEquals(DoorSide.OVERLAPPING, DoorSpaceResolver.classify(overlap, BlockPos.ZERO, exterior, panel));
        }
    }

    private static AABB sideBox(boolean xAxis, double min, double max) {
        return xAxis ? new AABB(min, 0, .2, max, 1.8, .8) : new AABB(.2, 0, min, .8, 1.8, max);
    }
}
