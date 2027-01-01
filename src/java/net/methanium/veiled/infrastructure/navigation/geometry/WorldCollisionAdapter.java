package net.methanium.veiled.infrastructure.navigation.geometry;

import java.util.List;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public interface WorldCollisionAdapter {
    boolean loaded(AABB bounds);
    List<AABB> collisions(AABB bounds);
    default boolean safeSupport(AABB bounds) { return true; }
    /** Navigation treats the entire ladder block as a climbable volume. */
    default boolean climbable(Vec3 feet) { return false; }
}
