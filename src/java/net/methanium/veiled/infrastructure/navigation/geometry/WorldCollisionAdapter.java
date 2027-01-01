package net.methanium.veiled.infrastructure.navigation.geometry;

import java.util.List;
import net.methanium.veiled.spatial.navigation.NavigationMovementProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public interface WorldCollisionAdapter {
    boolean loaded(AABB bounds);
    List<AABB> collisions(AABB bounds);
    default boolean safeSupport(AABB bounds) { return true; }
    /** Navigation treats the entire ladder block as a climbable volume. */
    default boolean climbable(Vec3 feet) { return false; }
    /** Whether this block holds water shallow enough to wade through. */
    default boolean water(BlockPos pos) { return false; }
    /** Whether a body standing here has its feet in shallow water. */
    default boolean wading(Vec3 feet) {
        double radius = NavigationMovementProfile.BODY_WIDTH / 2;
        for (var pos : BlockPos.betweenClosed(new AABB(feet.x - radius, feet.y + .001, feet.z - radius,
                feet.x + radius, feet.y + .002, feet.z + radius))) if (water(pos)) return true;
        return false;
    }
    /** Fences and walls reach into the block above them. */
    static Iterable<BlockPos> collisionCells(AABB bounds) { return BlockPos.betweenClosed(bounds.expandTowards(0, -1, 0)); }
}
