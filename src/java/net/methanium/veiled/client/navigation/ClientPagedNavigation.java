package net.methanium.veiled.client.navigation;

import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.boundary.ClientBoundaryState;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.client.session.SpatialWorkOwner;
import net.methanium.veiled.config.persistence.ConfigStore;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBlockPolicy;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.path.GuidanceJourney;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.PathJourneyPlanner;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationAccessSnapshot;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRouteProgress;
import net.methanium.veiled.infrastructure.navigation.search.NavigationSearchController;
import net.methanium.veiled.infrastructure.navigation.search.NavigationSearchResult;
import net.methanium.veiled.infrastructure.navigation.search.PagedNavigationPlanner;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAssetException;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.methanium.veiled.spatial.GuidanceTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

final class ClientPagedNavigation implements AutoCloseable {
    private record Plan(GuidanceTarget target, long boundaryGeneration, long accessRevision, Vec3 position,
            NavigationObstacles obstacles, ClientLevel level, boolean climbing, PagedNavigationPlanner planner, PathJourneyPlanner roads) {
        Runnable retainWork() { return roads == null ? planner.retainWork() : roads.retainWork(); }
        long retainedUnits() { return roads == null ? planner.retainedUnits() : roads.retainedUnits(); }
    }

    private sealed interface Outcome {
        long units();
        record Road(PathJourneyPlanner.Result result, long units) implements Outcome {}
        record Ordinary(NavigationSearchResult result, long units) implements Outcome {}
    }

    private final NavigationManifestPayload manifest;
    private final ClientNavigationPages pages;
    private final NavigationSearchController searches;
    private final NavigationAccounting accounting;
    private final NavigationRouteProgress progress = new NavigationRouteProgress();

    private NavigationAccessSnapshot access = new NavigationAccessSnapshot(0, false, Set.of());
    private NavigationRoute route = NavigationRoute.EMPTY;
    private GuidanceJourney.Window window, nextWindow;
    private long roadUnits;
    private Set<PathAssetKey> awaitingPaths = Set.of();
    private Plan plan;
    private NavigationAccounting.Charge scratch;
    private Set<ShardedNavigationPage.Key> awaiting = Set.of();
    private int retryAt, tick;
    private int roadRetryAt;
    private boolean unreachable, failed;
    private boolean accessSuspended;
    private boolean retryOrdinary;

    ClientPagedNavigation(NavigationManifestPayload manifest, ClientNavigationPages pages,
            Executor worker, NavigationAccounting accounting) {
        this.manifest = manifest;
        this.pages = pages;
        this.accounting = accounting;
        searches = new NavigationSearchController(worker, task -> Minecraft.getInstance().execute(task));
    }

    boolean noRouteAvailable() { return unreachable; }

    void access(NavigationAccessSnapshot snapshot) {
        if (snapshot.revision() <= access.revision()) return;
        access = snapshot;
        accessSuspended = false;
        if (plan == null || plan.planner() == null) {
            invalidate();
        } else {
            searches.cancel();
            clearRoute();
            awaiting = Set.of();
            retryAt = 0;
            unreachable = false;
            plan = new Plan(plan.target(), plan.boundaryGeneration(), snapshot.revision(), plan.position(),
                plan.obstacles(), plan.level(), plan.climbing(), plan.planner(), null);
        }
    }

    void suspendAccess() {
        accessSuspended = true;
        invalidate();
    }

