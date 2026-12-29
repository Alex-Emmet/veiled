package net.methanium.veiled.client.navigation;

import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.boundary.ClientBoundaryState;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;

import java.util.*;
import java.util.concurrent.*;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.navigation.NavigationPathRenderer;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationRoutePayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

/** Client-thread state, one bounded route worker, and interruption-aware detached searches. */
public final class ClientNavigationService {
    private record Destination(UUID context, long sequence, String dimension, net.methanium.veiled.spatial.GuidanceTarget target,
            long boundaryGeneration, BoundaryGeometryContract boundaryContract) {}
    private static final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(2), task -> { var thread = new Thread(task, "Veiled-Client-Navigation"); thread.setDaemon(true); return thread; },
        new ThreadPoolExecutor.AbortPolicy());
    private static PreparedNavigationGraph graph;
    private static ClientPagedNavigation paged;
    private record Retirement(ClientPagedNavigation owner, CompletableFuture<Void> settled) {}
    private static final java.util.concurrent.ConcurrentLinkedQueue<Retirement> retiredPaged = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private static boolean stopping;
    private static CompletableFuture<Void> shutdown;
    private static LoadedNavigationArtifact graphLease;
    private static ClientNavigationObstacleTracker obstacleTracker;
    private static final NavigationSearchCache searchCache = new NavigationSearchCache();
    private record PlannerState(long epoch, Destination destination, DStarLitePlanner planner,
            NavigationAccessSnapshot access, LoadedNavigationArtifact lease, NavigationAccounting.Charge scratch,
            ClientNavigationObstacleTracker.Update observation) {}
    private static final java.util.concurrent.atomic.AtomicLong plannerEpoch = new java.util.concurrent.atomic.AtomicLong();
    // Read and written only by the navigation worker.
    private static PlannerState plannerState;
    private static final java.util.concurrent.atomic.AtomicBoolean plannerCleanupQueued = new java.util.concurrent.atomic.AtomicBoolean();
    private static final NavigationRouteProgress progress = new NavigationRouteProgress();
    private static UUID match;
    private static long contextSequence;
    private static String dimension;
    private static NavigationAccessSnapshot access = new NavigationAccessSnapshot(0, false, Set.of());
    private static final NavigationSearchController searches = new NavigationSearchController(worker,
        task -> Minecraft.getInstance().execute(task));
    private static Destination destination;
    private static NavigationRoute route = NavigationRoute.EMPTY;
    private static NavigationRoutePlan routePlan;
    private static long routeGeneration;
    private static int nextWaypoint, tick, retryAt;
    private static boolean accessDirty;
    private ClientNavigationService() {}
    public enum Status { NONE, FINDING, LOADING, REROUTING, CONTINUING, NO_LEGAL_JOIN, BLOCKED, UNREACHABLE, UNAVAILABLE, ASCEND, DESCEND }

    public static Status status() {
        if (paged != null) return paged.status();
        var assets = NavigationGraphReceiver.status();
        if (assets != Status.NONE) return assets;
        if (searchCache.unavailable()) return Status.UNREACHABLE;
        return route.waypoints().isEmpty() && searches.searching() ? Status.FINDING : Status.NONE;
    }

    // The newest paged request's diagnostics, for test harnesses; null without paged navigation or before its first request.
    public static NavigationRequestDiagnostics lastRequestDiagnostics() { return paged == null ? null : paged.requestDiagnostics(); }

    public static NavigationGraphReceiver.Failure assetFailure() { return NavigationGraphReceiver.failure(); }
    static long nextRouteGeneration() { return ++routeGeneration; }
    static void register() {
        ClientNavigationObservation.Region.register();
        ClientTickEvents.END_CLIENT_TICK.register(ClientNavigationService::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> shutdown());
    }

    public static void geometryChanged(ClientLevel level, BlockPos pos) {
        ClientNavigationObservation.Region.blockChanged(level, pos);
        if (paged != null) paged.presentation.display.geometryChanged(level, pos);
    }

    static void chunkGeometryChanged(ClientLevel level, ChunkPos pos) {
        if (paged != null) paged.presentation.display.chunkChanged(level, pos);
    }
    static int portalCount() { return graph == null ? 0 : graph.graph().portals().size(); }
    static void installPaged(NavigationManifestPayload manifest, ClientNavigationPages pages, NavigationAccounting accounting) {
        if (stopping) return;
        paged = new ClientPagedNavigation(manifest, pages, worker, accounting);
    }

    static void assetsReady(Minecraft client, ClientNavigationPages pages) {
        if (!stopping && paged != null) paged.assetsReady(client, pages);
    }

    static void suspendPagedAccess() { if (paged != null) paged.suspendAccess(); }

    static void install(UUID matchId, long sequence, String level, LoadedNavigationArtifact next) {
        if (stopping) { next.close(); return; }
        invalidate();
        if (graphLease != null) graphLease.close();
        graphLease = next;
        graph = next.prepared();
        obstacleTracker = new ClientNavigationObstacleTracker(); match = matchId; dimension = level;
        contextSequence = sequence;
    }
    static void access(NavigationAccessSnapshot next) {
        if (paged != null) {
            paged.access(next);
            return;
        }
        if (next.revision() <= access.revision()) return;
        access = next;
        accessDirty = true;
        if (!next.permitted()) { route = NavigationRoute.EMPTY; routePlan = null; NavigationPathRenderer.clear(); }
        else if (routePlan != null && routePlan.edges().stream().anyMatch(edge -> !next.allows(edge))) {
            route = NavigationRoute.EMPTY; routePlan = null; NavigationPathRenderer.clear();
        }
    }
    public static void clear() {
        if (paged != null) {
            var retired = new Retirement(paged, paged.retire());
            retiredPaged.add(retired);
            retired.settled().whenComplete((ignored, failure) -> {
                if (failure == null) retiredPaged.remove(retired);
            });
        }
        paged = null;
        invalidate();
        if (graphLease != null) graphLease.close();
        graphLease = null;
        graph = null; obstacleTracker = null; match = null; dimension = null;
        access = new NavigationAccessSnapshot(0, false, Set.of());
    }
    static CompletableFuture<Void> retiredPlanners() {
        return CompletableFuture.allOf(retiredPaged.stream().map(Retirement::settled).toArray(CompletableFuture[]::new));
    }

    public static CompletableFuture<Void> shutdown() {
        if (shutdown != null) return shutdown.copy();
        stopping = true;
        ClientNavigationRetirement.stopAdmission();
        clear();
        var searchesSettled = searches.retire();
        var legacy = searchesSettled.handle((ignored, failure) -> null).thenRunAsync(ClientNavigationService::clearPlanner, worker);
        var pagedSettled = retiredPlanners();
        var planners = CompletableFuture.allOf(searchesSettled, legacy, pagedSettled);
        var artifacts = NavigationGraphReceiver.shutdown(planners);
        ClientNavigationRetirement.drainAfter(CompletableFuture.allOf(planners, artifacts));
        var surfaces = NavigationSurfaceRenderer.shutdown();
        shutdown = CompletableFuture.allOf(planners, artifacts, surfaces);
        CompletableFuture.allOf(searchesSettled.handle((ignored, failure) -> null), legacy.handle((ignored, failure) -> null),
            pagedSettled.handle((ignored, failure) -> null)).whenComplete((ignored, failure) -> worker.shutdown());
        shutdown.whenComplete((ignored, failure) -> {
            if (failure != null) net.methanium.veiled.Veiled.LOGGER.warn("Client navigation shutdown has unresolved disposal", failure);
        });
        return shutdown.copy();
    }

    public static void positionCorrected() {
        if (paged != null) paged.motionDiscontinuity();
    }

    public static void boundaryChanged() {
        if (paged != null) paged.invalidate();
        invalidate();
    }
    private static void invalidate() {
        searches.cancel();
        searchCache.clear();
        destination = null; route = NavigationRoute.EMPTY; routePlan = null; nextWaypoint = 0; retryAt = 0;
        plannerEpoch.incrementAndGet();
        if (!stopping && graphLease != null && plannerCleanupQueued.compareAndSet(false, true)) {
            worker.execute(() -> {
                plannerCleanupQueued.set(false);
                if (plannerState != null && plannerState.epoch() != plannerEpoch.get()) clearPlanner();
            });
        }
        progress.reset();
        NavigationPathRenderer.clear();
    }

    private static void clearPlanner() {
        if (plannerState == null) return;
        var previous = plannerState;
        plannerState = null;
        previous.scratch().close();
        previous.lease().close();
    }
    private static void tick(Minecraft client) {
        if (stopping) return;
        if (paged != null) {
            paged.tick(client);
            paged.presentation.display.tick();
            return;
        }
        tick++;
        var context = net.methanium.veiled.client.session.ClientSpatialState.context();
        var target = net.methanium.veiled.client.session.ClientSpatialState.target();
        if (graph == null || client.player == null || client.level == null || context == null || target == null || target.localOnly()
                || !context.id().value().equals(match) || net.methanium.veiled.client.session.ClientSpatialState.sequence() != contextSequence
                || !context.dimension().equals(dimension) || !client.level.dimension().identifier().toString().equals(dimension)) {
            if (destination != null || searches.searching()) invalidate();
            return;
        }
        if (!access.permitted()) return;
        var position = client.player.position();
        var region = new PositionRegion(target.destination());
        if (region.target().contains(position.x, position.y, position.z)) {
            if (destination != null) invalidate();
            return;
        }
        var boundary = ClientBoundaryState.collisionPlan(context, dimension);
        var next = new Destination(match, contextSequence, dimension, target, ClientBoundaryState.generation(),
            boundary == null ? null : boundary.contract());
        boolean changed = !next.equals(destination);
        if (changed) { invalidate(); destination = next; }
        if (searches.searching() || tick < retryAt) return;
        var points = route.waypoints();
        progress.update(route, position);
        nextWaypoint = progress.segmentIndex();
        NavigationPathRenderer.progress(nextWaypoint, progress.fraction());
        var feet = client.player.blockPosition();
        boolean climbing = client.player.onClimbable() || NavigationBlockPolicy.climbable(
            client.level.getBlockState(feet), client.level.getBlockState(feet.below()));
        // Airborne feet may have no nearby floor node. Keep guidance until landing.
        if (!client.player.onGround() && !climbing) return;
        boolean deviated = false;
        ClientNavigationObstacleTracker.Update observation = null;
        Map<NavigationEdge, Boolean> obstacleChanges = Map.of();
        if (tick % 10 == 0) {
            if (!points.isEmpty()) {
                double distance = Double.POSITIVE_INFINITY;
                for (int i = nextWaypoint; i + 1 < Math.min(points.size(), nextWaypoint + 5); i++)
                    distance = Math.min(distance, segmentDistance(position, points.get(i), points.get(i + 1)));
                deviated = distance > 2.25;
            }
            observation = obstacleTracker.update(client.level, client.player.blockPosition(), graph);
            obstacleChanges = observation.edgeChanges();
            if (routePlan != null && obstacleChanges.entrySet().stream()
                    .anyMatch(change -> change.getValue() && routePlan.edges().contains(change.getKey()))) {
                route = NavigationRoute.EMPTY;
                routePlan = null;
                deviated = true;
                NavigationPathRenderer.clear();
            }
            if (!points.isEmpty() && !observation.obstacles().allows(position,
                    points.subList(Math.min(nextWaypoint + 1, points.size()), Math.min(points.size(), nextWaypoint + 4)))) {
                deviated = true;
                NavigationPathRenderer.clear();
            }
        }
        if (!changed && !points.isEmpty() && !deviated && !accessDirty && obstacleChanges.isEmpty()) {
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_ROUTE_CACHE_HITS, 1);
            return;
        }
        var immutableGraph = graph; var immutableAccess = access;
        var immutablePortalEdges = immutableGraph.portalEdgeIndex();
        var immutableObservation = observation == null
            ? obstacleTracker.update(client.level, client.player.blockPosition(), graph) : observation;
        var immutableObstacles = immutableObservation.obstacles();
        int start = graph.spatialIndex().nearest(graph.graph(), position, immutableObstacles, climbing);
        var key = new NavigationSearchKey(match, contextSequence, target.targetId(), target.targetRevision(),
            graph.graph().revision(), access.revision(), region, start, immutableObservation.revision());
        if (start < 0) {
            if (!searchCache.blocks(key, position)) searchCache.remember(key, position, new NavigationSearchResult.NoStartingNode());
            route = NavigationRoute.EMPTY; routePlan = null;
            NavigationPathRenderer.clear();
            retryAt = tick + 20;
            return;
        }
        if (searchCache.blocks(key, position)) {
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_UNREACHABLE_CACHE_HITS, 1);
            retryAt = tick + 20;
            return;
        }
        searchCache.clear();
        var requestDestination = destination;
        var owner = net.methanium.veiled.client.session.SpatialWorkOwner.capture(client);
        if (owner == null) return;
        var requestLevel = client.level;
        var requestStart = start;
        long requestEpoch = plannerEpoch.get();
        int budget = NavigationGraphReceiver.settings().maxVisitedNodes();
        var workerLease = graphLease.retain();
        searches.request(checkpoint -> {
            var state = plannerState;
            if (state == null || state.epoch() != requestEpoch || !requestDestination.equals(state.destination())) {
                clearPlanner();
                var scratch = workerLease.retainScratch(0);
                try {
                    var nextPlanner = new DStarLitePlanner(immutableGraph, region, requestStart, immutableAccess, boundary);
                    state = new PlannerState(requestEpoch, requestDestination, nextPlanner, immutableAccess, workerLease.retain(), scratch, null);
                    plannerState = state;
                } catch (Throwable failure) {
                    scratch.close();
                    throw failure;
                }
            } else {
                state.planner().moveStart(requestStart);
                if (!state.access().equals(immutableAccess)) {
                    var changedEdges = immutablePortalEdges.affected(state.access(), immutableAccess);
                    state.planner().access(immutableAccess, changedEdges);
                    net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                        net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_EDGE_COST_CHANGES, changedEdges.size());
                }
            }
            applyObstructions(state.planner(), state.observation(), immutableObservation);
            plannerState = new PlannerState(state.epoch(), state.destination(), state.planner(), immutableAccess,
                state.lease(), state.scratch(), immutableObservation);
            try {
                return state.planner().repairAndExtract(budget, checkpoint);
            } finally {
                state.scratch().resize(state.planner().retainedUnits());
            }
        }, completed -> {
            if (requestEpoch != plannerEpoch.get() || requestDestination.boundaryGeneration() != ClientBoundaryState.generation()
                    || !requestDestination.equals(destination) || immutableGraph != graph || immutableAccess != access
                    || !owner.current() || client.level != requestLevel
                    || !target.equals(net.methanium.veiled.client.session.ClientSpatialState.target())) return;
            if (completed instanceof NavigationSearchResult.Incomplete) { retryAt = tick + 1; return; }
            var player = client.player;
            if (player == null) return;
            var currentObservation = obstacleTracker.update(requestLevel, player.blockPosition(), immutableGraph);
            if (currentObservation.revision() != immutableObservation.revision()) {
                clearRoute();
                return;
            }
            accessDirty = false;
            nextWaypoint = 0; retryAt = 0;
            if (completed instanceof NavigationSearchResult.Found found) {
                if (player.position().distanceToSqr(position) > 64) return;
                var currentPosition = player.position();
                var plan = found.plan();
                var candidateProgress = new NavigationRouteProgress();
                candidateProgress.update(plan.rawRoute(), currentPosition);
                if (candidateProgress.distanceSquared() > 2.25) {
                    clearRoute();
                    return;
                }
                var validator = new ClientNavigationShortcutValidator(requestLevel,
                    immutableGraph.graph(), immutableAccess, boundary);
                route = new NavigationRouteSmoother().smooth(plan.rawRoute(), validator::canWalk);
                plan = new NavigationRoutePlan(plan.nodeIds(), plan.edges(), plan.rawRoute(), route);
                routePlan = plan;
                net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                    net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_ROUTE_REBUILDS, 1);
                progress.reset();
                progress.update(route, currentPosition);
                nextWaypoint = progress.segmentIndex();
                NavigationPathRenderer.update(new GuidanceRoute(requestDestination.sequence(), requestDestination.dimension(), target,
                    route, nextRouteGeneration(), 0, 0, false));
                NavigationPathRenderer.progress(nextWaypoint, progress.fraction());
                searchCache.remember(key, position, new NavigationSearchResult.Found(plan));
            } else {
                searchCache.remember(key, position, completed);
                clearRoute();
            }
        }, failure -> {
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_SEARCH_FAILURES, 1);
            retryAt = tick + 40;
            clearRoute();
            net.methanium.veiled.Veiled.LOGGER.warn("Navigation search failed", failure);
            ClientDiagnostics.error(DiagnosticFailurePoint.NAVIGATION_SEARCH, failure);
        }, workerLease::close);
    }

    private static void clearRoute() {
        route = NavigationRoute.EMPTY;
        routePlan = null;
        NavigationPathRenderer.clear();
    }

    static void applyObstructions(DStarLitePlanner planner, ClientNavigationObstacleTracker.Update previous,
            ClientNavigationObstacleTracker.Update next) {
        boolean sameSource = previous != null && previous.source() == next.source();
        if (sameSource && previous.revision() == next.revision()) return;
        if (sameSource && previous.revision() > next.revision())
            throw new IllegalStateException("Navigation obstacle observation regressed");

        int changes = 0;
        if (sameSource && previous.revision() == next.baseRevision()) {
            for (var change : next.edgeChanges().entrySet()) planner.obstruction(change.getKey(), change.getValue());
            changes = next.edgeChanges().size();
        } else {
            var oldBlocked = previous == null ? Set.<NavigationEdge>of() : previous.blockedEdges();
            for (var edge : oldBlocked) {
                if (!next.blockedEdges().contains(edge)) {
                    planner.obstruction(edge, false);
                    changes++;
                }
            }
            for (var edge : next.blockedEdges()) {
                if (!oldBlocked.contains(edge)) {
                    planner.obstruction(edge, true);
                    changes++;
                }
            }
        }
        if (changes != 0) net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
            net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_EDGE_COST_CHANGES, changes);
    }

    private static double segmentDistance(Vec3 point, Vec3 a, Vec3 b) {
        Vec3 delta = b.subtract(a);
        double fraction = delta.lengthSqr() == 0 ? 0 : Math.clamp(point.subtract(a).dot(delta) / delta.lengthSqr(), 0, 1);
        return point.distanceToSqr(a.add(delta.scale(fraction)));
    }
}
