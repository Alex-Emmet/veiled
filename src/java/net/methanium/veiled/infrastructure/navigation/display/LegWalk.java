package net.methanium.veiled.infrastructure.navigation.display;

import static net.methanium.veiled.spatial.navigation.NavigationMovementProfile.BODY_HEIGHT;
import static net.methanium.veiled.spatial.navigation.NavigationMovementProfile.BODY_WIDTH;
import static net.methanium.veiled.spatial.navigation.NavigationMovementProfile.FOOT_SAMPLE_SPACING;

import java.util.Comparator;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBoundaryClearance;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSweep;
import net.methanium.veiled.infrastructure.navigation.geometry.WalkabilityEvaluator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Walks a player's body along one straight leg in its travel direction, one stride at a time. */
final class LegWalk {
    enum State { WALKING, CLEAR, BLOCKED }

    // Uneven ground within this height still counts as level.
    static final double LEVEL = .2;

    private final DisplayTerrain terrain;
    private final WalkabilityEvaluator walkability;
    private final Set<BlockPos> pathDoors;
    private final Vec3 from, to;
    private final double tolerance;
    private final int strides;
    private final boolean overhangs;
    private final int destinationSurroundings;
    private boolean supported;
    private int taken, surroundings;
    private Vec3 feet;
    private State state;

    LegWalk(DisplayTerrain terrain, Set<BlockPos> pathDoors, Vec3 from, Vec3 to, double tolerance, boolean endsAtDrop) {
        this.terrain = terrain;
        this.pathDoors = pathDoors;
        this.from = from;
        this.to = to;
        this.tolerance = tolerance;
        walkability = new WalkabilityEvaluator(terrain.world(), BODY_WIDTH, BODY_HEIGHT);
        strides = Math.max(1, (int) Math.ceil(Math.hypot(to.x - from.x, to.z - from.z) / FOOT_SAMPLE_SPACING));
        var start = walkability.landings(from.x, from.z, from.y - tolerance, from.y + tolerance).stream()
            .min(Comparator.comparingDouble(floor -> Math.abs(floor.y - from.y)));
        feet = start.orElse(from);
        supported = start.isPresent();
        overhangs = endsAtDrop && walkability.landings(to.x, to.z, to.y - LEVEL, to.y + LEVEL).isEmpty();
        surroundings = terrain.surroundings(from);
        destinationSurroundings = terrain.surroundings(to);
        state = NavigationBoundaryClearance.allows(terrain.boundary(), from, List.of(to)) ? State.WALKING : State.BLOCKED;
    }

    State state() { return state; }

    void stride() {
        var expected = from.lerp(to, ++taken / (double) strides);
        var stride = walkability.stride(feet, expected);
        // Height must follow the leg, so a shortcut cannot cross a trench, a bump or a drop the path avoided.
        if (follows(stride, expected)) supported = true;
        else stride = stepOff(expected);
        if (!follows(stride, expected) || entersOtherDoor(stride.getLast()) || grazes(stride.get(0), stride.get(1))
                || crossesThreshold(stride.getLast())) {
            state = State.BLOCKED;
            return;
        }
        feet = stride.getLast();
        if (taken == strides) state = surroundings == destinationSurroundings ? State.CLEAR : State.BLOCKED;
    }

    private boolean follows(List<Vec3> stride, Vec3 expected) {
        return !stride.isEmpty() && Math.abs(stride.getLast().y - expected.y) <= tolerance
            && (stride.getLast().y - feet.y) * Math.signum(to.y - from.y) >= -LEVEL;
    }

    // A path leaves an edge once the body is past it, so a leg that ends there has no floor under its last bit.
    private List<Vec3> stepOff(Vec3 expected) {
        if (!overhangs || !supported || Math.abs(feet.y - to.y) > LEVEL || expected.subtract(to).horizontalDistance() > BODY_WIDTH / 2)
            return List.of();
        var across = new Vec3(expected.x, feet.y, expected.z);
        return terrain.world().loaded(bodyBounds(feet).minmax(bodyBounds(across))) ? List.of(feet, across, across) : List.of();
    }

    // Strides are checked at their ends, which misses a corner clipped in between.
    private boolean grazes(Vec3 start, Vec3 end) {
        return !NavigationSweep.clearContinuous(start, end, terrain.world().collisions(bodyBounds(start).minmax(bodyBounds(end))),
            BODY_WIDTH, BODY_HEIGHT);
    }

    // Only a leg between inside and outside, or between water and dry ground, may cross a threshold, and only once.
    private boolean crossesThreshold(Vec3 position) {
        int next = terrain.surroundings(position);
        if (next == surroundings) return false;
        if (surroundings == destinationSurroundings || next != destinationSurroundings) return true;
        surroundings = next;
        return false;
    }

    private boolean entersOtherDoor(Vec3 position) {
        for (var cell : BlockPos.betweenClosed(bodyBounds(position)))
            if (terrain.doors().test(cell) && !pathDoors.contains(cell)) return true;
        return false;
    }

    static AABB bodyBounds(Vec3 feet) {
        double radius = BODY_WIDTH / 2;
        return new AABB(feet.x - radius, feet.y, feet.z - radius, feet.x + radius, feet.y + BODY_HEIGHT, feet.z + radius);
    }
}
