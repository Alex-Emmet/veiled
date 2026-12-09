package net.methanium.veiled.client.navigation;

import java.util.Set;
import java.util.concurrent.CompletableFuture;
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
import net.methanium.veiled.client.navigation.ClientNavigationPlan.BackendChoice;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.BackendPreference;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Failed;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.InitialAdmission;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Negative;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.NegativeKind;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.RebaseAdmission;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Terminal;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Binding;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Outcome;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Rebase;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.RouteAttempt;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Submission;
import net.methanium.veiled.client.navigation.ClientRoutePresentation.AcceptedRoute;
import net.methanium.veiled.client.navigation.NavigationRequestDiagnostics.PhysicalFallback;
import net.methanium.veiled.client.navigation.NavigationRequestDiagnostics.RestartReason;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.client.session.SpatialWorkOwner;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.path.AuthoredJourneyCursor.Pose;
import net.methanium.veiled.infrastructure.navigation.path.GuidanceJourney.JourneyWindow;
import net.methanium.veiled.infrastructure.navigation.path.GuidedRouteWindow;
import net.methanium.veiled.infrastructure.navigation.path.PathJourneyPlanner;
import net.methanium.veiled.infrastructure.navigation.path.RoadTail;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationAccessSnapshot;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRouteProgress;
import net.methanium.veiled.infrastructure.navigation.search.NavigationSearchController;
import net.methanium.veiled.infrastructure.navigation.search.NavigationSearchResult;
import net.methanium.veiled.infrastructure.navigation.search.PagedRouteResult;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAssetException;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.NavigationRoutingPolicy;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

final class ClientPagedNavigation {
    private final NavigationManifestPayload manifest;
    private final NavigationRoutingPolicy routingPolicy;
    private final ClientNavigationPages pages;
    private final NavigationSearchController searches;
    private final ClientRouteRepair repair;
    private final NavigationAccounting accounting;
    private final ClientNavigationRetirement.Receipts retirements = new ClientNavigationRetirement.Receipts();
    private CompletableFuture<Void> shutdown;
    private final ClientRoutePresentation presentation;
    private final ClientNavigationObservation.Sampler observations = new ClientNavigationObservation.Sampler();
    private final ClientNavigationMotion motion = new ClientNavigationMotion();

    private NavigationAccessSnapshot access = new NavigationAccessSnapshot(0, false, Set.of());
    private AcceptedRoute accepted;
    private Admission admission;
    private long requestSequence;
    private RouteAttempt attempt;
    private PendingNavigationRequest pending;
    private Submission scheduled;
    private int retryAt, roadRetryAt, tick;
    private Terminal terminal;
    private boolean certifiedHeld, accessSuspended;
    private BackendPreference preference = BackendPreference.AUTHORED;
    private boolean replanning;

    // A road tail outlives the attachment it was planned from, but only for the binding it was checked against.
    private record CachedTail(Binding binding, RoadTail tail) {}
    private CachedTail tail;
    private RestartReason restart = RestartReason.INITIAL;
    private PhysicalFallback fallback;
    private NavigationRequestDiagnostics diagnostics;

    ClientPagedNavigation(NavigationManifestPayload manifest, ClientNavigationPages pages,
            Executor worker, NavigationAccounting accounting) {
        this.manifest = manifest;
        routingPolicy = manifest.routingPolicy();
        this.pages = pages;
        this.accounting = accounting;
        presentation = new ClientRoutePresentation(manifest, accounting);
        searches = new NavigationSearchController(worker, task -> Minecraft.getInstance().execute(task));
        repair = new ClientRouteRepair(worker, task -> Minecraft.getInstance().execute(task), accounting);
    }

    NavigationRequestDiagnostics requestDiagnostics() { return diagnostics; }

    ClientNavigationService.Status status() {
        if (accessSuspended || !access.permitted()) return ClientNavigationService.Status.NONE;
        return presentation.status(terminal, accepted != null, certifiedHeld, repair.active() || replanning,
            roadRetryAt != 0 || pending != null && pending.dependencies != Ready.INSTANCE,
            pending != null || preference == BackendPreference.PHYSICAL_COMPATIBILITY || admission != null);
    }

