package net.methanium.veiled.infrastructure.navigation.display;

import static net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile.BODY_HEIGHT;
import static net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile.BODY_WIDTH;
import static net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile.FOOT_SAMPLE_SPACING;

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
    private int taken;
    private Vec3 feet;
    private State state;

    LegWalk(DisplayTerrain terrain, Set<BlockPos> pathDoors, Vec3 from, Vec3 to, double tolerance) {
        this.terrain = terrain;
        this.pathDoors = pathDoors;
        this.from = from;
        this.to = to;
        this.tolerance = tolerance;
        walkability = new WalkabilityEvaluator(terrain.world(), BODY_WIDTH, BODY_HEIGHT);
        strides = Math.max(1, (int) Math.ceil(Math.hypot(to.x - from.x, to.z - from.z) / FOOT_SAMPLE_SPACING));
        feet = walkability.landings(from.x, from.z, from.y - tolerance, from.y + tolerance).stream()
            .min(Comparator.comparingDouble(floor -> Math.abs(floor.y - from.y))).orElse(from);
        state = NavigationBoundaryClearance.allows(terrain.boundary(), from, List.of(to))
            && NavigationSweep.clearContinuous(from, to, terrain.avoided(), BODY_WIDTH, BODY_HEIGHT) ? State.WALKING : State.BLOCKED;
    }

    State state() { return state; }

    void stride() {
        var expected = from.lerp(to, ++taken / (double) strides);
        var stride = walkability.stride(feet, expected, from, to);
        var next = stride.isEmpty() ? null : stride.getLast();
        // Height must follow the leg, so a shortcut cannot cross a trench, a bump or a drop the path avoided.
        if (next == null || Math.abs(next.y - expected.y) > tolerance
                || (next.y - feet.y) * Math.signum(to.y - from.y) < -LEVEL || entersOtherDoor(next) || entersAvoidedArea(stride)) {
            state = State.BLOCKED;
            return;
        }
        feet = next;
        if (taken == strides) state = State.CLEAR;
    }

    private boolean entersAvoidedArea(List<Vec3> stride) {
        var previous = feet;
        for (var point : stride) {
            if (!NavigationSweep.clearContinuous(previous, point, terrain.avoided(), BODY_WIDTH, BODY_HEIGHT)) return true;
            previous = point;
        }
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
