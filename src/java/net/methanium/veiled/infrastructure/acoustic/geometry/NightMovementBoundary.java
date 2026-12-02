package net.methanium.veiled.infrastructure.acoustic.geometry;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

public final class NightMovementBoundary {
    private NightMovementBoundary() {}

    public static boolean belongsToRoom(AcousticGeometryView topology, BlockPos pos, AcousticRoomId required) {
        return topology.lookupRoom(pos) instanceof AcousticGeometryView.KnownRoom known && required.equals(known.room())
            && topology.sampleAt(pos) instanceof AcousticCellSource.Ready cell
            && PublishedAcousticGeometry.medium(cell.type(), cell.portal(), true) != null;
    }

    // Integer voxel DDA. At tied crossings check every touched cell, including edges and corners.
    public static boolean segmentStaysInRoom(AcousticGeometryView topology, Vec3 from, Vec3 to, AcousticRoomId required) {
        if (!finite(from) || !finite(to)) return false;
        var start = BlockPos.containing(from);
        var end = BlockPos.containing(to);
        if (!belongsToRoom(topology, start, required) || !belongsToRoom(topology, end, required)) return false;
        int[] cell = {start.getX(), start.getY(), start.getZ()};
        int[] target = {end.getX(), end.getY(), end.getZ()};
        double[] origin = {from.x, from.y, from.z};
        double[] delta = {to.x - from.x, to.y - from.y, to.z - from.z};
        int[] step = new int[3];
        double[] next = new double[3];
        double[] stride = new double[3];
        for (int axis = 0; axis < 3; axis++) {
            step[axis] = delta[axis] > 0 ? 1 : delta[axis] < 0 ? -1 : 0;
            stride[axis] = step[axis] == 0 ? Double.POSITIVE_INFINITY : 1.0 / Math.abs(delta[axis]);
            next[axis] = step[axis] == 0 ? Double.POSITIVE_INFINITY
                : (cell[axis] + (step[axis] > 0 ? 1.0 : 0.0) - origin[axis]) / delta[axis];
        }
        while (cell[0] != target[0] || cell[1] != target[1] || cell[2] != target[2]) {
            double crossing = Double.POSITIVE_INFINITY;
            for (int axis = 0; axis < 3; axis++)
                if (cell[axis] != target[axis]) crossing = Math.min(crossing, next[axis]);
            int axes = 0;
            for (int axis = 0; axis < 3; axis++)
                if (cell[axis] != target[axis] && next[axis] == crossing) axes |= 1 << axis;
            for (int subset = axes; subset != 0; subset = (subset - 1) & axes) {
                var touched = new BlockPos(cell[0] + ((subset & 1) != 0 ? step[0] : 0),
                    cell[1] + ((subset & 2) != 0 ? step[1] : 0),
                    cell[2] + ((subset & 4) != 0 ? step[2] : 0));
                if (!belongsToRoom(topology, touched, required)) return false;
                for (int axis = 0; axis < 3; axis++) {
                    if ((subset & (1 << axis)) == 0) continue;
                    Direction direction = switch (axis) {
                        case 0 -> step[axis] > 0 ? Direction.EAST : Direction.WEST;
                        case 1 -> step[axis] > 0 ? Direction.UP : Direction.DOWN;
                        default -> step[axis] > 0 ? Direction.SOUTH : Direction.NORTH;
                    };
                    var predecessor = touched.relative(direction.getOpposite());
                    if (topology.publishedCrossing(predecessor, touched, direction) != AcousticGeometryView.Crossing.OPEN) return false;
                }
            }
            for (int axis = 0; axis < 3; axis++) {
                if ((axes & (1 << axis)) == 0) continue;
                cell[axis] += step[axis];
                next[axis] += stride[axis];
            }
        }
        return true;
    }

    private static boolean finite(Vec3 pos) {
        return Double.isFinite(pos.x) && Double.isFinite(pos.y) && Double.isFinite(pos.z);
    }
}
