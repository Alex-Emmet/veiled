package net.methanium.veiled.infrastructure.navigation.geometry;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.List;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public interface WorldCollisionAdapter {
    boolean loaded(AABB bounds);
    List<AABB> collisions(AABB bounds);
    /** Directed passage queries may account for doors opened from the approach side. */
    default List<AABB> collisions(AABB bounds, Vec3 from, Vec3 to) { return collisions(bounds); }
    default boolean safeSupport(AABB bounds) { return true; }
    /** Navigation treats the entire ladder block as a climbable volume. */
    default boolean climbable(Vec3 feet) { return false; }
}