    void tick(Minecraft client) {
        tick++;
        var context = ClientSpatialState.context();
        var target = ClientSpatialState.target();
        var player = client.player;
        var level = client.level;
        if (accessSuspended || !access.permitted()) return;
        if (player == null || level == null || context == null || target == null
                || !context.id().value().equals(manifest.matchId()) || ClientSpatialState.sequence() != manifest.contextSequence()
                || !level.dimension().identifier().toString().equals(manifest.dimension())) {
            if (plan != null) invalidate();
            return;
        }

        var position = player.position();
        var region = new PositionRegion(target.destination());
        if (target.destination().contains(position.x, position.y, position.z)) {
            if (plan != null) invalidate();
            return;
        }

        long boundary = ClientBoundaryState.generation();
        if (plan != null && (!target.equals(plan.target()) || boundary != plan.boundaryGeneration()
                || access.revision() != plan.accessRevision() || level != plan.level())) invalidate();

        if (!route.waypoints().isEmpty()) {
            progress.update(route, position);
            NavigationPathRenderer.progress(progress.segmentIndex());
            boolean prefetch = needsRoadWindow(position, target);
            if (progress.distanceSquared() > 2.25) invalidate();
            else if (tick % 10 == 0 && !localRouteClear(client, position)) invalidate();
            else if (!prefetch) return;
            else {
                var owner = SpatialWorkOwner.capture(client);
                if (owner != null) schedule(client, owner, window);
                return;
            }
        }

        if (plan != null && plan.position().distanceToSqr(position) > 2.25) invalidate();
        if (tick < retryAt || searches.searching() || failed) return;
        var feet = player.blockPosition();
        boolean climbing = player.onClimbable() || NavigationBlockPolicy.climbable(level.getBlockState(feet), level.getBlockState(feet.below()));
        if (!player.onGround() && !climbing) return;
        var owner = SpatialWorkOwner.capture(client);
        if (owner == null) return;

        if (plan == null || unreachable && tick % 20 == 0) {
            boolean roadCooldown = roadRetryAt != 0 && roadRetryAt - tick > 0;
            boolean retryRoads = roadRetryAt != 0 && !roadCooldown;
            boolean ordinary = unreachable && !retryRoads || retryOrdinary || roadCooldown;
            var pathAccess = pages.pathAccess();
            boolean useRoads = !ordinary && pathAccess.hasCatalogue();
            var seed = ClientNavigationObstacleTracker.seedGeometry(level, feet);
            var obstacles = seed.obstacles();
            if (!useRoads && unreachable && plan != null && plan.obstacles().equals(obstacles)) return;
            invalidate();
            var movement = ClientBoundaryState.collisionPlan(context, manifest.dimension());
            var planner = useRoads ? null
                : new PagedNavigationPlanner(pages, region, position, climbing, seed, movement, access.blockedPositions());
            if (useRoads) roadRetryAt = 0;
            var roads = useRoads
                ? new PathJourneyPlanner(pathAccess, pages, region, position, climbing, seed, movement,
                    access.blockedPositions()) : null;
            plan = new Plan(target, boundary, access.revision(), position, obstacles, level, climbing, planner, roads);
            scratch = accounting.retain(NavigationAccounting.Kind.TEMPORARY_UNITS, plan.retainedUnits());
        }
        schedule(client, owner, null);
    }

    private boolean acceptsCompletion(Minecraft client, SpatialWorkOwner owner, Plan request, NavigationAccessSnapshot overlay) {
        return request == plan && overlay == access && owner.current() && client.level == request.level()
            && request.boundaryGeneration() == ClientBoundaryState.generation()
            && Objects.equals(request.target(), ClientSpatialState.target());
    }

    private void schedule(Minecraft client, SpatialWorkOwner owner, GuidanceJourney.Window previous) {
        if (unreachable || failed || searches.searching()) return;
        if (!pages.ready(awaiting)) {
            pages.request(awaiting, pages.currentTick());
            return;
        }
        if (!pages.pathsReady(awaitingPaths)) {
            pages.requestPaths(awaitingPaths);
            return;
        }
        var request = plan;
        var overlay = access;
        int budget = ConfigStore.loadNavigationSettings().maxVisitedNodes();
        searches.<Outcome>request(() -> {
            if (request.roads() != null) {
                var result = request.roads().advance(budget, previous);
                return new Outcome.Road(result, request.retainedUnits());
            }
            request.planner().access(overlay.blockedPositions());
            var result = request.planner().search(budget);
            return new Outcome.Ordinary(result, request.retainedUnits());
        }, outcome -> {
            if (!acceptsCompletion(client, owner, request, overlay)) return;
            awaiting = Set.of();
            awaitingPaths = Set.of();
            switch (outcome) {
                case Outcome.Ordinary(var result, var units) -> {
                    scratch.resize(units);
                    install(result, client, request);
                }
                case Outcome.Road(var result, var units) -> {
                    roadUnits = units;
                    installRoad(result, client, request);
                    if (plan == request) chargeRoadWindows();
                }
            }
        }, failure -> {
            if (!acceptsCompletion(client, owner, request, overlay)) return;
            if (failure instanceof RejectedExecutionException) return;
            if (request.roads() != null && NavigationAssetException.retryable(failure)) {
                roadRetryAt = tick + ClientNavigationDownloads.OPTIONAL_RETRY_COOLDOWN_TICKS;
                startOrdinary(client, request);
                return;
            }
            invalidate();
            failed = true;
            plan = new Plan(request.target(), request.boundaryGeneration(), request.accessRevision(),
                request.position(), request.obstacles(), request.level(), request.climbing(), null, null);
            Veiled.LOGGER.warn("Paged navigation search failed", failure);
            ClientDiagnostics.error(DiagnosticFailurePoint.NAVIGATION_SEARCH, failure);
        }, request.retainWork());
    }

    private void installRoad(PathJourneyPlanner.Result result, Minecraft client, Plan request) {
        switch (result) {
            case PathJourneyPlanner.Result.AwaitingPhysical(var pages) -> {
                awaiting = pages;
                this.pages.request(pages, this.pages.currentTick());
            }
            case PathJourneyPlanner.Result.AwaitingPaths(var missing) -> {
                awaitingPaths = missing;
                pages.requestPaths(missing);
            }
            case PathJourneyPlanner.Result.Ready(var candidate) -> {
                if (window == null) {
                    if (!installRoute(candidate.route(), client, request.target())) return;
                    window = candidate;
                } else {
                    nextWindow = candidate;
                }
            }
            case PathJourneyPlanner.Result.NotApplicable(var reason) -> {
                Veiled.LOGGER.debug("Authored navigation fallback for {}: {}", request.target().targetId(), reason);
                startOrdinary(client, request);
            }
            case PathJourneyPlanner.Result.Incomplete ignored -> {}
        }
    }