    void access(NavigationAccessSnapshot snapshot) {
        if (snapshot.revision() <= access.revision()) return;
        access = snapshot;
        accessSuspended = false;
        if (snapshot.permitted() && ClientNavigationPlan.activePhysical(pending, accepted) != null) NavigationPathRenderer.clear();
        else if (presentation.guided.active()) holdCertifiedRoute();
        else invalidate();
    }

    void suspendAccess() {
        accessSuspended = true;
        if (pending != null) pending.wait.clear();
        if (ClientNavigationPlan.activePhysical(pending, accepted) != null) NavigationPathRenderer.clear();
        else if (presentation.guided.active()) holdCertifiedRoute();
        else invalidate();
    }

    void tick(Minecraft client) {
        tick++;
        var context = ClientSpatialState.context();
        var target = ClientSpatialState.target();
        var player = client.player;
        var level = client.level;
        long contextSequence = ClientSpatialState.sequence();
        if (motion.observe(player, level, contextSequence)) invalidate();
        if (player != null && context != null && contextSequence == manifest.contextSequence()
                && context.id().value().equals(manifest.matchId()) && (!access.permitted() || target == null))
            pages.prefetchOrigin(player.position());
        if (accessSuspended || !access.permitted()) return;
        boolean followingProof = accepted != null && presentation.guided.active() && accepted.binding.target().equals(target);
        var binding = Binding.capture(client, manifest, routingPolicy, access.revision(), motion.epoch(), followingProof);
        if (binding == null) {
            if (pending != null || accepted != null || terminal != null || admission != null
                    || preference == BackendPreference.PHYSICAL_COMPATIBILITY || roadRetryAt != 0 || replanning) invalidate();
            return;
        }

        var position = player.position();
        if (accepted != null && presentation.guided.active()) {
            if (!accepted.binding.target().equals(target)) invalidate();
            else if (presentation.resumeAccess(accepted, binding, access, player.onGround(), position)) certifiedHeld = false;
            else if (!binding.equals(accepted.binding)) holdCertifiedRoute();
        }
        if (certifiedHeld) return;

        boolean climbing = ClientRouteConnectors.climbing(client);
        boolean airborne = !binding.supportsAttachment(player.onGround(), climbing);
        if (admission != null && !admission.binding().equals(binding)) admission = null;
        if (admission instanceof RebaseAdmission(var ignored, var source)) {
            if (source != ClientNavigationPlan.activePhysical(pending, accepted)) admission = null;
            else if (searches.searching() || airborne || !rebase(client, binding, position, climbing)) return;
        }
        if (pending != null && !binding.equals(pending.plan.binding()) || accepted != null && !binding.equals(accepted.binding)) {
            if (canRebase(binding)) {
                if (searches.searching() || airborne || !rebase(client, binding, position, climbing)) return;
            } else invalidate();
        }
        if (terminal != null && !airborne && !presentation.guided.active() && (!binding.equals(terminal.binding())
                || terminal.positionChanged(position)
                || terminal instanceof Negative negative && tick % 20 == 0
                    && negative.observation() != observation(client).revision())) {
            if (pending != null && canRebase(binding)) {
                if (searches.searching() || !rebase(client, binding, position, climbing)) return;
            } else {
                boolean ordinary = terminal instanceof Negative && routingPolicy.permitsPhysicalFallback();
                clearSearch();
                restart = RestartReason.TERMINAL_RETRY;
                if (ordinary) {
                    preference = BackendPreference.PHYSICAL_COMPATIBILITY;
                    fallback = PhysicalFallback.NO_START_RETRY;
                }
            }
        }
        if (accepted != null && followRoute(client, binding, position, airborne)) return;
        boolean strict = !routingPolicy.permitsPhysicalFallback();
        if (!airborne && pending != null && accepted == null && (strict || pending.landing == null && terminal == null)) {
            switch (ClientNavigationPlan.originMove(routingPolicy, pending.plan.physical(), pending.plan.position(), position)) {
                case NONE -> {}
                case REBASE_PHYSICAL -> {
                    if (searches.searching() || !rebase(client, binding, position, climbing)) return;
                }
                case RESTART_ATTACHMENT -> restartAttachment();
            }
        }
        if (pending != null && pending.landing != null) {
            if (!airborne) installWindow(pending.landing, client, pending.plan, null);
            return;
        }
        boolean retryRoads = roadsRetryDue();
        if (searches.searching() || !retryRoads && (tick < retryAt || terminal != null)) return;
        if (airborne && (pending == null || retryRoads)) return;
        var owner = SpatialWorkOwner.capture(client);
        if (owner == null) return;

        if (pending == null || retryRoads) {
            var region = new PositionRegion(target.destination(), target.objectId());
            var choice = ClientNavigationPlan.chooseBackend(routingPolicy, retryRoads ? BackendPreference.AUTHORED : preference,
                pages.pathAccess().hasCatalogue(), pages.identity().formatVersion(), region);
            if (choice instanceof BackendChoice.Unavailable(var reason)) {
                terminal = new ClientNavigationPlan.Unavailable(binding, position, reason);
                return;
            }
            if (attempt == null || !attempt.binding().equals(binding)) attempt = new RouteAttempt(binding, System.nanoTime());
            var retirement = ClientNavigationRetirement.reserve();
            if (retirement == null) {
                admission = new InitialAdmission(binding);
                return;
            }
            if (retryRoads) {
                roadRetryAt = 0;
                restart = RestartReason.ROAD_RETRY;
            }
            clearSearch();
            DestinationKey authored = choice instanceof BackendChoice.Road(var key) ? key : null;
            createPlan(binding, region, authored, position, climbing, observation(client), retirement);
            pending.plan.trace(manifest, presentation.generation(), "selected", authored != null ? "authored" : "physical");
        }
        schedule(client, owner, pending.plan, null, false);
    }

