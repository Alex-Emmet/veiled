package net.methanium.veiled.client.navigation;

import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.boundary.ClientBoundaryState;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Binding;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Outcome;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Rebase;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.RouteAttempt;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.client.session.SpatialWorkOwner;
import net.methanium.veiled.config.persistence.ConfigStore;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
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
import net.minecraft.world.phys.Vec3;

final class ClientPagedNavigation implements AutoCloseable {
    private static final double REJOIN_DISTANCE_SQUARED = .75 * .75;

    private final NavigationManifestPayload manifest;
    private final ClientNavigationPages pages;
    private final NavigationSearchController searches;
    private final ClientRouteRepair repair;
    private final NavigationAccounting accounting;
    private final java.util.concurrent.ConcurrentLinkedQueue<java.util.concurrent.CompletableFuture<Void>> retirements
        = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private java.util.concurrent.CompletableFuture<Void> shutdown;
    private final ClientRoutePlayback playback = new ClientRoutePlayback();

    private NavigationAccessSnapshot access = new NavigationAccessSnapshot(0, false, Set.of());
    private Binding accepted;
    private RouteWindow landingWindow;
    private Vec3 prefetchedLanding;
    private long requestSequence, routeGeneration;
    private RouteAttempt attempt;
    private final ClientNavigationWait searchWait = new ClientNavigationWait();
    private Set<PathAssetKey> awaitingPaths = Set.of();
    private ClientNavigationPlan plan, acceptedProducer, scheduled;
    private Rebase rebase;
    private Set<PathAssetKey> awaitingRoadWindow = Set.of();
    private NavigationAccounting.Charge scratch, acceptedScratch, residentRoute;
    private Set<ShardedNavigationPage.Key> awaiting = Set.of();
    private int retryAt, tick;
    private int roadRetryAt;
    private boolean unreachable, failed;
    private boolean accessSuspended;
    private boolean retryOrdinary;
    private boolean routeObstructed;
    private boolean replanning;
    private boolean reversePrepared;

    ClientPagedNavigation(NavigationManifestPayload manifest, ClientNavigationPages pages,
            Executor worker, NavigationAccounting accounting) {
        this.manifest = manifest;
        this.pages = pages;
        this.accounting = accounting;
        searches = new NavigationSearchController(worker, task -> Minecraft.getInstance().execute(task));
        repair = new ClientRouteRepair(worker, task -> Minecraft.getInstance().execute(task), accounting);
    }

    ClientNavigationService.Status status() {
        if (accessSuspended || !access.permitted()) return ClientNavigationService.Status.NONE;
        if (repair.active() || routeObstructed || replanning) return ClientNavigationService.Status.REROUTING;
        boolean continuation = playback.continuationPending();
        if (unreachable && (accepted == null || continuation)) return ClientNavigationService.Status.UNREACHABLE;
        if (failed && (accepted == null || continuation)) return ClientNavigationService.Status.UNAVAILABLE;
        if (continuation) return ClientNavigationService.Status.CONTINUING;
        if (accepted != null) return playback.elevationStatus();
        if (roadRetryAt != 0 || !awaiting.isEmpty() || !awaitingPaths.isEmpty()) return ClientNavigationService.Status.LOADING;
        return plan != null || retryOrdinary ? ClientNavigationService.Status.FINDING : ClientNavigationService.Status.NONE;
    }

    void access(NavigationAccessSnapshot snapshot) {
        if (snapshot.revision() <= access.revision()) return;
        access = snapshot;
        accessSuspended = false;
        if (snapshot.permitted() && physicalPlan() != null) NavigationPathRenderer.clear();
        else invalidate();
    }

    void suspendAccess() {
        accessSuspended = true;
        searchWait.clear();
        if (physicalPlan() != null) NavigationPathRenderer.clear();
        else invalidate();
    }

