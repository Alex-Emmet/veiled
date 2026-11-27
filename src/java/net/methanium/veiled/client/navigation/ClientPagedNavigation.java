package net.methanium.veiled.client.navigation;

import java.util.List;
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
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBoundaryClearance;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedValidator;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.PathJourneyPlanner;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationAccessSnapshot;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRouteProgress;
import net.methanium.veiled.infrastructure.navigation.search.NavigationSearchController;
import net.methanium.veiled.infrastructure.navigation.search.NavigationSearchResult;
import net.methanium.veiled.infrastructure.navigation.search.PagedNavigationPlanner;
import net.methanium.veiled.infrastructure.navigation.search.PagedRouteResult;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindow;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAssetException;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.methanium.veiled.spatial.GuidanceTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

final class ClientPagedNavigation implements AutoCloseable {
    private record Binding(GuidanceTarget target, long boundaryGeneration, long accessRevision, ClientLevel level) {}

    private record Plan(long id, Binding binding, Vec3 position, NavigationObstacles obstacles,
            PagedNavigationPlanner planner, PathJourneyPlanner roads, ClientNavigationRetirement.Ticket retirement) {
        Runnable retainWork() { return roads == null ? planner.retainWork() : roads.retainWork(); }
        long retainedUnits() { return roads == null ? planner.retainedUnits() : roads.retainedUnits(); }
    }

    private sealed interface Outcome {
        long units();
        record Road(PathJourneyPlanner.Result result, long units, PathJourneyPlanner.Progress diagnostic) implements Outcome {}
        record Ordinary(PagedRouteResult result, long units) implements Outcome {}
    }

    private final NavigationManifestPayload manifest;
    private final ClientNavigationPages pages;
    private final NavigationSearchController searches;
    private final NavigationAccounting accounting;
    private final java.util.concurrent.ConcurrentLinkedQueue<java.util.concurrent.CompletableFuture<Void>> retirements
        = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private java.util.concurrent.CompletableFuture<Void> shutdown;
    private final ClientRoutePlayback playback = new ClientRoutePlayback();

    private NavigationAccessSnapshot access = new NavigationAccessSnapshot(0, false, Set.of());
    private Binding accepted;
    private long requestSequence, routeGeneration;
    private Set<PathAssetKey> awaitingPaths = Set.of();
    private Plan plan, acceptedProducer, scheduled;
    private Set<PathAssetKey> awaitingRoadWindow = Set.of();
    private NavigationAccounting.Charge scratch, acceptedScratch, residentRoute;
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

    boolean noRouteAvailable() { return accepted == null && roadRetryAt == 0 && (unreachable || failed); }

    boolean routePending() {
        return playback.continuationPending()
            || accepted == null && (roadRetryAt != 0 || !unreachable && !failed && (plan != null || retryOrdinary));
    }

    void access(NavigationAccessSnapshot snapshot) {
        if (snapshot.revision() <= access.revision()) return;
        access = snapshot;
        accessSuspended = false;
        invalidate();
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
                || !context.dimension().equals(manifest.dimension())
                || !level.dimension().identifier().toString().equals(manifest.dimension())) {
            if (plan != null || accepted != null || retryOrdinary || roadRetryAt != 0) invalidate();
            return;
        }

        var position = player.position();
        if (target.localOnly() || target.destination().contains(position.x, position.y, position.z)) {
            if (plan != null || accepted != null || retryOrdinary || roadRetryAt != 0) invalidate();
            return;
        }

        var binding = new Binding(target, ClientBoundaryState.generation(), access.revision(), level);
        if ((plan != null && !binding.equals(plan.binding())) || (accepted != null && !binding.equals(accepted))) invalidate();

        if (accepted != null) {
            playback.progress.update(playback.route, position);
            advanceWindow(position, target);
            NavigationPathRenderer.progress(playback.progress.segmentIndex(), playback.progress.fraction());
            if (playback.progress.distanceSquared() > 2.25) invalidate();
            else if (tick % 10 == 0 && !localRouteClear(client, playback.route, playback.progress, position)) invalidate();
            else {
                if (acceptedProducer != null && playback.next == null && playback.current.shouldPrefetch(playback.progress.segmentIndex())) {
                    var owner = SpatialWorkOwner.capture(client);
                    if (owner != null) schedule(client, owner, acceptedProducer, playback.current);
                }
                if (plan == null && !roadsRetryDue() && !retryOrdinary) return;
            }
        }

