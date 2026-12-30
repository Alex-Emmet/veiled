package net.methanium.veiled.infrastructure.navigation.display;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import net.methanium.veiled.infrastructure.navigation.geometry.WorldCollisionAdapter;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** What a shortcut is checked against. A null boundary is unbounded, and no shortcut enters an avoided area. */
public record DisplayTerrain(WorldCollisionAdapter world, Predicate<BlockPos> doors, CompiledMovementPlan boundary,
        List<AABB> avoided) {
    // Enough for a stair to leave the straight line between its ends.
    private static final double WALK_TOLERANCE = .8;

    public DisplayTerrain {
        Objects.requireNonNull(world);
        Objects.requireNonNull(doors);
        avoided = List.copyOf(avoided);
    }

    /** Whether a player can walk straight between two points without passing a door. */
    public boolean walkable(Vec3 from, Vec3 to) {
        var walk = new LegWalk(this, Set.of(), from, to, WALK_TOLERANCE);
        while (walk.state() == LegWalk.State.WALKING) walk.stride();
        return walk.state() == LegWalk.State.CLEAR;
    }
}
