package net.methanium.veiled.map.navigation;

import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBlockPolicy;
import net.methanium.veiled.infrastructure.navigation.geometry.WalkabilityEvaluator;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.position.boundary.BoundaryBox;
import net.methanium.veiled.position.boundary.BoundaryCompiler;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.methanium.veiled.position.boundary.BoundaryReason;
import net.methanium.veiled.position.boundary.BoundaryVolume;
import net.methanium.veiled.position.boundary.CompiledBoundaryVolume;
import net.methanium.veiled.position.boundary.VerticalPolicy;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class PathPointPlacement {
    public static final double RANGE = 32;
    private static final double HALF_WIDTH = WalkabilityEvaluator.STANDARD_BODY_WIDTH / 2;
    private static final double HEIGHT = WalkabilityEvaluator.STANDARD_BODY_HEIGHT;
    private static final double EPSILON = 1.0e-6;

    private PathPointPlacement() {}

    /** The path point that lets routes pass through a destination marker. */
    public static PathPoint hub(java.util.UUID id, net.methanium.veiled.map.model.position.PositionRegion destination) {
        return new PathPoint(id, destination.x(), destination.y(), destination.z());
    }

    public static boolean samePosition(PathPoint a, PathPoint b) {
        return a.x() == b.x() && a.y() == b.y() && a.z() == b.z();
    }

    public static CompiledBoundaryVolume boundary(PlayArea area) {
        return boundary(area, BoundaryGeometryContract.V1);
    }

    public static CompiledBoundaryVolume boundary(PlayArea area, BoundaryGeometryContract contract) {
        return area == null ? null : BoundaryCompiler.forContract(contract).compile(new BoundaryVolume("paths", BoundaryReason.MAP, area, new VerticalPolicy.Unbounded()));
    }

    public static boolean supported(Level level, CompiledBoundaryVolume area, VerticalPlayBounds vertical, Vec3 feet) {
        double x = feet.x(), y = feet.y(), z = feet.z();
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || y <= level.getMinY() || y + HEIGHT > level.getMaxY()
                || vertical != null && !vertical.contains(y)
                || !level.getWorldBorder().isWithinBounds(BlockPos.containing(feet))) return false;

        var body = new AABB(x - HALF_WIDTH, y + EPSILON, z - HALF_WIDTH,
            x + HALF_WIDTH, y + HEIGHT, z + HALF_WIDTH);
        if (area != null && !area.contains(new BoundaryBox(body.minX, body.minZ, body.maxX, body.maxZ))) return false;

        var from = BlockPos.containing(body.minX, y - EPSILON, body.minZ);
        var to = BlockPos.containing(body.maxX, body.maxY, body.maxZ);
        if (!level.hasChunksAt(from, to)) return false;
        var support = new AABB(body.minX, y - 2 * EPSILON, body.minZ, body.maxX, y, body.maxZ);
        if (level.getBlockCollisions(null, body).iterator().hasNext()) return false;
        for (var pos : BlockPos.betweenClosed(from, to)) {
            var state = level.getBlockState(pos);
            if (!state.getFluidState().isEmpty()
                    || NavigationBlockPolicy.classify(level, pos, state) == NavigationBlockPolicy.Kind.HAZARD) return false;
        }
        for (var shape : level.getBlockCollisions(null, support)) {
            double top = shape.max(net.minecraft.core.Direction.Axis.Y);
            if (Math.abs(top - y) <= EPSILON) return true;
        }
        return false;
    }
}