    void tick(Minecraft client) {
        tick++;
        var context = ClientSpatialState.context();
        var target = ClientSpatialState.target();
        var player = client.player;
        var level = client.level;
        if (player != null && context != null && ClientSpatialState.sequence() == manifest.contextSequence()
                && context.id().value().equals(manifest.matchId()) && (!access.permitted() || target == null))
            pages.prefetchOrigin(player.position());
        if (accessSuspended || !access.permitted()) return;
        if (player == null || level == null || context == null || target == null
                || !context.id().value().equals(manifest.matchId()) || ClientSpatialState.sequence() != manifest.contextSequence()
                || !context.dimension().equals(manifest.dimension())
                || !level.dimension().identifier().toString().equals(manifest.dimension())) {
            if (plan != null || accepted != null || retryOrdinary || roadRetryAt != 0 || replanning) invalidate();
            return;
        }

        var position = player.position();
        if (target.localOnly() || target.destination().contains(position.x, position.y, position.z)) {
            if (plan != null || accepted != null || retryOrdinary || roadRetryAt != 0 || replanning) invalidate();
            return;
        }

        var binding = new Binding(target, ClientBoundaryState.generation(), access.revision(), level);

        var feet = player.blockPosition();
        boolean climbing = ClientRouteConnectors.climbing(client);
        boolean airborne = !player.onGround() && !climbing;
        if (plan != null && !binding.equals(plan.binding()) || accepted != null && !binding.equals(accepted)) {
            if (canRebase(binding)) {
                if (searches.searching() || airborne) return;
                rebase(client, binding, position, climbing);
            } else invalidate();
        }
        if (accepted != null && followRoute(client, binding, position, airborne)) return;
        if (landingWindow != null) {
            if (!airborne) installWindow(landingWindow, client, plan, null);
            return;
        }

        if (!airborne && plan != null && (accepted == null || unreachable || failed)
                && plan.position().distanceToSqr(position) > (unreachable || failed ? 2.25 : 16)) {
            if (canRebase(binding)) {
                if (searches.searching()) return;
                rebase(client, binding, position, climbing);
            } else {
                boolean searchWasPending = !unreachable && !failed;
                if (searchWasPending && plan.roads() != null)
                    PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_PHYSICAL_FALLBACKS, 1);
                plan.trace(manifest, routeGeneration, "search origin moved", searchWasPending ? "try physical route" : "replan");
                clearSearch();
                retryOrdinary = searchWasPending;
            }
        }
        boolean retryRoads = roadsRetryDue();
        if (searches.searching() || !retryRoads && (tick < retryAt || failed)) return;
        if (airborne && (plan == null || retryRoads || unreachable)) return;
        var owner = SpatialWorkOwner.capture(client);
        if (owner == null) return;