    private void startOrdinary(Minecraft client, Plan request) {
        invalidate();
        var player = client.player;
        if (player == null) return;
        var feet = player.blockPosition();
        var level = request.level();
        boolean climbing = player.onClimbable() || NavigationBlockPolicy.climbable(level.getBlockState(feet), level.getBlockState(feet.below()));
        if (!player.onGround() && !climbing) {
            retryOrdinary = true;
            return;
        }

        var position = player.position();
        var seed = ClientNavigationObstacleTracker.seedGeometry(level, feet);
        var movement = ClientBoundaryState.collisionPlan(ClientSpatialState.context(), manifest.dimension());
        var planner = new PagedNavigationPlanner(pages, new PositionRegion(request.target().destination()), position,
            climbing, seed, movement, access.blockedPositions());
        plan = new Plan(request.target(), request.boundaryGeneration(), request.accessRevision(), position,
            seed.obstacles(), level, climbing, planner, null);
        scratch = accounting.retain(NavigationAccounting.Kind.TEMPORARY_UNITS, planner.retainedUnits());
    }

    private boolean needsRoadWindow(Vec3 position, GuidanceTarget target) {
        if (window == null || window.last()) return false;
        if (nextWindow == null) return window.shouldPrefetch(progress.segmentIndex());
        long segment = window.startSegment() + progress.segmentIndex();
        if (segment < nextWindow.startSegment()) return false;
        progress.moveTo(Math.toIntExact(segment - nextWindow.startSegment()), progress.fraction());
        route = nextWindow.route();
        window = nextWindow;
        nextWindow = null;
        chargeRoadWindows();
        progress.update(route, position);
        render(target);
        return false;
    }

    private void chargeRoadWindows() {
        long units = roadUnits;
        if (window != null) units += window.route().waypoints().size() + window.route().segments().size();
        if (nextWindow != null) units += nextWindow.route().waypoints().size() + nextWindow.route().segments().size();
        scratch.resize(units);
    }

    private void install(NavigationSearchResult result, Minecraft client, Plan request) {
        switch (result) {
            case NavigationSearchResult.AwaitingPages(var missing) -> {
                awaiting = missing;
                pages.request(missing, pages.currentTick());
            }
            case NavigationSearchResult.Found found -> installRoute(found.route(), client, request.target());
            case NavigationSearchResult.NoStartingNode ignored -> {
                invalidate();
                retryOrdinary = true;
                retryAt = tick + 20;
            }
            case NavigationSearchResult.Unreachable ignored -> {
                unreachable = true;
            }
            case NavigationSearchResult.Incomplete ignored -> {}
        }
    }

    private boolean installRoute(NavigationRoute candidate, Minecraft client, GuidanceTarget target) {
        var player = client.player;
        if (player == null) return false;
        progress.reset();
        progress.update(candidate, player.position());
        if (progress.distanceSquared() > 2.25) {
            invalidate();
            return false;
        }
        route = candidate;
        render(target);
        return true;
    }

    private void render(GuidanceTarget target) {
        NavigationPathRenderer.update(new GuidanceRoute(manifest.contextSequence(), manifest.dimension(), target, route));
        NavigationPathRenderer.progress(progress.segmentIndex());
    }

    private boolean localRouteClear(Minecraft client, Vec3 position) {
        var points = route.waypoints();
        int start = Math.min(progress.segmentIndex() + 1, points.size());
        var local = points.subList(start, Math.min(start + 3, points.size()));
        return ClientNavigationObstacleTracker.localObstacles(client.level, client.player.blockPosition()).allows(position, local);
    }

    private void releasePlanner() {
        var charge = scratch;
        scratch = null;
        if (plan == null || plan.planner() == null && plan.roads() == null) {
            if (charge != null) charge.close();
            return;
        }
        var retired = plan.roads() == null ? plan.planner().retire() : plan.roads().retire();
        retired.whenComplete((ignored, failure) -> {
            if (charge != null) charge.close();
            if (failure != null) Veiled.LOGGER.warn("Navigation planner cleanup failed", failure);
        });
    }

    void invalidate() {
        searches.cancel();
        pages.cancelRequests();
        releasePlanner();
        plan = null;
        awaiting = Set.of();
        awaitingPaths = Set.of();
        retryAt = 0;
        retryOrdinary = false;
        failed = false;
        unreachable = false;
        clearRoute();
    }

    private void clearRoute() {
        route = NavigationRoute.EMPTY;
        window = nextWindow = null;
        roadUnits = 0;
        progress.reset();
        NavigationPathRenderer.clear();
    }

    @Override public void close() {
        invalidate();
    }
}