    private boolean followRoute(Minecraft client, Binding binding, Vec3 position, boolean airborne) {
        switch (presentation.follow(client, binding.target(), position, airborne, tick % 10 == 0, pages, repair,
                access.blockedPositions(), () -> new ClientGuidedMovement(observation(client).seed(),
                    ClientBoundaryState.collisionPlan(ClientSpatialState.context(), manifest.dimension()), access),
                () -> observation(client).seed())) {
            case CONTINUITY_LOST -> {
                motionDiscontinuity();
                return true;
            }
            case HOLDING -> { return true; }
            case ARRIVED -> {
                if (diagnostics != null) diagnostics = diagnostics.outcome("arrived");
                invalidate();
                return true;
            }
            case REPLAN -> {
                if (canRebase(binding)) return searches.searching() || !rebase(client, binding, position, ClientRouteConnectors.climbing(client));
                clearRoute(presentation.obstructed);
                replanning = true;
                return false;
            }
            case ADVANCED -> {}
        }

        boolean continueRoute = presentation.continuationDue();
        var producer = accepted.producer;
        if (producer != null && (continueRoute || producer.physical() && pages.preloaded() && !accepted.reversePrepared)) {
            var owner = SpatialWorkOwner.capture(client);
            if (owner != null) schedule(client, owner, producer, presentation.playback.current, !continueRoute);
        }
        return pending == null && !roadsRetryDue() && preference != BackendPreference.PHYSICAL_COMPATIBILITY;
    }

    private boolean roadsRetryDue() { return roadRetryAt != 0 && tick - roadRetryAt >= 0; }

    private boolean canRebase(Binding next) {
        var source = ClientNavigationPlan.activePhysical(pending, accepted);
        return source != null && source.binding().sameDestination(next);
    }

    private ClientNavigationObservation observation(Minecraft client) {
        return observations.at(client.level, pages.currentTick(), client.player.blockPosition());
    }

    private boolean rebase(Minecraft client, Binding binding, Vec3 position, boolean climbing) {
        var source = ClientNavigationPlan.activePhysical(pending, accepted);
        var observed = observation(client);
        boolean reusable = source.observation().level() == observed.level() && source.observation().seed().equals(observed.seed());
        var ticket = reusable ? null : ClientNavigationRetirement.reserve();
        if (!reusable && ticket == null) {
            admission = new RebaseAdmission(binding, source);
            replanning = true;
            return false;
        }

        boolean retainPrefix = presentation.obstructed && accepted != null && binding.equals(accepted.binding);
        if (reusable) {
            if (accepted != null && source == accepted.producer) accepted.producer = null;
            clearRoute(retainPrefix);
            pending = new PendingNavigationRequest(new ClientNavigationPlan(++requestSequence, binding, position, observed, source.owner()));
            resetPending();
            pending.rebase = new Rebase(observed.seed(), climbing);
            diagnostics = pending.plan.diagnostics(RestartReason.PHYSICAL_REBASE, physicalReason());
        } else {
            var reason = physicalReason();
            clearSearch();
            clearRoute(retainPrefix);
            var target = binding.target();
            restart = RestartReason.PHYSICAL_REBASE;
            fallback = reason;
            createPlan(binding, new PositionRegion(target.destination(), target.objectId()), null, position, climbing, observed, ticket);
        }
        replanning = true;
        attempt = new RouteAttempt(binding, System.nanoTime());
        return true;
    }

