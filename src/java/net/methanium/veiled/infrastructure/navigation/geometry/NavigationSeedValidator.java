package net.methanium.veiled.infrastructure.navigation.geometry;

import net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class NavigationSeedValidator {
    public record Seed(List<Vec3> passage, List<BlockPos> portals, TraversalType traversal, double cost) {}

    public static final double RADIUS = 1.5;
    public static final double VERTICAL = .6;

    private final Vec3 origin;
    private final boolean climbing;
    private final NavigationSeedGeometry geometry;
    private final CompiledMovementPlan boundary;
    private final Set<BlockPos> blocked;
    private final WalkabilityEvaluator evaluator;

    public NavigationSeedValidator(Vec3 origin, boolean climbing, NavigationSeedGeometry geometry,
            CompiledMovementPlan boundary, Set<BlockPos> blocked) {
        this.origin = origin;
        this.climbing = climbing;
        this.geometry = geometry;
        this.boundary = boundary;
        this.blocked = Set.copyOf(blocked);
        evaluator = new WalkabilityEvaluator(geometry, WalkabilityEvaluator.STANDARD_BODY_WIDTH,
            WalkabilityEvaluator.STANDARD_BODY_HEIGHT);
    }

    public static List<NavigationPageId> candidatePages(Vec3 origin) {
        var pages = new ArrayList<NavigationPageId>();
        var min = NavigationPageId.containing(origin.add(-RADIUS, -VERTICAL, -RADIUS));
        var max = NavigationPageId.containing(origin.add(RADIUS, VERTICAL, RADIUS));
        for (int x = min.x(); x <= max.x(); x++) {
            for (int z = min.z(); z <= max.z(); z++) {
                for (int y = min.y(); y <= max.y(); y++) pages.add(NavigationPageId.at(x, y, z));
            }
        }
        return pages;
    }

    public Seed to(Vec3 point) {
        if (point.distanceToSqr(origin) > RADIUS * RADIUS || Math.abs(point.y - origin.y) > VERTICAL) return null;
        List<Vec3> passage;
        if (origin.equals(point)) {
            if (!(climbing ? evaluator.climbing(origin) : evaluator.standing(origin))) return null;
            passage = List.of();
        } else {
            passage = (climbing ? evaluator.climb(origin, point) : evaluator.walk(origin, point)).orElse(null);
        }
        return validate(passage, climbing ? TraversalType.CLIMB : TraversalType.WALK);
    }

    public boolean canRejoinTraversal(Vec3 point) {
        return point.distanceToSqr(origin) <= RADIUS * RADIUS && validate(List.of(point), TraversalType.JUMP) != null;
    }

    public boolean allowsPassage(Vec3 from, List<Vec3> passage) {
        return allowedPortals(from, passage) != null;
    }

    public boolean allowsObservedMovement(Vec3 from, Vec3 to) {
        return NavigationBoundaryClearance.allows(boundary, from, List.of(to))
            && NavigationSweep.clearContinuous(from, to, geometry.obstacles().boxes(),
                NavigationMovementProfile.BODY_WIDTH, NavigationMovementProfile.BODY_HEIGHT)
            && collectPortals(from, to, new LinkedHashSet<>(), true);
    }

    private Seed validate(List<Vec3> passage, TraversalType traversal) {
        if (passage == null) return null;
        var portals = allowedPortals(origin, passage);
        if (portals == null) return null;
        double cost = passage.isEmpty() ? 0 : traversal.passageCost(origin, passage);
        return new Seed(passage, List.copyOf(portals), traversal, cost);
    }

    private Set<BlockPos> allowedPortals(Vec3 from, List<Vec3> passage) {
        if (!geometry.obstacles().allows(from, passage) || !NavigationBoundaryClearance.allows(boundary, from, passage))
            return null;
        var portals = new LinkedHashSet<BlockPos>();
        if (passage.isEmpty() && !collectPortals(from, from, portals, false)) return null;
        for (var next : passage) {
            if (!collectPortals(from, next, portals, false)) return null;
            from = next;
        }
        return portals;
    }

    private boolean collectPortals(Vec3 from, Vec3 to, Set<BlockPos> portals, boolean continuous) {
        double halfWidth = NavigationMovementProfile.BODY_WIDTH / 2;
        var envelope = new AABB(from, to).inflate(halfWidth, 0, halfWidth)
            .expandTowards(0, NavigationMovementProfile.BODY_HEIGHT, 0);
        var impacts = new ArrayList<AABB>();
        for (var pos : BlockPos.betweenClosed(BlockPos.containing(envelope.minX, envelope.minY, envelope.minZ),
                BlockPos.containing(envelope.maxX, envelope.maxY, envelope.maxZ))) {
            if (blocked.contains(pos)) impacts.add(new AABB(pos));
            if (geometry.portalCells().contains(pos)) portals.add(pos.immutable());
        }
        return continuous ? NavigationSweep.clearContinuous(from, to, impacts,
            NavigationMovementProfile.BODY_WIDTH, NavigationMovementProfile.BODY_HEIGHT)
            : NavigationSweep.clear(from, to, impacts, NavigationMovementProfile.BODY_WIDTH, NavigationMovementProfile.BODY_HEIGHT);
    }
}
