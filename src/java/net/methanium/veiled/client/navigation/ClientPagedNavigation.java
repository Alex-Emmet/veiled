package net.methanium.veiled.client.navigation;

import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.boundary.ClientBoundaryState;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.client.navigation.ClientNavigationPages.Dependencies;
import net.methanium.veiled.client.navigation.ClientNavigationPages.PathPages;
import net.methanium.veiled.client.navigation.ClientNavigationPages.PhysicalPages;
import net.methanium.veiled.client.navigation.ClientNavigationPages.Ready;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Admission;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Failed;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.InitialAdmission;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Negative;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.NegativeKind;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.RebaseAdmission;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Terminal;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Authored;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Binding;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Physical;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Outcome;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Rebase;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.RouteAttempt;
import net.methanium.veiled.client.navigation.ClientRoutePresentation.AcceptedRoute;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.client.session.SpatialWorkOwner;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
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
    private record Submission(ClientNavigationPlan plan, SpatialWorkOwner owner, NavigationAccessSnapshot access,
            RouteWindow previous, PendingNavigationRequest pending) {}

    private final NavigationManifestPayload manifest;
    private final ClientNavigationPages pages;
    private final NavigationSearchController searches;
    private final ClientRouteRepair repair;
    private final NavigationAccounting accounting;
    private final java.util.concurrent.ConcurrentLinkedQueue<java.util.concurrent.CompletableFuture<Void>> retirements
        = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private java.util.concurrent.CompletableFuture<Void> shutdown;
    private final ClientRoutePresentation presentation;
    private final ClientRoutePlayback playback;
    private final ClientNavigationObservation.Sampler observations = new ClientNavigationObservation.Sampler();

    private NavigationAccessSnapshot access = new NavigationAccessSnapshot(0, false, Set.of());
    private AcceptedRoute accepted;
    private Admission admission;
    private Vec3 prefetchedLanding;
    private long requestSequence;
    private RouteAttempt attempt;
    private PendingNavigationRequest pending;
    private Submission scheduled;
    private int retryAt, tick;
    private int roadRetryAt;
    private Terminal terminal;

    private boolean unreachable() { return terminal instanceof Negative negative && negative.kind() == NegativeKind.UNREACHABLE; }
    private boolean failed() { return terminal instanceof Failed; }
    private boolean accessSuspended;
    private boolean retryOrdinary;
    private boolean routeObstructed;
    private boolean replanning;

    ClientPagedNavigation(NavigationManifestPayload manifest, ClientNavigationPages pages,
            Executor worker, NavigationAccounting accounting) {
        this.manifest = manifest;
        this.pages = pages;
        this.accounting = accounting;
        presentation = new ClientRoutePresentation(manifest, accounting);
        playback = presentation.playback;
        searches = new NavigationSearchController(worker, task -> Minecraft.getInstance().execute(task));
        repair = new ClientRouteRepair(worker, task -> Minecraft.getInstance().execute(task), accounting);
    }

    ClientNavigationService.Status status() {
        if (accessSuspended || !access.permitted()) return ClientNavigationService.Status.NONE;
        if (repair.active() || routeObstructed || replanning) return ClientNavigationService.Status.REROUTING;
        boolean continuation = playback.continuationPending();
        if (unreachable() && (accepted == null || continuation)) return ClientNavigationService.Status.UNREACHABLE;
        if (failed() && (accepted == null || continuation)) return ClientNavigationService.Status.UNAVAILABLE;
        if (continuation) return ClientNavigationService.Status.CONTINUING;
        if (accepted != null) return playback.elevationStatus();
        if (roadRetryAt != 0 || pending != null && pending.dependencies != Ready.INSTANCE) return ClientNavigationService.Status.LOADING;
        return pending != null || retryOrdinary || admission != null ? ClientNavigationService.Status.FINDING : ClientNavigationService.Status.NONE;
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
        if (pending != null) pending.wait.clear();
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
        var position = player == null ? null : player.position();
        if (player == null || level == null || context == null || target == null
                || !context.id().value().equals(manifest.matchId()) || ClientSpatialState.sequence() != manifest.contextSequence()
                || !context.dimension().equals(manifest.dimension())
                || !level.dimension().identifier().toString().equals(manifest.dimension())
                || target.localOnly() || target.destination().contains(position.x, position.y, position.z)) {
            if (pending != null || accepted != null || terminal != null || admission != null || retryOrdinary || roadRetryAt != 0 || replanning) invalidate();
            return;
        }

        var binding = new Binding(target, ClientBoundaryState.generation(), access.revision(), level);

        boolean climbing = ClientRouteConnectors.climbing(client);
        boolean airborne = !player.onGround() && !climbing;
        if (admission != null && !admission.binding().equals(binding)) admission = null;
        if (admission instanceof RebaseAdmission(var ignored, var source)) {
            if (source != physicalPlan()) admission = null;
            else if (searches.searching() || airborne || !rebase(client, binding, position, climbing)) return;
        }
        if (pending != null && !binding.equals(pending.plan.binding()) || accepted != null && !binding.equals(accepted.binding)) {
            if (canRebase(binding)) {
                if (searches.searching() || airborne) return;
                if (!rebase(client, binding, position, climbing)) return;
            } else invalidate();
        }
        if (terminal != null && !airborne && (!binding.equals(terminal.binding())
                || terminal.position().distanceToSqr(position) > 2.25
                || terminal instanceof Negative negative && tick % 20 == 0
                    && negative.observation() != observation(client).revision())) {
            if (pending != null && canRebase(binding)) {
                if (searches.searching() || !rebase(client, binding, position, climbing)) return;
            } else {
                boolean ordinary = terminal instanceof Negative;
                clearSearch();
                retryOrdinary = ordinary;
            }
        }
        if (accepted != null && followRoute(client, binding, position, airborne)) return;
        if (pending != null && pending.landing != null) {
            if (!airborne) installWindow(pending.landing, client, pending.plan, null);
            return;
        }

        if (!airborne && pending != null && terminal == null && accepted == null
                && pending.plan.position().distanceToSqr(position) > 16) {
            if (canRebase(binding)) {
                if (searches.searching()) return;
                if (!rebase(client, binding, position, climbing)) return;
            } else {
                if (!pending.plan.physical()) PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_PHYSICAL_FALLBACKS, 1);
                pending.plan.trace(manifest, presentation.generation(), "search origin moved", "try physical route");
                clearSearch();
                retryOrdinary = true;
            }
        }
        boolean retryRoads = roadsRetryDue();
        if (searches.searching() || !retryRoads && (tick < retryAt || terminal != null)) return;
        if (airborne && (pending == null || retryRoads || unreachable())) return;
        var owner = SpatialWorkOwner.capture(client);
        if (owner == null) return;

        if (pending == null || retryRoads) {
            if (attempt == null || !attempt.binding().equals(binding)) attempt = new RouteAttempt(binding, System.nanoTime());
            var region = new PositionRegion(target.destination(), target.objectId());
            boolean stableDestinations = PagedNavigationFile.stableDestinations(pages.identity().formatVersion());
            boolean ordinary = !retryRoads && retryOrdinary;
            var pathAccess = pages.pathAccess();
            boolean useRoads = !ordinary && pathAccess.hasCatalogue() && (!stableDestinations || region.objectId() != null);
            var retirement = ClientNavigationRetirement.reserve();
            if (retirement == null) {
                admission = new InitialAdmission(binding);
                return;
            }
            if (retryRoads) roadRetryAt = 0;
            clearSearch();
            DestinationKey authored = useRoads ? (stableDestinations ? DestinationKey.authored(region) : DestinationKey.of(region)) : null;
            createPlan(binding, region, authored, position, climbing, observation(client), retirement);
            pending.plan.trace(manifest, presentation.generation(), "selected", useRoads ? "authored" : "physical");
        }
        schedule(client, owner, pending.plan, null, false);
    }

    private boolean followRoute(Minecraft client, Binding binding, Vec3 position, boolean airborne) {
        playback.progress.update(playback.route, position, airborne);
        var landing = playback.upcomingLanding();
        if (landing != null && !landing.equals(prefetchedLanding)) {
            prefetchedLanding = landing;
            pages.prefetchLanding(position, landing);
        }

        if (tick % 10 == 0) {
            int blocked = ClientRouteConnectors.firstBlockedSegment(playback, observation(client).seed());
            routeObstructed = blocked >= 0;
            NavigationPathRenderer.clipAt(blocked);
        }
        if (routeObstructed || playback.progress.distanceSquared() > ClientRouteRepair.REJOIN_DISTANCE_SQUARED) {
            if (routeObstructed) NavigationPathRenderer.progress(playback.progress.segmentIndex(), playback.progress.fraction());
            if (airborne || rejoin(client, binding.target(), position)) return true;
            if (canRebase(binding)) {
                if (searches.searching()) return true;
                if (!rebase(client, binding, position, ClientRouteConnectors.climbing(client))) return true;
            } else {
                clearRoute(routeObstructed);
                replanning = true;
            }
            return false;
        }

        if (repair.active()) repair.clear();
        presentation.advance(position, airborne, binding.target());
        NavigationPathRenderer.progress(playback.progress.segmentIndex(), playback.progress.fraction());
        ClientRouteConnectors.update(client, playback, position, manifest.dimension(), access.blockedPositions(), () -> observation(client).seed());
        var current = playback.current;
        boolean continueRoute = current != null && playback.next == null
            && current.shouldPrefetch(playback.windowProgress(), playback.progress.fraction());
        var producer = accepted.producer;
        if (producer != null && (continueRoute || producer.physical() && pages.preloaded() && !accepted.reversePrepared)) {
            var owner = SpatialWorkOwner.capture(client);
            if (owner != null) schedule(client, owner, producer, current, !continueRoute);
        }
        return pending == null && !roadsRetryDue() && !retryOrdinary;
    }

    private boolean rejoin(Minecraft client, GuidanceTarget target, Vec3 position) {
        var result = repair.rejoin(client, playback, position, manifest.dimension(), access.blockedPositions(), () -> observation(client).seed());
        if (result == null) return repair.active();
        routeObstructed = false;
        presentation.repair(result, target, repair);
        return true;
    }

    private boolean roadsRetryDue() { return roadRetryAt != 0 && tick - roadRetryAt >= 0; }

    private ClientNavigationPlan physicalPlan() {
        var active = pending != null ? pending.plan : accepted == null ? null : accepted.producer;
        return active != null && active.physical() ? active : null;
    }

    private boolean canRebase(Binding next) {
        var source = physicalPlan();
        return source != null && source.binding().sameDestination(next);
    }

    private ClientNavigationObservation observation(Minecraft client) {
        return observations.at(client.level, pages.currentTick(), client.player.blockPosition());
    }

    private boolean rebase(Minecraft client, Binding binding, Vec3 position, boolean climbing) {
        var source = physicalPlan();
        var observed = observation(client);
        boolean reusable = source.observation().level() == observed.level() && source.observation().seed().equals(observed.seed());
        var ticket = reusable ? null : ClientNavigationRetirement.reserve();
        if (!reusable && ticket == null) {
            admission = new RebaseAdmission(binding, source);
            replanning = true;
            return false;
        }

        boolean retainPrefix = routeObstructed && accepted != null && binding.equals(accepted.binding);
        if (reusable) {
            if (accepted != null && source == accepted.producer) accepted.producer = null;
            clearRoute(retainPrefix);
            pending = new PendingNavigationRequest(new ClientNavigationPlan(++requestSequence, binding, position, observed, source.owner()));
            resetPending();
            pending.rebase = new Rebase(observed.seed(), climbing);
        } else {
            clearSearch();
            clearRoute(retainPrefix);
            var target = binding.target();
            createPlan(binding, new PositionRegion(target.destination(), target.objectId()), null, position, climbing, observed, ticket);
        }
        replanning = true;
        attempt = new RouteAttempt(binding, System.nanoTime());
        return true;
    }

    private boolean acceptsCompletion(Minecraft client, Submission submission) {
        var request = submission.plan();
        var binding = request.binding();
        boolean owned = submission.previous() == null ? submission.pending() == pending
            : accepted != null && request == accepted.producer && submission.previous() == playback.current;
        return owned && !accessSuspended && submission.access() == access && submission.owner().current()
            && client.level == binding.level() && binding.boundaryGeneration() == ClientBoundaryState.generation()
            && Objects.equals(binding.target(), ClientSpatialState.target());
    }

    private void waitFor(RouteWindow previous, Dependencies needed) {
        if (previous == null) pending.dependencies = needed;
        else accepted.dependencies = needed;
        pages.request(needed);
    }

    void assetsReady(Minecraft client, ClientNavigationPages source) {
        if (source != pages || searches.searching() || accessSuspended || !access.permitted()) return;
        var owner = SpatialWorkOwner.capture(client);
        if (owner == null) return;
        if (pending != null && pending.dependencies != Ready.INSTANCE)
            resumeInitial(client, new Submission(pending.plan, owner, access, null, pending));
        if (accepted != null && accepted.producer != null && accepted.dependencies != Ready.INSTANCE
                && pages.ready(accepted.dependencies) && playback.current != null) {
            var submission = new Submission(accepted.producer, owner, access, playback.current, null);
            if (acceptsCompletion(client, submission)) schedule(client, owner, accepted.producer, playback.current, false);
        }
    }

    private void resumeInitial(Minecraft client, Submission submission) {
        var request = submission.plan();
        var initial = submission.pending();
        if (initial.landing != null || terminal != null || client.player == null
                || request.position().distanceToSqr(client.player.position()) > 16
                || !acceptsCompletion(client, submission)) return;
        if (pages.ready(initial.dependencies)) schedule(client, submission.owner(), request, null, false);
    }

    private void schedule(Minecraft client, SpatialWorkOwner owner, ClientNavigationPlan request, RouteWindow previous, boolean warm) {
        if (searches.searching() || admission != null) return;
        if (previous == null && terminal != null) return;
        var initial = previous == null ? pending : null;
        var needed = previous == null ? initial.dependencies : accepted.dependencies;
        if (!pages.ready(needed)) {
            pages.request(needed);
            return;
        }
        var submission = new Submission(request, owner, access, previous, initial);
        scheduled = submission;
        var overlay = submission.access();
        var nextStart = initial == null ? null : initial.rebase;
        int budget = NavigationGraphReceiver.settings().maxVisitedNodes();
        var searchStage = warm ? PerformanceStage.NAVIGATION_PHYSICAL_WARMUP
            : request.physical() ? PerformanceStage.NAVIGATION_PHYSICAL_SEARCH_SLICE : PerformanceStage.NAVIGATION_ROAD_SEARCH_SLICE;
        long submitted = System.nanoTime();
        if (initial != null) initial.wait.resume(submitted, PerformanceRegistry.shared);
        searches.request(checkpoint -> request.advance(budget, previous, warm, nextStart, overlay, searchStage, submitted, checkpoint), outcome -> {
            scheduled = null;
            if (!acceptsCompletion(client, submission)) return;
            if (nextStart != null) initial.rebase = null;
            PerformanceRegistry.shared.recordWall(searchStage, System.nanoTime() - submitted);
            if (initial != null) initial.dependencies = Ready.INSTANCE;
            else accepted.dependencies = Ready.INSTANCE;
            request.resize(outcome.units());
            switch (outcome) {
                case Outcome.Warm(var finished, var ignored) -> accepted.reversePrepared = finished;
                case Outcome.Ordinary(var result, var ignored) -> {
                    switch (result) {
                        case PagedRouteResult.Ready(var candidate) -> installWindow(candidate, client, request, previous);
                        case PagedRouteResult.Searching(var state) -> install(state, client, request, previous);
                    }
                }
                case Outcome.Road(var result, var ignored, var diagnostic) -> {
                    if (diagnostic != null && !(result instanceof PathJourneyPlanner.Result.Incomplete))
                        request.trace(manifest, presentation.generation(), diagnostic.stage().name(), diagnostic);
                    installRoad(result, client, request, previous);
                }
            }
            if (initial != null && initial == pending && initial.landing == null && !unreachable()) {
                var waitStage = pages.ready(initial.dependencies)
                    ? PerformanceStage.NAVIGATION_SEARCH_RESUBMIT_WAIT : PerformanceStage.NAVIGATION_DEPENDENCY_WAIT;
                initial.wait.pause(waitStage, System.nanoTime());
                if (waitStage == PerformanceStage.NAVIGATION_SEARCH_RESUBMIT_WAIT) resumeInitial(client, submission);
            }
        }, failure -> {
            scheduled = null;
            if (!acceptsCompletion(client, submission)) return;
            if (failure instanceof RejectedExecutionException) return;
            var assetKind = NavigationAssetException.kindOf(failure);
            if (assetKind == NavigationAssetException.Kind.TRANSIENT_TRANSFER) {
                request.trace(manifest, presentation.generation(), "asset transfer retry", assetKind);
                if (previous != null) clearAcceptedProducer();
                else clearSearch();
                retryAt = tick + ClientNavigationDownloads.RETRY_COOLDOWN_TICKS;
                if (request.physical()) retryOrdinary = true;
                else roadRetryAt = retryAt;
                return;
            }
            if (warm) {
                accepted.reversePrepared = true;
                request.trace(manifest, presentation.generation(), "reverse preparation failed", failure);
                return;
            }
            request.trace(manifest, presentation.generation(), "search failed", assetKind == null ? failure.getClass().getSimpleName() : assetKind);
            if (previous != null) clearRoute(false);
            clearSearch();
            discardAttempt();
            if (!request.physical()) roadRetryAt = 0;
            terminal = new Failed(request.binding(), request.position(), failure);
            Veiled.LOGGER.warn("Paged navigation search failed", failure);
            ClientDiagnostics.error(DiagnosticFailurePoint.NAVIGATION_SEARCH, failure);
        }, request.retainWork());
    }

    private void installRoad(PathJourneyPlanner.Result result, Minecraft client, ClientNavigationPlan request, RouteWindow previous) {
        switch (result) {
            case PathJourneyPlanner.Result.AwaitingPhysical(var pages) -> {
                request.trace(manifest, presentation.generation(), "waiting for physical pages", pages);
                waitFor(previous, new PhysicalPages(pages));
            }
            case PathJourneyPlanner.Result.AwaitingPaths(var missing) -> {
                request.trace(manifest, presentation.generation(), "waiting for road pages", missing);
                waitFor(previous, new PathPages(missing));
            }
            case PathJourneyPlanner.Result.Ready(var candidate) -> installWindow(candidate, client, request, previous);
            case PathJourneyPlanner.Result.NotApplicable _, PathJourneyPlanner.Result.ResourceUnavailable _ -> {
                request.trace(manifest, presentation.generation(), "authored route unavailable", result);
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
                pending.landing = candidate;
                return;
            }
            pending.landing = null;
            if (!installRoute(candidate.route(), client, request.binding())) return;
            roadRetryAt = 0;
            playback.current = candidate;
            if (candidate.last() && !request.physical()) clearSearch();
            else {
                accepted.producer = request;
                pending = null;
            }
            presentation.render(request.binding().target());
        } else {
            playback.next = candidate;
            if (candidate.last() && !request.physical()) clearAcceptedProducer();
            presentation.charge();
            request.trace(manifest, presentation.generation(), "window ready", candidate.startSegment());
        }
    }

    private void startOrdinary(Minecraft client, ClientNavigationPlan request) {
        PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_PHYSICAL_FALLBACKS, 1);
        clearSearch();
        if (accepted != null && playback.current == null) return;
        var player = client.player;
        if (player == null) return;
        boolean climbing = ClientRouteConnectors.climbing(client);
        if (!player.onGround() && !climbing) {
            retryOrdinary = true;
            return;
        }

        var position = player.position();
        var retirement = ClientNavigationRetirement.reserve();
        if (retirement == null) {
            admission = new InitialAdmission(request.binding());
            retryOrdinary = true;
            return;
        }
        createPlan(request.binding(), new PositionRegion(request.binding().target().destination()), null,
            position, climbing, observation(client), retirement);
        pending.plan.trace(manifest, presentation.generation(), "selected", "physical fallback");
    }

    private void createPlan(Binding binding, PositionRegion region, DestinationKey authored, Vec3 position, boolean climbing,
            ClientNavigationObservation observed, ClientNavigationRetirement.Ticket retirement) {
        var movement = ClientBoundaryState.collisionPlan(ClientSpatialState.context(), manifest.dimension());
        ClientNavigationPlan.Backend backend;
        try {
            backend = authored == null
                ? new Physical(new PagedNavigationPlanner(pages, region, position, climbing, observed.seed(), movement, access.blockedPositions()))
                : new Authored(new PathJourneyPlanner(pages.pathAccess(), pages, authored, region.target(), position,
                    climbing, observed.seed(), movement, access.blockedPositions()));
        } catch (RuntimeException | Error failure) {
            retirement.releaseUnused();
            throw failure;
        }
        long id = ++requestSequence;
        try {
            pending = new PendingNavigationRequest(new ClientNavigationPlan(id, binding, position, observed,
                new ClientNavigationPlan.Owner(backend, retirement, accounting)));
        } catch (RuntimeException | Error failure) {
            trackRetirement(retirement.retire(id, backend.planner()::retire, () -> {}));
            throw failure;
        }
        if (authored != null) pages.prefetchJourney(authored, position);
    }

    private void install(NavigationSearchResult result, Minecraft client, ClientNavigationPlan request, RouteWindow previous) {
        switch (result) {
            case NavigationSearchResult.AwaitingPages(var missing) -> waitFor(previous, new PhysicalPages(missing));
            case NavigationSearchResult.Found found -> {
                if (installRoute(found.route(), client, request.binding())) {
                    clearSearch();
                    presentation.render(request.binding().target());
                }
            }
            case NavigationSearchResult.NoStartingNode ignored -> {
                clearSearch();
                retryOrdinary = true;
                terminal = new Negative(request.binding(), request.position(), request.observation().revision(), NegativeKind.NO_START);
            }
            case NavigationSearchResult.Unreachable ignored -> {
                request.trace(manifest, presentation.generation(), "physical route unavailable", result);
                terminal = new Negative(request.binding(), request.position(), request.observation().revision(), NegativeKind.UNREACHABLE);
                discardAttempt();
            }
            case NavigationSearchResult.Incomplete(var prefetch) -> pages.request(prefetch, pages.currentTick());
        }
    }

    private boolean installRoute(NavigationRoute candidate, Minecraft client, Binding binding) {
        var plan = pending.plan;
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
                || !ClientRouteConnectors.clear(client, candidate, projection, position, manifest.dimension(), access.blockedPositions(), observation(client).seed())) {
            plan.trace(manifest, presentation.generation(), "adoption rejected", "current corridor invalid");
            if (!plan.physical()) startOrdinary(client, plan);
            else if (plan.position().distanceToSqr(position) > 2.25)
                rebase(client, binding, position, ClientRouteConnectors.climbing(client));
            else clearSearch();
            return false;
        }
        clearRoute(false);
        accepted = new AcceptedRoute(binding);
        presentation.adopt(candidate, projection, attempt);
        attempt = null;
        plan.trace(manifest, presentation.generation(), "accepted", candidate.segments().size());
        return true;
    }

    private void cancelWork(ClientNavigationPlan request) {
        if (request == null || scheduled == null || request != scheduled.plan()) return;
        searches.cancel();
        scheduled = null;
    }

    private void trackRetirement(java.util.concurrent.CompletableFuture<Void> receipt) {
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
        var detached = pending;
        pending = null;
        if (detached != null) {
            cancelWork(detached.plan);
            trackRetirement(detached.plan.retire());
        }
        resetPending();
    }

    private void resetPending() {
        admission = null;
        retryAt = 0;
        retryOrdinary = false;
        terminal = null;
    }

    private void clearAcceptedProducer() {
        if (accepted == null) return;
        var producer = accepted.producer;
        cancelWork(producer);
        if (producer != null) trackRetirement(producer.retire());
        accepted.producer = null;
        accepted.dependencies = Ready.INSTANCE;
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
        accepted = null;
        presentation.clear(retainPrefix);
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
