package net.methanium.veiled.infrastructure.navigation.path;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBoundaryClearance;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

record PathSearchContext(Vec3 origin, boolean climbing, Set<BlockPos> blocked,
        NavigationSeedGeometry seedGeometry, CompiledMovementPlan boundary) {
    PathSearchContext {
        blocked = Set.copyOf(blocked);
    }

    boolean allows(Vec3 from, List<Vec3> passage, List<BlockPos> portals) {
        return Collections.disjoint(blocked, portals) && seedGeometry.obstacles().allows(from, passage)
            && NavigationBoundaryClearance.allows(boundary, from, passage);
    }
}
