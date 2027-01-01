package net.methanium.veiled.infrastructure.navigation.display;

import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import net.methanium.veiled.infrastructure.navigation.geometry.WorldCollisionAdapter;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** What a shortcut is checked against. A null boundary is unbounded, and no shortcut passes through a house or water. */
public record DisplayTerrain(WorldCollisionAdapter world, Predicate<BlockPos> doors, CompiledMovementPlan boundary,
        Predicate<Vec3> house) {
    // Enough for a stair to leave the straight line between its ends.
    static final double WALK_TOLERANCE = .8;

    public DisplayTerrain {
        Objects.requireNonNull(world);
        Objects.requireNonNull(doors);
        Objects.requireNonNull(house);
    }

    /** Differs between a house, shallow water and everything else. A shortcut must not pass through another surrounding. */
    int surroundings(Vec3 feet) { return (house.test(feet) ? 1 : 0) | (world.wading(feet) ? 2 : 0); }

    /** Whether a player can walk straight between two points without passing a door. */
    public boolean walkable(Vec3 from, Vec3 to) {
        var walk = new LegWalk(this, Set.of(), from, to, WALK_TOLERANCE, false);
        while (walk.state() == LegWalk.State.WALKING) walk.stride();
        return walk.state() == LegWalk.State.CLEAR;
    }
}
