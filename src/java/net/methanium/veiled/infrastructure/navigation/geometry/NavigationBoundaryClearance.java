package net.methanium.veiled.infrastructure.navigation.geometry;

import java.util.List;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.position.boundary.*;
import net.minecraft.world.phys.Vec3;

public final class NavigationBoundaryClearance {
    private NavigationBoundaryClearance() {}

    public static CompiledMovementPlan compile(PlayArea area) {
        return compile(area, BoundaryGeometryContract.V1);
    }

    public static CompiledMovementPlan compile(PlayArea area, BoundaryGeometryContract contract) {
        return BoundaryCompiler.compileSnapshot(new BoundarySnapshot(List.of(
            new BoundaryVolume("map", BoundaryReason.MAP, area, new VerticalPolicy.Unbounded())), contract));
    }

    public static BoundaryBox body(double x, double z) {
        double radius = WalkabilityEvaluator.STANDARD_BODY_WIDTH / 2;
        return new BoundaryBox(x - radius, z - radius, x + radius, z + radius);
    }

    public static boolean allows(CompiledMovementPlan plan, Vec3 from, List<Vec3> passage) {
        if (plan == null || plan.volumes().isEmpty()) return true;
        if (!plan.contains(body(from.x, from.z))) return false;
        for (var to : passage) {
            if (!plan.canTraverse(body(from.x, from.z), new BoundaryVector(to.x - from.x, to.z - from.z))) return false;
            from = to;
        }
        return true;
    }
}
