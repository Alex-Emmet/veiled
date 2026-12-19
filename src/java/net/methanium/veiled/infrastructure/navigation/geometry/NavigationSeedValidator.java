package net.methanium.veiled.infrastructure.navigation.geometry;

import net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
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

    public static List<ShardedNavigationPage.Key> candidateSeedPages(Vec3 origin, boolean climbing) {
        var pages = new ArrayList<ShardedNavigationPage.Key>();
        for (int x = seedCell(origin.x - RADIUS); x <= seedCell(origin.x + RADIUS); x++) {
            for (int z = seedCell(origin.z - RADIUS); z <= seedCell(origin.z + RADIUS); z++) {
                for (int y = seedCell(origin.y - VERTICAL); y <= seedCell(origin.y + VERTICAL); y++) {
                    var coordinate = NavigationPageId.at(x >> 1, y >> 1, z >> 1);
                    pages.add(ShardedNavigationPage.Key.seeds(coordinate, ShardedNavigationPage.seedBucket(x, y, z, climbing), 0));
                }
            }
        }
        return pages;
    }

    private static int seedCell(double coordinate) { return (int) Math.floor(coordinate / ShardedNavigationPage.SEED_CELL_SIZE); }

    public Seed to(Vec3 point) {
        if (point.distanceToSqr(origin) > RADIUS * RADIUS || Math.abs(point.y - origin.y) > VERTICAL) return null;
        List<Vec3> passage;
        if (origin.equals(point)) {
            if (!(climbing ? evaluator.climbing(origin) : evaluator.standing(origin))) return null;
            passage = List.of();
        } else {
            passage = (climbing ? evaluator.climb(origin, point) : evaluator.walk(origin, point)).orElse(null);
        }
        return validate(passage, climbing ? TraversalType.CLIMB : TraversalType.WALK, false);
    }

    public Seed walk(Vec3 point, double radius) {
        if (climbing || point.distanceToSqr(origin) > radius * radius) return null;
        if (origin.equals(point)) return observed(origin, point) ? to(point) : null;
        return validate(evaluator.walk(origin, point).orElse(null), TraversalType.WALK, true);
    }

    public boolean canRejoinTraversal(Vec3 point) {
        return point.distanceToSqr(origin) <= RADIUS * RADIUS && validate(List.of(point), TraversalType.JUMP, false) != null;
    }

    public boolean allowsPassage(Vec3 from, List<Vec3> passage) {
        return allowedPortals(from, passage, false) != null;
    }

    public boolean allowsObservedMovement(Vec3 from, Vec3 to) {
        return NavigationBoundaryClearance.allows(boundary, from, List.of(to))
            && NavigationSweep.clearContinuous(from, to, geometry.obstacles(),
                NavigationMovementProfile.BODY_WIDTH, NavigationMovementProfile.BODY_HEIGHT)
            && collectPortals(from, to, new LinkedHashSet<>(), true);
    }

    private Seed validate(List<Vec3> passage, TraversalType traversal, boolean continuous) {
        if (passage == null) return null;
        var portals = allowedPortals(origin, passage, continuous);
        if (portals == null) return null;
        double cost = passage.isEmpty() ? 0 : traversal.passageCost(origin, passage);
        return new Seed(passage, List.copyOf(portals), traversal, cost);
    }

    private Set<BlockPos> allowedPortals(Vec3 from, List<Vec3> passage, boolean continuous) {
        if (!NavigationBoundaryClearance.allows(boundary, from, passage)
                || !continuous && !geometry.obstacles().allows(from, passage))
            return null;
        var portals = new LinkedHashSet<BlockPos>();
        if (passage.isEmpty() && !collectPortals(from, from, portals, continuous)) return null;
        for (var next : passage) {
            if (continuous && (!observed(from, next) || !NavigationSweep.clearContinuous(from, next, geometry.obstacles(),
                    NavigationMovementProfile.BODY_WIDTH, NavigationMovementProfile.BODY_HEIGHT))
                    || !collectPortals(from, next, portals, continuous)) return null;
            from = next;
        }
        return portals;
    }

    private boolean observed(Vec3 from, Vec3 to) {
        var shapes = geometry.observedShapes();
        if (shapes.isEmpty()) return true;
        double radius = NavigationMovementProfile.BODY_WIDTH / 2;
        var swept = new AABB(from, to).inflate(radius, 0, radius)
            .expandTowards(0, -.05, 0).expandTowards(0, NavigationMovementProfile.BODY_HEIGHT, 0);
        for (var cell : BlockPos.betweenClosed(BlockPos.containing(swept.minX, swept.minY, swept.minZ),
                BlockPos.containing(swept.maxX, swept.maxY, swept.maxZ))) {
            if (!shapes.containsKey(cell.asLong())) return false;
        }
        return true;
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
