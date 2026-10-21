package net.methanium.veiled.client.navigation;

import java.util.*;
import java.util.concurrent.*;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.NavigationPathRenderer;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.map.PositionKind;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.navigation.*;
import net.methanium.veiled.network.payload.NavigationRoutePayload;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

/** Client-thread state, one bounded route worker, and interruption-aware detached searches. */
public final class ClientNavigationService {
    private record Destination(UUID match, MatchPhase phase, PositionKind kind, String dimension, double x, double y, double z, double radius) {}
    private static final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(1), task -> { var thread = new Thread(task, "Veiled-Client-Navigation"); thread.setDaemon(true); return thread; },
        new ThreadPoolExecutor.AbortPolicy());
    private static PreparedNavigationGraph graph;
    private static final NavigationSearchCache searchCache = new NavigationSearchCache();
    private static UUID match;
    private static String dimension;
    private static NavigationAccessSnapshot access = new NavigationAccessSnapshot(0, false, Set.of());
    private static final NavigationSearchController searches = new NavigationSearchController(worker,
        task -> Minecraft.getInstance().execute(task));
    private static Destination destination;
    private static NavigationRoute route = NavigationRoute.EMPTY;
    private static int nextWaypoint, tick, retryAt;
    private ClientNavigationService() {}
    public static boolean noRouteAvailable() { return searchCache.unreachable(); }
    static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(ClientNavigationService::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> { clear(); worker.shutdownNow(); });
    }
    static void install(UUID matchId, String level, PreparedNavigationGraph next) {
        invalidate(); graph = next; match = matchId; dimension = level;
    }
    static void access(NavigationAccessSnapshot next) {
        if (next.revision() <= access.revision()) return;
        access = next; invalidate();
    }
    public static void clear() {
        invalidate(); graph = null; match = null; dimension = null;
        access = new NavigationAccessSnapshot(0, false, Set.of());
    }
    private static void invalidate() {
        searches.cancel();
        searchCache.clear();
        destination = null; route = NavigationRoute.EMPTY; nextWaypoint = 0; retryAt = 0;
        NavigationPathRenderer.clear();
    }
    private static void tick(Minecraft client) {
        tick++;
        var view = ClientGameState.view();
        var target = view == null ? null : view.requiredPosition();
        if (graph == null || client.player == null || client.level == null || view == null || target == null
                || !view.matchId().equals(match) || !client.level.dimension().identifier().toString().equals(dimension)
                || !target.levelId().equals(dimension) || target.arrivalTicksRemaining() <= 0
                || !access.permitted() || !NavigationGuidancePolicy.active(target.kind(), view.phase())) {
            if (destination != null || searches.searching()) invalidate();
            return;
        }
        var position = client.player.position();
        var region = new PositionRegion(target.x(), target.y(), target.z(), 0, 0, target.radius());
        if (region.target().contains(position.x, position.y, position.z)) { if (destination != null) invalidate(); return; }
        var next = new Destination(match, view.phase(), target.kind(), dimension, target.x(), target.y(), target.z(), target.radius());
        boolean changed = !next.equals(destination);
        if (changed) { invalidate(); destination = next; }
        if (searches.searching() || tick < retryAt) return;
        var points = route.waypoints();
        while (nextWaypoint + 1 < points.size() && position.distanceToSqr(points.get(nextWaypoint + 1)) < .64) nextWaypoint++;
        boolean deviated = false;
        NavigationObstacles obstacles = null;
        if (!points.isEmpty() && tick % 10 == 0) {
            double distance = Double.POSITIVE_INFINITY;
            for (int i = nextWaypoint; i + 1 < Math.min(points.size(), nextWaypoint + 5); i++)
                distance = Math.min(distance, segmentDistance(position, points.get(i), points.get(i + 1)));
            deviated = distance > 2.25;
            obstacles = captureObstacles(client);
            if (!obstacles.allows(position, points.subList(Math.min(nextWaypoint + 1, points.size()), Math.min(points.size(), nextWaypoint + 4)))) {
                deviated = true;
                NavigationPathRenderer.clear();
            }
        }
        if (!changed && !points.isEmpty() && !deviated) {
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_ROUTE_CACHE_HITS, 1);
            return;
        }
        var immutableGraph = graph; var immutableAccess = access;
        var immutableObstacles = obstacles == null ? captureObstacles(client) : obstacles;
        int start = graph.spatialIndex().nearest(graph.graph(), position, immutableObstacles);
        var key = new NavigationSearchKey(match, graph.graph().revision(), access.revision(), target.kind(), region, start, immutableObstacles);
        if (searchCache.blocks(key, position)) {
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_UNREACHABLE_CACHE_HITS, 1);
            retryAt = tick + 20;
            return;
        }
        searchCache.clear();
        var requestDestination = destination;
        var phase = view.phase(); var matchId = match;
        searches.request(() -> new NavigationGraphPathfinder().search(immutableGraph, immutableAccess, position, region, immutableObstacles), completed -> {
            if (!requestDestination.equals(destination) || immutableGraph != graph || immutableAccess != access) return;
            searchCache.remember(key, position, completed);
            nextWaypoint = 0; retryAt = tick + 40;
            if (completed instanceof NavigationSearchResult.Found found) {
                route = found.route();
                NavigationPathRenderer.update(new NavigationRoutePayload(matchId, phase, target, route));
            } else {
                route = NavigationRoute.EMPTY; NavigationPathRenderer.clear();
            }
        }, failure -> {
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_SEARCH_FAILURES, 1);
            route = NavigationRoute.EMPTY; retryAt = tick + 40; NavigationPathRenderer.clear();
            net.methanium.veiled.Veiled.LOGGER.warn("Navigation search failed", failure);
        });
    }
    private static double segmentDistance(Vec3 point, Vec3 a, Vec3 b) {
        Vec3 delta = b.subtract(a);
        double fraction = delta.lengthSqr() == 0 ? 0 : Math.clamp(point.subtract(a).dot(delta) / delta.lengthSqr(), 0, 1);
        return point.distanceToSqr(a.add(delta.scale(fraction)));
    }
    private static NavigationObstacles captureObstacles(Minecraft client) {
        var center = client.player.blockPosition();
        var boxes = new ArrayList<net.minecraft.world.phys.AABB>();
        var context = net.minecraft.world.phys.shapes.CollisionContext.of(client.player);
        for (var pos : net.minecraft.core.BlockPos.betweenClosed(center.offset(-3, -2, -3), center.offset(3, 4, 3))) {
            if (!client.level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) continue;
            var state = client.level.getBlockState(pos);
            if (state.isAir()) continue;
            if (state.getBlock() instanceof net.minecraft.world.level.block.DoorBlock door && door.type().canOpenByHand())
                state = state.setValue(net.minecraft.world.level.block.DoorBlock.OPEN, true);
            if (!state.getFluidState().isEmpty() || state.is(net.minecraft.world.level.block.Blocks.FIRE)
                    || state.is(net.minecraft.world.level.block.Blocks.SOUL_FIRE) || state.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)
                    || state.is(net.minecraft.world.level.block.Blocks.CACTUS) || state.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW)) {
                boxes.add(new net.minecraft.world.phys.AABB(pos).expandTowards(0, .05, 0));
            } else for (var box : state.getCollisionShape(client.level, pos, context).toAabbs()) boxes.add(box.move(pos));
        }
        return new NavigationObstacles(boxes);
    }
}