    private boolean acceptsCompletion(Minecraft client, Submission submission) {
        boolean owned = submission.previous() == null ? submission.pending() == pending
            : accepted != null && submission.plan() == accepted.producer && submission.previous() == presentation.playback.current;
        return owned && !accessSuspended && submission.current(client, access, motion, routingPolicy);
    }

    private void waitFor(JourneyWindow previous, Dependencies needed) {
        if (previous == null) pending.dependencies = needed;
        else accepted.dependencies = needed;
        pages.request(needed);
    }

    void assetsReady(Minecraft client, ClientNavigationPages source) {
        if (source != pages || searches.searching() || accessSuspended || certifiedHeld || !access.permitted()) return;
        var owner = SpatialWorkOwner.capture(client);
        if (owner == null) return;
        if (pending != null && pending.dependencies != Ready.INSTANCE)
            resumeInitial(client, new Submission(pending.plan, owner, access, null, pending));
        if (accepted != null && accepted.producer != null && accepted.dependencies != Ready.INSTANCE
                && pages.ready(accepted.dependencies) && presentation.playback.current != null) {
            var submission = new Submission(accepted.producer, owner, access, presentation.playback.current, null);
            if (acceptsCompletion(client, submission)) schedule(client, owner, accepted.producer, presentation.playback.current, false);
        }
    }

    private void resumeInitial(Minecraft client, Submission submission) {
        if (terminal == null && submission.initialPoseAvailable(client) && acceptsCompletion(client, submission)
                && pages.ready(submission.pending().dependencies)) {
            schedule(client, submission.owner(), submission.plan(), null, false);
        }
    }

    private void schedule(Minecraft client, SpatialWorkOwner owner, ClientNavigationPlan request, JourneyWindow previous, boolean warm) {
        if (searches.searching() || admission != null || !routingPolicy.permitsPhysicalFallback() && tick < retryAt) return;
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
        var previousGeometry = previous == null ? null : previous.geometry();
        searches.request(checkpoint -> request.advance(budget, previousGeometry, warm, nextStart, overlay, searchStage, submitted, checkpoint), outcome -> {
            scheduled = null;
            if (!acceptsCompletion(client, submission)) return;
            if (nextStart != null) initial.rebase = null;
            PerformanceRegistry.shared.recordWall(searchStage, System.nanoTime() - submitted);
            if (initial != null) initial.dependencies = Ready.INSTANCE;
            else accepted.dependencies = Ready.INSTANCE;
            request.resize(outcome.units());
            observe(request, outcome);
            switch (outcome) {
                case Outcome.Warm(var finished, var ignored) -> accepted.reversePrepared = finished;
                case Outcome.Ordinary(var result, var ignored) -> {
                    switch (result) {
                        case PagedRouteResult.Ready(var candidate) -> installWindow(new JourneyWindow.Unproven(candidate), client, request, previous);
                        case PagedRouteResult.Searching(var state) -> install(state, client, request, previous);
                    }
                }
                case Outcome.Road(var result, var ignored, var diagnostic) -> {
                    if (diagnostic != null && !(result instanceof PathJourneyPlanner.Result.Incomplete))
                        request.trace(manifest, presentation.generation(), diagnostic.stage().name(), diagnostic);
                    installRoad(result, client, request, previous);
                }
                case Outcome.Proven(var window, var ignored) -> installWindow(window, client, request, previous);
                case Outcome.Problem(var problem, var ignored) -> {
                    request.trace(manifest, presentation.generation(), "certified route unavailable", problem);
                    if (!(problem instanceof Negative negative && negative.kind() == NegativeKind.NO_START)) tail = null;
                    if (previous != null) clearAcceptedProducer();
                    discardAttempt();
                    clearSearch();
                    terminal = problem.appliesTo(client, previous != null) ? problem : null;
                }
            }
            if (initial != null && initial == pending && initial.landing == null && terminal == null) {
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
                if (routingPolicy.permitsPhysicalFallback()) {
                    if (previous != null) clearAcceptedProducer();
                    else clearSearch();
                }
                retryAt = tick + ClientNavigationDownloads.RETRY_COOLDOWN_TICKS;
                if (request.physical()) preference = BackendPreference.PHYSICAL_COMPATIBILITY;
                else if (routingPolicy.permitsPhysicalFallback()) roadRetryAt = retryAt;
                return;
            }
            if (warm) {
                accepted.reversePrepared = true;
                request.trace(manifest, presentation.generation(), "reverse preparation failed", failure);
                return;
            }
            request.trace(manifest, presentation.generation(), "search failed", assetKind == null ? failure.getClass().getSimpleName() : assetKind);
            note(request, "failed");
            tail = null;
            if (previous != null && routingPolicy.permitsPhysicalFallback()) clearRoute(false);
            else if (previous != null) clearAcceptedProducer();
            clearSearch();
            discardAttempt();
            if (!request.physical()) roadRetryAt = 0;
            terminal = new Failed(request.binding(), request.position(), failure);
            Veiled.LOGGER.warn("Paged navigation search failed", failure);
            ClientDiagnostics.error(DiagnosticFailurePoint.NAVIGATION_SEARCH, failure);
        }, request.retainWork());
    }

