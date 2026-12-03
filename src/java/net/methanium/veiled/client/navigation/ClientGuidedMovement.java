package net.methanium.veiled.client.navigation;

import java.util.List;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationMovementProfile;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedValidator;
import net.methanium.veiled.infrastructure.navigation.geometry.WalkabilityEvaluator;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.path.AuthoredJourneyCursor;
import net.methanium.veiled.infrastructure.navigation.path.AuthoredJourneyCursor.Verification;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationAccessSnapshot;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class ClientGuidedMovement implements AuthoredJourneyCursor.Movement {
    private final NavigationSeedGeometry observed;
    private final CompiledMovementPlan boundary;
    private final NavigationAccessSnapshot access;
    private final NavigationSeedValidator validator;
    private final WalkabilityEvaluator walkability;

    ClientGuidedMovement(NavigationSeedGeometry observed, CompiledMovementPlan boundary, NavigationAccessSnapshot access) {
        this.observed = observed;
        this.boundary = boundary;
        this.access = access;
        validator = new NavigationSeedValidator(Vec3.ZERO, false, observed, boundary, access.blockedPositions());
        walkability = new WalkabilityEvaluator(observed, NavigationMovementProfile.BODY_WIDTH, NavigationMovementProfile.BODY_HEIGHT);
    }

    List<Vec3> displayConnector(AuthoredJourneyCursor cursor) {
        return cursor.displayConnector(observed, boundary, access.blockedPositions(), this);
    }

    @Override public Verification verify(Vec3 from, Vec3 to, TraversalType traversal, List<BlockPos> portals,
            boolean supportedEnd, Vec3 landing) {
        if (!access.permitted() || portals.stream().anyMatch(access.blockedPositions()::contains)) return Verification.BLOCKED;

        double radius = NavigationMovementProfile.BODY_WIDTH / 2;
        var swept = new AABB(from, to).inflate(radius, 0, radius).expandTowards(0, NavigationMovementProfile.BODY_HEIGHT, 0)
            .expandTowards(0, -.05, 0);
        var minimum = BlockPos.containing(swept.minX, swept.minY, swept.minZ);
        var maximum = BlockPos.containing(swept.maxX, swept.maxY, swept.maxZ);
        for (var cell : BlockPos.betweenClosed(minimum, maximum)) {
            if (!observed.observedShapes().containsKey(cell.asLong())) return Verification.PENDING;
        }

        if (!validator.allowsObservedMovement(from, to)
                || traversal == TraversalType.CLIMB && !walkability.climbSegment(from, to)
                || supportedEnd && (landing == null ? !walkability.standing(to) : !walkability.standingOn(to, landing.y)))
            return Verification.BLOCKED;
        return Verification.PERMITTED;
    }
}
