package net.methanium.veiled.client.navigation;

import java.util.List;
import java.util.Set;
import net.methanium.veiled.client.boundary.ClientBoundaryState;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBlockPolicy;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedValidator;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRouteProgress;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class ClientRouteConnectors {
    private ClientRouteConnectors() {}

    static int firstBlockedSegment(ClientRoutePlayback playback, NavigationSeedGeometry geometry) {
        var obstacles = geometry.obstacles();
        var from = playback.progress.pointOn(playback.route);
        int segment = playback.progress.segmentIndex();
        for (var to : localWaypoints(playback.route, playback.progress)) {
            if (!obstacles.allows(from, List.of(to))) return segment;
            from = to;
            segment++;
        }
        return -1;
    }

    private static List<Vec3> localWaypoints(NavigationRoute candidateRoute, NavigationRouteProgress candidateProgress) {
        var points = candidateRoute.waypoints();
        int start = Math.min(candidateProgress.segmentIndex() + 1, points.size());
        return points.subList(start, Math.min(start + 3, points.size()));
    }

    static boolean clear(Minecraft client, NavigationRoute candidate, NavigationRouteProgress projection, Vec3 position,
            String dimension, Set<BlockPos> blocked, NavigationSeedGeometry seed) {
        var join = projection.pointOn(candidate);
        var movement = ClientBoundaryState.collisionPlan(ClientSpatialState.context(), dimension);
        var local = localWaypoints(candidate, projection);
        var validator = connectorValidator(client, position, seed, movement, blocked);
        int segment = projection.segmentIndex();
        boolean elevated = !candidate.segments().isEmpty() && (candidate.segments().get(segment) != TraversalType.WALK
            || candidate.segmentVector(segment).y != 0);
        return (validator.to(join) != null || elevated && validator.canRejoinTraversal(join))
            && validator.allowsPassage(join, local);
    }

    static void update(Minecraft client, ClientRoutePlayback playback, Vec3 position, String dimension, Set<BlockPos> blocked,
            java.util.function.Supplier<NavigationSeedGeometry> geometry) {
        var points = playback.route.waypoints();
        int segment = playback.progress.segmentIndex();
        double fraction = playback.progress.fraction();
        var node = points.get(Math.min(segment + 1, points.size() - 1));
        var join = playback.progress.pointOn(playback.route);
        NavigationPathRenderer.connector(null);
        if (!playback.route.segments().isEmpty() && playback.route.segments().get(segment) == TraversalType.JUMP) return;
        if (position.distanceToSqr(join) < 1e-8) return;

        var movement = ClientBoundaryState.collisionPlan(ClientSpatialState.context(), dimension);
        var validator = connectorValidator(client, position, geometry.get(), movement, blocked);
        var direct = validator.to(node);
        if (direct != null) {
            NavigationPathRenderer.connector(new NavigationPathRenderer.Connector(position, direct.passage(), 1));
        } else {
            var rejoin = validator.to(join);
            if (rejoin != null)
                NavigationPathRenderer.connector(new NavigationPathRenderer.Connector(position, rejoin.passage(), fraction));
        }
    }

    static void updateGuided(ClientGuidedProgress guided, ClientRoutePlayback playback, Vec3 position,
            ClientGuidedMovement movement) {
        var passage = guided.displayConnector(movement);
        NavigationPathRenderer.connector(passage.isEmpty() ? null
            : new NavigationPathRenderer.Connector(position, passage, playback.progress.fraction()));
    }

    private static NavigationSeedValidator connectorValidator(Minecraft client, Vec3 position, NavigationSeedGeometry seed,
            CompiledMovementPlan movement, Set<BlockPos> blocked) {
        return new NavigationSeedValidator(position, climbing(client), seed, movement, blocked);
    }

    static boolean climbing(Minecraft client) {
        var feet = client.player.blockPosition();
        var level = client.level;
        return client.player.onClimbable() || NavigationBlockPolicy.climbable(level.getBlockState(feet),
            level.getBlockState(feet.below()));
    }
}