    private void installRoad(PathJourneyPlanner.Result result, Minecraft client, ClientNavigationPlan request, JourneyWindow previous) {
        switch (result) {
            case PathJourneyPlanner.Result.AwaitingPhysical(var pages) -> {
                request.trace(manifest, presentation.generation(), "waiting for physical pages", pages);
                waitFor(previous, new PhysicalPages(pages));
            }
            case PathJourneyPlanner.Result.AwaitingPaths(var missing) -> {
                request.trace(manifest, presentation.generation(), "waiting for road pages", missing);
                waitFor(previous, new PathPages(missing));
            }
            case PathJourneyPlanner.Result.Ready(var candidate) -> installWindow(new JourneyWindow.Unproven(candidate), client, request, previous);
            case PathJourneyPlanner.Result.NotApplicable _, PathJourneyPlanner.Result.ResourceUnavailable _ -> {
                request.trace(manifest, presentation.generation(), "authored route unavailable", result);
                roadRetryAt = 0;
                if (previous != null) clearAcceptedProducer();
                startOrdinary(client, request, PhysicalFallback.AUTHORED_UNAVAILABLE);
            }
            case PathJourneyPlanner.Result.Incomplete ignored -> {}
        }
    }

    private void installWindow(JourneyWindow candidate, Minecraft client, ClientNavigationPlan request, JourneyWindow previous) {
        if (!candidate.admits(!request.binding().routingPolicy().permitsPhysicalFallback(), pages.identity(), previous)) {
            var failure = new IllegalArgumentException("Invalid route window for the current routing policy or itinerary");
            request.trace(manifest, presentation.generation(), "window rejected", failure);
            if (previous != null) clearAcceptedProducer();
            clearSearch();
            discardAttempt();
            terminal = new Failed(request.binding(), request.position(), failure);
            return;
        }

        if (previous == null) {
            var player = client.player;
            if (player != null && !request.binding().supportsAttachment(player.onGround(), ClientRouteConnectors.climbing(client))) {
                pending.landing = candidate;
                return;
            }
            pending.landing = null;
            if (!installRoute(candidate.geometry().route(), client, request.binding(), candidate)) return;
            roadRetryAt = 0;
            if (candidate.geometry().last() && !request.physical()) clearSearch();
            else {
                accepted.producer = request;
                pending = null;
            }
            presentation.render(request.binding().target());
        } else {
            if (candidate.geometry().last() && !request.physical()) clearAcceptedProducer();
            presentation.continueWith(candidate);
            request.trace(manifest, presentation.generation(), "window ready", candidate.geometry().startSegment());
        }
    }

    private void startOrdinary(Minecraft client, ClientNavigationPlan request, PhysicalFallback reason) {
        if (!request.binding().routingPolicy().permitsPhysicalFallback())
            throw new IllegalStateException("Authored-required guidance attempted to fall back");
        PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_PHYSICAL_FALLBACKS, 1);
        note(request, "physical fallback " + reason);
        fallback = reason;
        clearSearch();
        if (accepted != null && presentation.playback.current == null) return;
        var player = client.player;
        if (player == null) return;
        boolean climbing = ClientRouteConnectors.climbing(client);
        if (!player.onGround() && !climbing) {
            preference = BackendPreference.PHYSICAL_COMPATIBILITY;
            return;
        }