        if (plan == null || retryRoads || unreachable && tick % 20 == 0) {
            if (attempt == null || !attempt.binding().equals(binding)) attempt = new RouteAttempt(binding, System.nanoTime());
            var region = new PositionRegion(target.destination(), target.objectId());
            boolean stableDestinations = PagedNavigationFile.stableDestinations(pages.identity().formatVersion());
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
            plan.trace(manifest, routeGeneration, "selected", useRoads ? "authored" : "physical");
        }
        schedule(client, owner, plan, null, false);
    }

    private boolean followRoute(Minecraft client, Binding binding, Vec3 position, boolean airborne) {
        playback.progress.update(playback.route, position, airborne);
        var landing = playback.upcomingLanding();
        if (landing != null && !landing.equals(prefetchedLanding)) {
            prefetchedLanding = landing;
            pages.prefetchLanding(position, landing);
        }

        if (tick % 10 == 0) {
            int blocked = ClientRouteConnectors.firstBlockedSegment(client, playback);
            routeObstructed = blocked >= 0;
            NavigationPathRenderer.clipAt(blocked);
        }
        if (routeObstructed || playback.progress.distanceSquared() > REJOIN_DISTANCE_SQUARED) {
            if (routeObstructed) NavigationPathRenderer.progress(playback.progress.segmentIndex(), playback.progress.fraction());
            if (airborne || rejoin(client, binding.target(), position)) return true;
            if (canRebase(binding)) {
                if (searches.searching()) return true;
                rebase(client, binding, position, ClientRouteConnectors.climbing(client));
            } else {
                clearRoute(routeObstructed);
                replanning = true;
            }
            return false;
        }

        if (repair.active()) repair.clear();
        advanceWindow(position, airborne, binding.target());
        NavigationPathRenderer.progress(playback.progress.segmentIndex(), playback.progress.fraction());
        ClientRouteConnectors.update(client, playback, position, manifest.dimension(), access.blockedPositions());
        var current = playback.current;
        boolean continueRoute = current != null && playback.next == null
            && current.shouldPrefetch(playback.windowProgress(), playback.progress.fraction());
        if (acceptedProducer != null && (continueRoute || acceptedProducer.planner() != null && pages.preloaded() && !reversePrepared)) {
            var owner = SpatialWorkOwner.capture(client);
            if (owner != null) schedule(client, owner, acceptedProducer, current, !continueRoute);
        }
        return plan == null && !roadsRetryDue() && !retryOrdinary;
    }

    private boolean rejoin(Minecraft client, GuidanceTarget target, Vec3 position) {
        var join = repair.rejoin(client, playback, position, manifest.dimension(), access.blockedPositions());
        if (join == null) return repair.active();
        var candidate = playback.splice(join);
        var projection = new NavigationRouteProgress();
        projection.update(candidate, position);
        if (projection.distanceSquared() > REJOIN_DISTANCE_SQUARED
                || !join.direct() && !ClientRouteConnectors.clear(client, candidate, projection, position, manifest.dimension(), access.blockedPositions()))
            return false;
        playback.repair(candidate, projection, join);
        routeObstructed = false;
        routeGeneration = ClientNavigationService.nextRouteGeneration();
        chargeRoute();
        repair.trackDisplay(manifest.contextSequence(), routeGeneration, join.direct());
        render(target);
        return true;
    }

    private boolean roadsRetryDue() { return roadRetryAt != 0 && tick - roadRetryAt >= 0; }

    private ClientNavigationPlan physicalPlan() {
        var active = plan == null ? acceptedProducer : plan;
        return active != null && active.planner() != null ? active : null;
    }

    private boolean canRebase(Binding next) {
        var source = physicalPlan();
        return source != null && source.binding().sameDestination(next);
    }

    private void rebase(Minecraft client, Binding binding, Vec3 position, boolean climbing) {
        var source = physicalPlan();
        if (source == acceptedProducer) {
            acceptedProducer = null;
            scratch = acceptedScratch;
            acceptedScratch = null;
        }
        clearRoute(routeObstructed && binding.equals(accepted));
        replanning = true;
        var seed = ClientNavigationObstacleTracker.seedGeometry(client.level, client.player.blockPosition());
        plan = new ClientNavigationPlan(++requestSequence, binding, position, source.obstacles(), source.planner(), null, source.retirement());
        rebase = new Rebase(seed, climbing);
        attempt = new RouteAttempt(binding, System.nanoTime());
        resetPending();
    }

    private boolean acceptsCompletion(Minecraft client, SpatialWorkOwner owner, ClientNavigationPlan request,
            NavigationAccessSnapshot overlay, RouteWindow previous) {
        var binding = request.binding();
        boolean owned = previous == null ? request == plan : request == acceptedProducer && previous == playback.current;
        return owned && !accessSuspended && overlay == access && owner.current() && client.level == binding.level()
            && binding.boundaryGeneration() == ClientBoundaryState.generation()
            && Objects.equals(binding.target(), ClientSpatialState.target());
    }

    void assetsReady(Minecraft client, ClientNavigationPages source) {
        if (source != pages || searches.searching() || accessSuspended || !access.permitted()) return;
        var owner = SpatialWorkOwner.capture(client);
        if (owner == null) return;
        if (plan != null && (!awaiting.isEmpty() || !awaitingPaths.isEmpty())) resumeInitial(client, owner, plan, access);
        if (acceptedProducer != null && !awaitingRoadWindow.isEmpty() && pages.pathsReady(awaitingRoadWindow)
                && acceptsCompletion(client, owner, acceptedProducer, access, playback.current))
            schedule(client, owner, acceptedProducer, playback.current, false);
    }

    private void resumeInitial(Minecraft client, SpatialWorkOwner owner, ClientNavigationPlan request,
            NavigationAccessSnapshot overlay) {
        if (landingWindow != null || unreachable || failed || client.player == null
                || request.position().distanceToSqr(client.player.position()) > 16
                || !acceptsCompletion(client, owner, request, overlay, null)) return;
        if (pages.ready(awaiting) && pages.pathsReady(awaitingPaths)) schedule(client, owner, request, null, false);
    }

    private void schedule(Minecraft client, SpatialWorkOwner owner, ClientNavigationPlan request, RouteWindow previous, boolean warm) {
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
        var nextStart = previous == null ? rebase : null;
        int budget = ConfigStore.loadNavigationSettings().maxVisitedNodes();
        var searchStage = warm ? PerformanceStage.NAVIGATION_PHYSICAL_WARMUP
            : request.roads() == null ? PerformanceStage.NAVIGATION_PHYSICAL_SEARCH_SLICE : PerformanceStage.NAVIGATION_ROAD_SEARCH_SLICE;
        long submitted = System.nanoTime();
        if (previous == null) searchWait.resume(submitted, PerformanceRegistry.shared);
        searches.request(() -> request.advance(budget, previous, warm, nextStart, overlay, searchStage, submitted), outcome -> {
            scheduled = null;
            if (!acceptsCompletion(client, owner, request, overlay, previous)) return;
            if (nextStart != null) rebase = null;
            PerformanceRegistry.shared.recordWall(searchStage, System.nanoTime() - submitted);
            if (previous == null) {
                awaiting = Set.of();
                awaitingPaths = Set.of();
            } else awaitingRoadWindow = Set.of();
            (previous == null ? scratch : acceptedScratch).resize(outcome.units());
            switch (outcome) {
                case Outcome.Warm(var finished, var ignored) -> reversePrepared = finished;
                case Outcome.Ordinary(var result, var ignored) -> {
                    switch (result) {
                        case PagedRouteResult.Ready(var candidate) -> installWindow(candidate, client, request, previous);
                        case PagedRouteResult.Searching(var state) -> install(state, client, request);
                    }
                }
                case Outcome.Road(var result, var ignored, var diagnostic) -> {
                    if (diagnostic != null && !(result instanceof PathJourneyPlanner.Result.Incomplete))
                        request.trace(manifest, routeGeneration, diagnostic.stage().name(), diagnostic);
                    installRoad(result, client, request, previous);
                }
            }
            if (previous == null && request == plan && landingWindow == null && !unreachable) {
                var waitStage = pages.ready(awaiting) && pages.pathsReady(awaitingPaths)
                    ? PerformanceStage.NAVIGATION_SEARCH_RESUBMIT_WAIT : PerformanceStage.NAVIGATION_DEPENDENCY_WAIT;
                searchWait.pause(waitStage, System.nanoTime());
                if (waitStage == PerformanceStage.NAVIGATION_SEARCH_RESUBMIT_WAIT) resumeInitial(client, owner, request, overlay);
            }
        }, failure -> {
            scheduled = null;
            if (!acceptsCompletion(client, owner, request, overlay, previous)) return;
            if (failure instanceof RejectedExecutionException) return;
            if (warm) {
                reversePrepared = true;
                request.trace(manifest, routeGeneration, "reverse preparation failed", failure);
                return;
            }
            var assetKind = NavigationAssetException.kindOf(failure);
            if (assetKind == NavigationAssetException.Kind.TRANSIENT_TRANSFER) {
                request.trace(manifest, routeGeneration, "asset transfer retry", assetKind);
                if (previous != null) clearAcceptedProducer();
                else clearSearch();
                retryAt = tick + ClientNavigationDownloads.RETRY_COOLDOWN_TICKS;
                if (request.roads() == null) retryOrdinary = true;
                else roadRetryAt = retryAt;
                return;
            }
            request.trace(manifest, routeGeneration, "search failed", assetKind == null ? failure.getClass().getSimpleName() : assetKind);
            if (previous != null) clearRoute(false);
            clearSearch();
            discardAttempt();
            if (request.roads() != null) roadRetryAt = 0;
            failed = true;
            plan = new ClientNavigationPlan(request.id(), request.binding(), request.position(), request.obstacles(), null, null, null);
            Veiled.LOGGER.warn("Paged navigation search failed", failure);
            ClientDiagnostics.error(DiagnosticFailurePoint.NAVIGATION_SEARCH, failure);
        }, request.retainWork());
    }

    private void installRoad(PathJourneyPlanner.Result result, Minecraft client, ClientNavigationPlan request, RouteWindow previous) {
        switch (result) {
            case PathJourneyPlanner.Result.AwaitingPhysical(var pages) -> {
                request.trace(manifest, routeGeneration, "waiting for physical pages", pages);
                awaiting = pages;
                this.pages.request(pages, this.pages.currentTick());
            }
            case PathJourneyPlanner.Result.AwaitingPaths(var missing) -> {
                request.trace(manifest, routeGeneration, "waiting for road pages", missing);
                if (previous == null) awaitingPaths = missing;
                else awaitingRoadWindow = missing;
                pages.requestPaths(missing);
            }
            case PathJourneyPlanner.Result.Ready(var candidate) -> installWindow(candidate, client, request, previous);
            case PathJourneyPlanner.Result.NotApplicable _, PathJourneyPlanner.Result.ResourceUnavailable _ -> {
                request.trace(manifest, routeGeneration, "authored route unavailable", result);
                roadRetryAt = 0;
                if (previous != null) clearAcceptedProducer();
                startOrdinary(client, request);
            }
            case PathJourneyPlanner.Result.Incomplete ignored -> {}
        }
    }

    private void installWindow(RouteWindow candidate, Minecraft client, ClientNavigationPlan request, RouteWindow previous) {
        if (previous == null) {
            var player = client.player;
            if (player != null && !player.onGround() && !ClientRouteConnectors.climbing(client)) {
                landingWindow = candidate;
                return;
            }
            landingWindow = null;
            if (!installRoute(candidate.route(), client, request.binding())) return;
            roadRetryAt = 0;
            playback.current = candidate;
            if (candidate.last() && request.planner() == null) clearSearch();
            else {
                acceptedProducer = request;
                acceptedScratch = scratch;
                plan = null;
                scratch = null;
            }
            render(request.binding().target());
        } else {
            playback.next = candidate;
            if (candidate.last() && request.planner() == null) clearAcceptedProducer();
            chargeRoute();
            request.trace(manifest, routeGeneration, "window ready", candidate.startSegment());
        }
    }

    private void startOrdinary(Minecraft client, ClientNavigationPlan request) {
        PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_PHYSICAL_FALLBACKS, 1);
        clearSearch();
        if (accepted != null && playback.current == null) return;
        var player = client.player;
        if (player == null) return;
        var feet = player.blockPosition();
        boolean climbing = ClientRouteConnectors.climbing(client);
        if (!player.onGround() && !climbing) {
            retryOrdinary = true;
            return;
        }

        var position = player.position();
        var seed = ClientNavigationObstacleTracker.seedGeometry(client.level, feet);
        var retirement = ClientNavigationRetirement.reserve();
        if (retirement == null) {
            retryOrdinary = true;
            return;
        }
        createPlan(request.binding(), new PositionRegion(request.binding().target().destination()), null,
            position, climbing, seed, retirement);
        plan.trace(manifest, routeGeneration, "selected", "physical fallback");
    }

    private void createPlan(Binding binding, PositionRegion region, DestinationKey authored, Vec3 position, boolean climbing,
            NavigationSeedGeometry seed, ClientNavigationRetirement.Ticket retirement) {
        try {
            var movement = ClientBoundaryState.collisionPlan(ClientSpatialState.context(), manifest.dimension());
            var planner = authored == null
                ? new PagedNavigationPlanner(pages, region, position, climbing, seed, movement, access.blockedPositions()) : null;
            var roads = authored == null ? null : new PathJourneyPlanner(pages.pathAccess(), pages, authored,
                region.target(), position, climbing, seed, movement, access.blockedPositions());
            plan = new ClientNavigationPlan(++requestSequence, binding, position, seed.obstacles(), planner, roads, retirement);
        } catch (RuntimeException | Error failure) {
            retirement.releaseUnused();
            throw failure;
        }
        scratch = accounting.retain(NavigationAccounting.Kind.TEMPORARY_UNITS, plan.retainedUnits());
        if (authored != null) pages.prefetchJourney(authored, position);
    }

    private void advanceWindow(Vec3 position, boolean airborne, GuidanceTarget target) {
        if (!playback.advance(position, airborne)) return;
        chargeRoute();
        render(target);
    }

    private void chargeRoute() {
        long units = playback.retainedUnits();
        if (residentRoute == null) residentRoute = accounting.retain(NavigationAccounting.Kind.TEMPORARY_UNITS, units);
        else residentRoute.resize(units);
    }

    private void install(NavigationSearchResult result, Minecraft client, ClientNavigationPlan request) {
        switch (result) {
            case NavigationSearchResult.AwaitingPages(var missing) -> {
                awaiting = missing;
                pages.request(missing, pages.currentTick());
            }
            case NavigationSearchResult.Found found -> {
                if (installRoute(found.route(), client, request.binding())) {
                    clearSearch();
                    render(request.binding().target());
                }
            }
            case NavigationSearchResult.NoStartingNode ignored -> {
                clearSearch();
                retryOrdinary = true;
                retryAt = tick + 20;
            }
            case NavigationSearchResult.Unreachable ignored -> {
                request.trace(manifest, routeGeneration, "physical route unavailable", result);
                unreachable = true;
                discardAttempt();
            }
            case NavigationSearchResult.Incomplete(var prefetch) -> pages.request(prefetch, pages.currentTick());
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
        projection.update(candidate, position, !player.onGround());
        if (projection.distanceSquared() > 2.25
                || !ClientRouteConnectors.clear(client, candidate, projection, position, manifest.dimension(), access.blockedPositions())) {
            plan.trace(manifest, routeGeneration, "adoption rejected", "current corridor invalid");
            if (plan.roads() != null) startOrdinary(client, plan);
            else if (plan.position().distanceToSqr(position) > 2.25)
                rebase(client, binding, position, ClientRouteConnectors.climbing(client));
            else clearSearch();
            return false;
        }
        clearRoute(false);
        accepted = binding;
        routeGeneration = ClientNavigationService.nextRouteGeneration();
        playback.progress = projection;
        playback.route = candidate;
        chargeRoute();
        if (attempt != null) {
            long acceptedAt = System.nanoTime();
            PerformanceRegistry.shared.recordWall(PerformanceStage.NAVIGATION_FIRST_ROUTE, acceptedAt - attempt.started());
            NavigationPathRenderer.trackFirstDraw(manifest.contextSequence(), routeGeneration, attempt.started(),
                acceptedAt, PerformanceStage.NAVIGATION_FIRST_DRAW);
            attempt = null;
        }
        plan.trace(manifest, routeGeneration, "accepted", candidate.segments().size());
        return true;
    }

    private void render(GuidanceTarget target) {
        var window = playback.repaired() ? null : playback.current;
        NavigationPathRenderer.update(new GuidanceRoute(manifest.contextSequence(), manifest.dimension(), target, playback.route,
            routeGeneration, window == null ? 0 : window.startSegment(), window == null ? 0 : window.startDistance()));
        NavigationPathRenderer.progress(playback.progress.segmentIndex(), playback.progress.fraction());
    }

    private void cancelWork(ClientNavigationPlan request) {
        if (request == null || request != scheduled) return;
        searches.cancel();
        scheduled = null;
    }

    private void releasePlanner(ClientNavigationPlan request, NavigationAccounting.Charge charge) {
        if (request == null || request.planner() == null && request.roads() == null) return;
        var receipt = request.retirement().retire(request.id(),
            request.roads() == null ? request.planner()::retire : request.roads()::retire,
            () -> { if (charge != null) charge.close(); });
        retirements.add(receipt);
        receipt.thenRun(() -> retirements.remove(receipt));
    }

    void invalidate() {
        clearRoute(false);
        clearSearch();
        pages.cancelRequests();
        attempt = null;
        roadRetryAt = 0;
    }

    private void clearSearch() {
        cancelWork(plan);
        releasePlanner(plan, scratch);
        plan = null;
        rebase = null;
        scratch = null;
        resetPending();
    }

    private void resetPending() {
        searchWait.clear();
        landingWindow = null;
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

    private void discardAttempt() {
        attempt = null;
        replanning = false;
        if (accepted == null) NavigationPathRenderer.clear();
    }

    private void clearRoute(boolean retainPrefix) {
        clearAcceptedProducer();
        repair.clear();
        prefetchedLanding = null;
        pages.clearLandingPrefetch();
        routeObstructed = false;
        replanning = false;
        reversePrepared = false;
        playback.clear();
        accepted = null;
        if (residentRoute != null) residentRoute.close();
        residentRoute = null;
        if (!retainPrefix) NavigationPathRenderer.clear();
    }

    java.util.concurrent.CompletableFuture<Void> retire() {
        if (shutdown != null) return shutdown.copy();
        invalidate();
        var workerSettlement = searches.retire();
        shutdown = java.util.concurrent.CompletableFuture.allOf(workerSettlement, repair.retire(),
            java.util.concurrent.CompletableFuture.allOf(retirements.toArray(java.util.concurrent.CompletableFuture[]::new)));
        return shutdown.copy();
    }

    @Override public void close() { retire(); }
}