        if (plan != null && (accepted == null || unreachable || failed)
                && plan.position().distanceToSqr(position) > 2.25) clearSearch();
        boolean retryRoads = roadsRetryDue();
        if (searches.searching() || !retryRoads && (tick < retryAt || failed)) return;
        var feet = player.blockPosition();
        boolean climbing = player.onClimbable() || NavigationBlockPolicy.climbable(level.getBlockState(feet), level.getBlockState(feet.below()));
        if (!player.onGround() && !climbing) return;
        var owner = SpatialWorkOwner.capture(client);
        if (owner == null) return;

        if (plan == null || retryRoads || unreachable && tick % 20 == 0) {
            var region = new PositionRegion(target.destination(), target.objectId());
            boolean stableDestinations = pages.identity().formatVersion() == PagedNavigationFile.STABLE_DESTINATION_FORMAT;
            boolean ordinary = !retryRoads && (unreachable || retryOrdinary);
            var pathAccess = pages.pathAccess();
            boolean useRoads = !ordinary && pathAccess.hasCatalogue() && (!stableDestinations || region.objectId() != null);
            var seed = ClientNavigationObstacleTracker.seedGeometry(level, feet);
            var obstacles = seed.obstacles();
            if (!useRoads && unreachable && plan != null && plan.obstacles().equals(obstacles)) return;
            var retirement = ClientNavigationRetirement.reserve();
            if (retirement == null) return;
            if (retryRoads) roadRetryAt = 0;
            clearSearch();
            DestinationKey authored = useRoads ? (stableDestinations ? DestinationKey.authored(region) : DestinationKey.of(region)) : null;
            createPlan(binding, region, authored, position, climbing, seed, retirement);
            trace(plan, "selected", useRoads ? "authored" : "physical");
        }
        schedule(client, owner, plan, null);
    }

    private boolean roadsRetryDue() { return roadRetryAt != 0 && tick - roadRetryAt >= 0; }

    private boolean acceptsCompletion(Minecraft client, SpatialWorkOwner owner, Plan request,
            NavigationAccessSnapshot overlay, RouteWindow previous) {
        var binding = request.binding();
        boolean owned = previous == null ? request == plan : request == acceptedProducer && previous == playback.current;
        return owned && overlay == access && owner.current() && client.level == binding.level()
            && binding.boundaryGeneration() == ClientBoundaryState.generation()
            && Objects.equals(binding.target(), ClientSpatialState.target());
    }

    private void schedule(Minecraft client, SpatialWorkOwner owner, Plan request, RouteWindow previous) {
        if (searches.searching()) return;
        if (previous == null && (unreachable || failed)) return;
        if (previous == null && !pages.ready(awaiting)) {
            pages.request(awaiting, pages.currentTick());
            return;
        }
        var missing = previous == null ? awaitingPaths : awaitingRoadWindow;
        if (!pages.pathsReady(missing)) {
            pages.requestPaths(missing);
            return;
        }
        scheduled = request;
        var overlay = access;
        int budget = ConfigStore.loadNavigationSettings().maxVisitedNodes();
        searches.<Outcome>request(() -> {
            if (request.roads() != null) {
                var result = request.roads().advance(budget, previous);
                var diagnostic = Veiled.LOGGER.isDebugEnabled() ? request.roads().progress() : null;
                return new Outcome.Road(result, request.retainedUnits(), diagnostic);
            }
            request.planner().access(overlay.blockedPositions());
            var result = request.planner().searchWindows(budget, previous);
            return new Outcome.Ordinary(result, request.retainedUnits());
        }, outcome -> {
            scheduled = null;
            if (!acceptsCompletion(client, owner, request, overlay, previous)) return;
            if (previous == null) {
                awaiting = Set.of();
                awaitingPaths = Set.of();
            } else awaitingRoadWindow = Set.of();
            switch (outcome) {
                case Outcome.Ordinary(var result, var units) -> {
                    var charge = previous == null ? scratch : acceptedScratch;
                    charge.resize(units);
                    switch (result) {
                        case PagedRouteResult.Ready(var candidate) -> installWindow(candidate, client, request, previous);
                        case PagedRouteResult.Searching(var state) -> install(state, client, request);
                    }
                }
                case Outcome.Road(var result, var units, var diagnostic) -> {
                    var charge = previous == null ? scratch : acceptedScratch;
                    charge.resize(units);
                    if (diagnostic != null && !(result instanceof PathJourneyPlanner.Result.Incomplete))
                        trace(request, diagnostic.stage().name(), diagnostic);
                    installRoad(result, client, request, previous);
                }
            }
        }, failure -> {
            scheduled = null;
            if (!acceptsCompletion(client, owner, request, overlay, previous)) return;
            if (failure instanceof RejectedExecutionException) return;
            var assetKind = NavigationAssetException.kindOf(failure);
            if (assetKind == NavigationAssetException.Kind.TRANSIENT_TRANSFER) {
                trace(request, "asset transfer retry", assetKind);
                int retry = tick + ClientNavigationDownloads.RETRY_COOLDOWN_TICKS;
                if (request.roads() == null) {
                    if (previous != null) clearAcceptedProducer();
                    else clearSearch();
                    retryOrdinary = true;
                    retryAt = retry;
                } else {
                    if (previous != null) clearAcceptedProducer();
                    else clearSearch();
                    roadRetryAt = retry;
                    retryAt = retry;
                }
                return;
            }
            trace(request, "search failed", assetKind == null ? failure.getClass().getSimpleName() : assetKind);
            if (previous != null) clearRoute();
            clearSearch();
            if (request.roads() != null) roadRetryAt = 0;
            failed = true;
            plan = new Plan(request.id(), request.binding(), request.position(), request.obstacles(), null, null, null);
            Veiled.LOGGER.warn("Paged navigation search failed", failure);
            ClientDiagnostics.error(DiagnosticFailurePoint.NAVIGATION_SEARCH, failure);
        }, request.retainWork());
    }

    private void installRoad(PathJourneyPlanner.Result result, Minecraft client, Plan request, RouteWindow previous) {
        switch (result) {
            case PathJourneyPlanner.Result.AwaitingPhysical(var pages) -> {
                trace(request, "waiting for physical pages", pages);
                awaiting = pages;
                this.pages.request(pages, this.pages.currentTick());
            }
            case PathJourneyPlanner.Result.AwaitingPaths(var missing) -> {
                trace(request, "waiting for road pages", missing);
                if (previous == null) awaitingPaths = missing;
                else awaitingRoadWindow = missing;
                pages.requestPaths(missing);
            }
            case PathJourneyPlanner.Result.Ready(var candidate) -> installWindow(candidate, client, request, previous);
            case PathJourneyPlanner.Result.NotApplicable(var reason) -> {
                trace(request, "authored route unavailable", reason);
                roadRetryAt = 0;
                if (previous == null) startOrdinary(client, request);
                else clearAcceptedProducer();
            }
            case PathJourneyPlanner.Result.ResourceUnavailable ignored -> {
                trace(request, "authored search resource limit", null);
                if (previous != null) {
                    clearAcceptedProducer();
                } else {
                    clearSearch();
                    failed = true;
                    plan = new Plan(request.id(), request.binding(), request.position(), request.obstacles(), null, null, null);
                }
            }
            case PathJourneyPlanner.Result.Incomplete ignored -> {}
        }
    }

    private void installWindow(RouteWindow candidate, Minecraft client, Plan request, RouteWindow previous) {
        if (previous == null) {
            if (!installRoute(candidate.route(), client, request.binding())) return;
            roadRetryAt = 0;
            playback.current = candidate;
            if (candidate.last()) clearSearch();
            else {
                acceptedProducer = request;
                acceptedScratch = scratch;
                plan = null;
                scratch = null;
            }
            render(request.binding().target());
        } else {
            playback.next = candidate;
            if (candidate.last()) clearAcceptedProducer();
            chargeRoute();
            trace(request, "window ready", candidate.startSegment());
        }
    }

    private void startOrdinary(Minecraft client, Plan request) {
        clearSearch();
        if (accepted != null && playback.current == null) return;
        var player = client.player;
        if (player == null) return;
        var feet = player.blockPosition();
        var level = request.binding().level();
        boolean climbing = player.onClimbable() || NavigationBlockPolicy.climbable(level.getBlockState(feet), level.getBlockState(feet.below()));
        if (!player.onGround() && !climbing) {
            retryOrdinary = true;
            return;
        }

        var position = player.position();
        var seed = ClientNavigationObstacleTracker.seedGeometry(level, feet);
        var retirement = ClientNavigationRetirement.reserve();
        if (retirement == null) {
            retryOrdinary = true;
            return;
        }
        createPlan(request.binding(), new PositionRegion(request.binding().target().destination()), null,
            position, climbing, seed, retirement);
        trace(plan, "selected", "physical fallback");
    }

    private void createPlan(Binding binding, PositionRegion region, DestinationKey authored, Vec3 position, boolean climbing,
            NavigationSeedGeometry seed, ClientNavigationRetirement.Ticket retirement) {
        try {
            var movement = ClientBoundaryState.collisionPlan(ClientSpatialState.context(), manifest.dimension());
            var planner = authored == null
                ? new PagedNavigationPlanner(pages, region, position, climbing, seed, movement, access.blockedPositions()) : null;
            var roads = authored == null ? null : new PathJourneyPlanner(pages.pathAccess(), pages, authored,
                position, climbing, seed, movement, access.blockedPositions());
            plan = new Plan(++requestSequence, binding, position, seed.obstacles(), planner, roads, retirement);
        } catch (RuntimeException | Error failure) {
            retirement.releaseUnused();
            throw failure;
        }
        scratch = accounting.retain(NavigationAccounting.Kind.TEMPORARY_UNITS, plan.retainedUnits());
    }

    private void advanceWindow(Vec3 position, GuidanceTarget target) {
        if (!playback.advance(position)) return;
        chargeRoute();
        render(target);
    }

    private void chargeRoute() {
        long units = playback.retainedUnits();
        if (residentRoute == null) residentRoute = accounting.retain(NavigationAccounting.Kind.TEMPORARY_UNITS, units);
        else residentRoute.resize(units);
    }

    private void install(NavigationSearchResult result, Minecraft client, Plan request) {
        switch (result) {
            case NavigationSearchResult.AwaitingPages(var missing) -> {
                awaiting = missing;
                pages.request(missing, pages.currentTick());
            }
            case NavigationSearchResult.Found found -> {
                if (installRoute(found.route(), client, request.binding())) clearSearch();
            }
            case NavigationSearchResult.NoStartingNode ignored -> {
                clearSearch();
                retryOrdinary = true;
                retryAt = tick + 20;
            }
            case NavigationSearchResult.Unreachable ignored -> {
                trace(request, "physical route unavailable", result);
                unreachable = true;
            }
            case NavigationSearchResult.Incomplete ignored -> {}
        }
    }

    private boolean installRoute(NavigationRoute candidate, Minecraft client, Binding binding) {
        var player = client.player;
        if (player == null) return false;
        var position = player.position();
        if (binding.target().destination().contains(position.x, position.y, position.z)) {
            invalidate();
            return false;
        }
        var projection = new NavigationRouteProgress();
        projection.update(candidate, position);
        if (projection.distanceSquared() > 2.25 || !currentConnectorClear(client, candidate, projection, position)) {
            trace(plan, "adoption rejected", "current corridor invalid");
            clearSearch();
            return false;
        }
        clearAcceptedProducer();
        accepted = binding;
        playback.current = playback.next = null;
        routeGeneration = ClientNavigationService.nextRouteGeneration();
        playback.progress = projection;
        playback.route = candidate;
        chargeRoute();
        render(binding.target());
        trace(plan, "accepted", candidate.segments().size());
        return true;
    }

    private void render(GuidanceTarget target) {
        NavigationPathRenderer.update(new GuidanceRoute(manifest.contextSequence(), manifest.dimension(), target, playback.route,
            routeGeneration, playback.current == null ? 0 : playback.current.startSegment(), playback.current == null ? 0 : playback.current.startDistance()));
        NavigationPathRenderer.progress(playback.progress.segmentIndex(), playback.progress.fraction());
    }

    private void trace(Plan request, String stage, Object outcome) {
        var binding = request.binding();
        Veiled.LOGGER.debug("Navigation request={} context={}/{} target={}/{} artifact={}/{} access={} generation={} stage={} outcome={}",
            request.id(), manifest.contextSequence(), manifest.dimension(), binding.target().targetId(),
            binding.target().targetRevision(), manifest.revision(), manifest.hash(), binding.accessRevision(), routeGeneration, stage, outcome);
    }

    private boolean localRouteClear(Minecraft client, NavigationRoute candidateRoute, NavigationRouteProgress candidateProgress, Vec3 position) {
        return ClientNavigationObstacleTracker.localObstacles(client.level, client.player.blockPosition())
            .allows(position, localWaypoints(candidateRoute, candidateProgress));
    }

    private static List<Vec3> localWaypoints(NavigationRoute candidateRoute, NavigationRouteProgress candidateProgress) {
        var points = candidateRoute.waypoints();
        int start = Math.min(candidateProgress.segmentIndex() + 1, points.size());
        return points.subList(start, Math.min(start + 3, points.size()));
    }

    private boolean currentConnectorClear(Minecraft client, NavigationRoute candidate, NavigationRouteProgress projection, Vec3 position) {
        var points = candidate.waypoints();
        var from = points.get(projection.segmentIndex());
        var join = points.size() == 1 ? from : from.lerp(points.get(projection.segmentIndex() + 1), projection.fraction());
        var feet = client.player.blockPosition();
        var level = client.level;
        var seed = ClientNavigationObstacleTracker.seedGeometry(level, feet);
        boolean climbing = client.player.onClimbable() || NavigationBlockPolicy.climbable(level.getBlockState(feet),
            level.getBlockState(feet.below()));
        var movement = ClientBoundaryState.collisionPlan(ClientSpatialState.context(), manifest.dimension());
        var local = localWaypoints(candidate, projection);
        return new NavigationSeedValidator(position, climbing, seed, movement, access.blockedPositions()).to(join) != null
            && NavigationBoundaryClearance.allows(movement, join, local) && seed.obstacles().allows(join, local);
    }

    private void cancelWork(Plan request) {
        if (request == null || request != scheduled) return;
        searches.cancel();
        scheduled = null;
    }

    private void releasePlanner(Plan request, NavigationAccounting.Charge charge) {
        if (request == null || request.planner() == null && request.roads() == null) return;
        var receipt = request.retirement().retire(request.id(),
            request.roads() == null ? request.planner()::retire : request.roads()::retire,
            () -> { if (charge != null) charge.close(); });
        retirements.add(receipt);
        receipt.thenRun(() -> retirements.remove(receipt));
    }

    void invalidate() {
        clearRoute();
        clearSearch();
        roadRetryAt = 0;
    }

    private void clearSearch() {
        cancelWork(plan);
        if (acceptedProducer == null) pages.cancelRequests();
        releasePlanner(plan, scratch);
        plan = null;
        scratch = null;
        awaiting = Set.of();
        awaitingPaths = Set.of();
        retryAt = 0;
        retryOrdinary = false;
        failed = false;
        unreachable = false;
    }

    private void clearAcceptedProducer() {
        cancelWork(acceptedProducer);
        releasePlanner(acceptedProducer, acceptedScratch);
        acceptedProducer = null;
        acceptedScratch = null;
        awaitingRoadWindow = Set.of();
    }

    private void clearRoute() {
        clearAcceptedProducer();
        playback.clear();
        accepted = null;
        if (residentRoute != null) residentRoute.close();
        residentRoute = null;
        NavigationPathRenderer.clear();
    }

    java.util.concurrent.CompletableFuture<Void> retire() {
        if (shutdown != null) return shutdown.copy();
        invalidate();
        var workerSettlement = searches.retire();
        shutdown = java.util.concurrent.CompletableFuture.allOf(workerSettlement,
            java.util.concurrent.CompletableFuture.allOf(retirements.toArray(java.util.concurrent.CompletableFuture[]::new)));
        return shutdown.copy();
    }

    @Override public void close() { retire(); }
}
