package net.methanium.veiled.infrastructure.navigation.path;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSweep;
import net.methanium.veiled.infrastructure.navigation.geometry.WalkabilityEvaluator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class ConnectorSeeds {
    record Seed(List<Vec3> passage, List<BlockPos> portals) {}

    static final double RADIUS = 1.5;
    static final double VERTICAL = .6;

    private final PathSearchContext context;
    private final WalkabilityEvaluator evaluator;

    ConnectorSeeds(PathSearchContext context) {
        this.context = context;
        evaluator = new WalkabilityEvaluator(context.seedGeometry(), WalkabilityEvaluator.STANDARD_BODY_WIDTH,
            WalkabilityEvaluator.STANDARD_BODY_HEIGHT);
    }

    Seed to(Vec3 point) {
        var origin = context.origin();
        if (point.distanceToSqr(origin) > RADIUS * RADIUS || Math.abs(point.y - origin.y) > VERTICAL) return null;
        var passage = origin.equals(point) ? List.<Vec3>of()
            : (context.climbing() ? evaluator.climb(origin, point) : evaluator.walk(origin, point)).orElse(null);
        if (passage == null || !context.allows(origin, passage, List.of())) return null;
        var portals = new LinkedHashSet<BlockPos>();
        var from = origin;
        if (passage.isEmpty() && !collectPortals(origin, origin, portals)) return null;
        for (var next : passage) {
            if (!collectPortals(from, next, portals)) return null;
            from = next;
        }
        return new Seed(passage, List.copyOf(portals));
    }

    private boolean collectPortals(Vec3 from, Vec3 to, Set<BlockPos> portals) {
        var envelope = new AABB(from, to).inflate(.3, 0, .3).expandTowards(0, 1.8, 0);
        var impacts = new ArrayList<AABB>();
        for (var pos : BlockPos.betweenClosed(BlockPos.containing(envelope.minX, envelope.minY, envelope.minZ),
                BlockPos.containing(envelope.maxX, envelope.maxY, envelope.maxZ))) {
            if (context.blocked().contains(pos)) impacts.add(new AABB(pos));
            if (context.seedGeometry().portalCells().contains(pos)) portals.add(pos.immutable());
        }
        return NavigationSweep.clear(from, to, impacts, .6, 1.8);
    }
}
