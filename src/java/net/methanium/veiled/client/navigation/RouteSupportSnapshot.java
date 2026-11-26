package net.methanium.veiled.client.navigation;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

record RouteSupportSnapshot(NavigationRoute route, List<Support> support) {
    private static final int MAX_SAMPLES = 128;

    enum Support {
        SAMPLED_UP, ASSUMED_UP, UNSUPPORTED;

        boolean usesWorldUp() { return this != UNSUPPORTED; }
    }

    RouteSupportSnapshot {
        support = List.copyOf(support);
        if (support.size() != route.segments().size()) throw new IllegalArgumentException("Invalid route support sample count");
    }

    static RouteSupportSnapshot approximate(NavigationRoute route) {
        return capture(null, route, null, 0);
    }

    static RouteSupportSnapshot capture(ClientLevel level, NavigationRoute route, RouteSupportSnapshot prior, long overlapOffset) {
        var supports = new ArrayList<Support>(route.segments().size());
        int remaining = MAX_SAMPLES;
        for (int i = 0; i < route.segments().size(); i++) {
            var type = route.segments().get(i);
            var a = route.waypoints().get(i);
            var b = route.waypoints().get(i + 1);
            long previous = overlapOffset + i;
            if (prior != null && previous >= 0 && previous < prior.support.size() && prior.route.segments().get((int) previous) == type
                    && prior.route.waypoints().get((int) previous).equals(a) && prior.route.waypoints().get((int) previous + 1).equals(b)) {
                supports.add(prior.support.get((int) previous));
                continue;
            }

            boolean steep = Math.abs(b.y - a.y) > 2 * Math.hypot(b.x - a.x, b.z - a.z);
            var support = type == TraversalType.WALK && !steep ? Support.ASSUMED_UP : Support.UNSUPPORTED;
            if (level != null && support == Support.ASSUMED_UP && remaining > 0) {
                var midpoint = a.lerp(b, .5);
                var pos = BlockPos.containing(midpoint);
                if (level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) {
                    support = sample(level, midpoint);
                    remaining--;
                }
            }
            supports.add(support);
        }
        return new RouteSupportSnapshot(route, supports);
    }

    private static Support sample(ClientLevel level, Vec3 point) {
        var hit = level.clip(new ClipContext(point.add(0, .125, 0), point.add(0, -.2, 0),
            ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
        // Vanilla collision boxes provide horizontal top faces as walk support planes.
        return hit.getType() == HitResult.Type.BLOCK && !hit.isInside() && hit.getDirection() == Direction.UP
            ? Support.SAMPLED_UP : Support.UNSUPPORTED;
    }
}