        var position = player.position();
        var retirement = ClientNavigationRetirement.reserve();
        if (retirement == null) {
            admission = new InitialAdmission(request.binding());
            preference = BackendPreference.PHYSICAL_COMPATIBILITY;
            return;
        }
        createPlan(request.binding(), new PositionRegion(request.binding().target().destination()), null,
            position, climbing, observation(client), retirement);
        pending.plan.trace(manifest, presentation.generation(), "selected", "physical fallback");
    }

    private void createPlan(Binding binding, PositionRegion region, DestinationKey authored, Vec3 position, boolean climbing,
            ClientNavigationObservation observed, ClientNavigationRetirement.Ticket retirement) {
        var movement = ClientBoundaryState.collisionPlan(ClientSpatialState.context(), manifest.dimension());
        long itinerary = routingPolicy.permitsPhysicalFallback() ? 0 : presentation.guided.reserveItinerary();
        var reusable = authored != null && tail != null && tail.binding().equals(binding) ? tail.tail() : null;
        pending = new PendingNavigationRequest(ClientNavigationPlan.create(++requestSequence, binding, position, observed,
            pages, region, authored, climbing, movement, access, itinerary, retirement, retirements, accounting, reusable));
        var reason = authored != null ? null : fallback != null ? fallback : PhysicalFallback.NO_AUTHORED_BACKEND;
        diagnostics = pending.plan.diagnostics(restart, reason);
        restart = RestartReason.INITIAL;
        fallback = null;
        if (authored != null) pages.prefetchJourney(authored, position);
    }

    // Movement while planning discards only the attachment; the selected road tail stays cached for the next pose.
    private void restartAttachment() {
        var plan = pending.plan;
        var selected = plan.tail();
        boolean invalidated = diagnostics != null && diagnostics.request() == plan.id() && diagnostics.tail() == RoadTail.Use.INVALIDATED;
        if (selected != null) tail = new CachedTail(plan.binding(), selected);
        else if (invalidated) tail = null;
        restart = tail != null && tail.binding().equals(plan.binding()) ? RestartReason.ORIGIN_MOVED_ATTACHMENT_ONLY
            : invalidated ? RestartReason.TAIL_INVALIDATED : RestartReason.ORIGIN_MOVED;
        plan.trace(manifest, presentation.generation(), "search origin moved", restart);
        note(plan, "restarted " + restart);
        clearSearch();
    }

    private void observe(ClientNavigationPlan request, Outcome outcome) {
        if (diagnostics == null || diagnostics.request() != request.id()) return;
        var stage = switch (outcome) {
            case Outcome.Road(var result, var ignored, var unused) -> result.getClass().getSimpleName();
            case Outcome.Ordinary(var result, var ignored) -> result.getClass().getSimpleName();
            case Outcome.Proven ignored -> "Ready";
            case Outcome.Problem(var problem, var ignored) -> problem.getClass().getSimpleName();
            case Outcome.Warm ignored -> diagnostics.outcome();
        };
        var next = request.diagnose(diagnostics).outcome(stage);
        if (next.tail() == RoadTail.Use.INVALIDATED) tail = null;
        if (!next.equals(diagnostics)) request.trace(manifest, presentation.generation(), "diagnostics", next);
        diagnostics = next;
    }

    private void note(ClientNavigationPlan request, String outcome) {
        if (diagnostics != null && diagnostics.request() == request.id()) diagnostics = diagnostics.outcome(outcome);
    }

    private PhysicalFallback physicalReason() { return diagnostics == null ? null : diagnostics.physicalFallback(); }

    private void install(NavigationSearchResult result, Minecraft client, ClientNavigationPlan request, JourneyWindow previous) {
        switch (result) {
            case NavigationSearchResult.AwaitingPages(var missing) -> waitFor(previous, new PhysicalPages(missing));
            case NavigationSearchResult.Found found -> {
                if (installRoute(found.route(), client, request.binding(), null)) {
                    clearSearch();
                    presentation.render(request.binding().target());
                }
            }
            case NavigationSearchResult.NoStartingNode ignored -> {
                clearSearch();
                preference = BackendPreference.PHYSICAL_COMPATIBILITY;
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

    private boolean installRoute(NavigationRoute candidate, Minecraft client, Binding binding, JourneyWindow window) {
        var plan = pending.plan;
        var player = client.player;
        if (player == null) return false;
        var position = player.position();
        boolean strict = !routingPolicy.permitsPhysicalFallback();
        if (binding.target().destination().contains(position.x, position.y, position.z)) {
            invalidate();
            return false;
        }
        NavigationRouteProgress projection;
        boolean adoptable;
        if (strict) {
            // Entry evidence is proven for the exact planned origin; any other pose needs its own attachment.
            if (!plan.position().equals(position) || !player.onGround() || plan.observation().revision() != observation(client).revision()) {
                restartAttachment();
                discardAttempt();
                return false;
            }
            clearRoute(false);
            projection = new NavigationRouteProgress();
            adoptable = window instanceof GuidedRouteWindow guided && presentation.guided.start(guided,
                new Pose(position, player.onGround()), binding.motionEpoch());
        } else {
            projection = presentation.legacyProjection(client, candidate, position, access.blockedPositions(), observation(client).seed());
            adoptable = projection != null;
            if (adoptable) clearRoute(false);
        }
        if (!adoptable) {
            plan.trace(manifest, presentation.generation(), "adoption rejected", "current corridor invalid");
            if (strict) {
                clearSearch();
                discardAttempt();
                terminal = new Negative(binding, position, plan.observation().revision(), NegativeKind.NO_START);
            } else if (!plan.physical()) {
                if (plan.position().distanceToSqr(position) > 2.25) restartAttachment();
                else startOrdinary(client, plan, PhysicalFallback.ADOPTION_REJECTED);
            } else if (plan.position().distanceToSqr(position) > 2.25)
                rebase(client, binding, position, ClientRouteConnectors.climbing(client));
            else clearSearch();
            return false;
        }
        accepted = new AcceptedRoute(binding, access);
        presentation.playback.current = window;
        presentation.adopt(candidate, projection, attempt);
        attempt = null;
        plan.trace(manifest, presentation.generation(), "accepted", candidate.segments().size());
        note(plan, "accepted");
        return true;
    }

    private void cancelWork(ClientNavigationPlan request) {
        if (request == null || scheduled == null || request != scheduled.plan()) return;
        searches.cancel();
        scheduled = null;
    }

    void motionDiscontinuity() {
        motion.discontinuity();
        invalidate();
    }

    void invalidate() {
        tail = null;
        restart = RestartReason.INITIAL;
        fallback = null;
        clearRoute(false);
        presentation.guided.releaseItinerary();
        clearSearch();
        pages.cancelRequests();
        attempt = null;
        roadRetryAt = 0;
    }

    private void holdCertifiedRoute() {
        if (certifiedHeld) return;
        certifiedHeld = true;
        if (scheduled != null) clearAcceptedProducer();
        clearSearch();
        pages.cancelRequests();
        NavigationPathRenderer.clear();
    }

    private void clearSearch() {
        var detached = pending;
        pending = null;
        if (detached != null) {
            cancelWork(detached.plan);
            retirements.track(detached.plan.retire());
        }
        resetPending();
    }

    private void resetPending() {
        admission = null;
        retryAt = 0;
        preference = BackendPreference.AUTHORED;
        terminal = null;
    }

    private void clearAcceptedProducer() {
        if (accepted == null) return;
        var producer = accepted.detachProducer();
        cancelWork(producer);
        if (producer != null) retirements.track(producer.retire());
    }

    private void discardAttempt() {
        attempt = null;
        replanning = false;
        if (accepted == null) NavigationPathRenderer.clear();
    }

    private void clearRoute(boolean retainPrefix) {
        clearAcceptedProducer();
        repair.clear();
        pages.clearLandingPrefetch();
        replanning = false;
        certifiedHeld = false;
        accepted = null;
        presentation.clear(retainPrefix);
    }

    CompletableFuture<Void> retire() {
        if (shutdown != null) return shutdown.copy();
        motionDiscontinuity();
        var workerSettlement = searches.retire();
        shutdown = CompletableFuture.allOf(workerSettlement, repair.retire(), retirements.settled());
        return shutdown.copy();
    }

}
