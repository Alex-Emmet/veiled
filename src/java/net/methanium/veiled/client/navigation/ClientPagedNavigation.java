package net.methanium.veiled.client.navigation;

import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.boundary.ClientBoundaryState;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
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
import net.methanium.veiled.infrastructure.navigation.path.GuidanceJourney.JourneyWindow;
import net.methanium.veiled.infrastructure.navigation.path.PathJourneyPlanner;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationAccessSnapshot;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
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
    private final ClientNavigationSearch searches;
    private final ClientRouteRepair repair;
    private final ClientNavigationPlan.DestinationWork destinationWork;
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
    private int retryAt, roadRetryAt, tick;
    private Terminal terminal;
    private boolean certifiedHeld, accessSuspended;
    private BackendPreference preference = BackendPreference.AUTHORED;
    private boolean replanning;

    private final NavigationRequestDiagnostics.Tracker diagnostics = new NavigationRequestDiagnostics.Tracker();

    ClientPagedNavigation(NavigationManifestPayload manifest, ClientNavigationPages pages,
            Executor worker, NavigationAccounting accounting) {
        this.manifest = manifest;
        routingPolicy = manifest.routingPolicy();
        this.pages = pages;
        this.accounting = accounting;
        destinationWork = new ClientNavigationPlan.DestinationWork(accounting);
        presentation = new ClientRoutePresentation(manifest, accounting);
        searches = new ClientNavigationSearch(worker, pages);
        repair = new ClientRouteRepair(worker, task -> Minecraft.getInstance().execute(task), accounting);
    }

    NavigationRequestDiagnostics requestDiagnostics() { return diagnostics.current(); }

    ClientNavigationService.Status status() {
        if (accessSuspended || !access.permitted()) return ClientNavigationService.Status.NONE;
        return presentation.status(terminal, accepted != null, certifiedHeld, repair.active() || replanning,
            roadRetryAt != 0 || pending != null && pending.dependencies != Ready.INSTANCE,
            pending != null || preference == BackendPreference.PHYSICAL_COMPATIBILITY || admission != null);
    }

    void access(NavigationAccessSnapshot snapshot) {
        if (snapshot.revision() <= access.revision()) return;
        destinationWork.clear();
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
        if (motion.observe(player, level, contextSequence)) {
            destinationWork.clear();
            invalidate();
        }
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
            if (ClientNavigationPlan.canRebase(pending, accepted, binding)) {
                if (searches.searching() || airborne || !rebase(client, binding, position, climbing)) return;
            } else invalidate();
        }
        if (terminal != null && !airborne && !presentation.guided.active() && (!binding.equals(terminal.binding())
                || terminal.positionChanged(position)
                || terminal instanceof Negative negative && tick % 20 == 0
                    && negative.observation() != observation(client).revision())) {
            if (pending != null && ClientNavigationPlan.canRebase(pending, accepted, binding)) {
                if (searches.searching() || !rebase(client, binding, position, climbing)) return;
            } else {
                boolean ordinary = terminal instanceof Negative && routingPolicy.permitsPhysicalFallback();
                clearSearch();
                diagnostics.restart(RestartReason.TERMINAL_RETRY);
                if (ordinary) {
                    preference = BackendPreference.PHYSICAL_COMPATIBILITY;
                    diagnostics.fallback(PhysicalFallback.NO_START_RETRY);
                }
            }
        }
        boolean strict = !routingPolicy.permitsPhysicalFallback();
        if (!airborne && pending != null && (pending.provisional
                || accepted == null && (strict || pending.landing == null && terminal == null))) {
            switch (ClientNavigationPlan.originMove(routingPolicy, pending.plan.physical(), pending.plan.position(), position)) {
                case NONE -> {}
                case REBASE_PHYSICAL -> {
                    if (searches.searching() || !rebase(client, binding, position, climbing)) return;
                }
                case RESTART_ATTACHMENT -> restartAttachment();
            }
        }
        if (accepted != null && followRoute(client, binding, position, airborne)) return;
        if (pending != null && pending.landing != null) {
            if (!airborne && !rejectStaleReplay(client, pending.plan)) installWindow(pending.landing, client, pending.plan, null);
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
                diagnostics.restart(RestartReason.ROAD_RETRY);
            }
            clearSearch();
            DestinationKey authored = choice instanceof BackendChoice.Road(var key) ? key : null;
            createPlan(binding, region, authored, position, climbing, observation(client), retirement);
            pending.plan.trace(manifest, presentation.generation(), "selected", authored != null ? "authored" : "physical");
        }
        schedule(client, new Submission(pending.plan, owner, access, null, pending), false);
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
            case HOLDING -> { return pending == null || !pending.provisional; }
            case ARRIVED -> {
                diagnostics.arrived();
                invalidate();
                return true;
            }
            case REPLAN -> {
                if (ClientNavigationPlan.canRebase(pending, accepted, binding)) return searches.searching() || !rebase(client, binding, position, ClientRouteConnectors.climbing(client));
                if (pending != null && pending.provisional) clearSearch();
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
            if (owner != null) schedule(client, new Submission(producer, owner, access, presentation.playback.current, null), !continueRoute);
        }
        return pending == null && !roadsRetryDue() && preference != BackendPreference.PHYSICAL_COMPATIBILITY;
    }

    private boolean roadsRetryDue() { return roadRetryAt != 0 && tick - roadRetryAt >= 0; }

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
            diagnostics.rebased(pending.plan);
        } else {
            var reason = diagnostics.physicalReason();
            clearSearch();
            clearRoute(retainPrefix);
            var target = binding.target();
            diagnostics.restart(RestartReason.PHYSICAL_REBASE);
            diagnostics.fallback(reason);
            createPlan(binding, new PositionRegion(target.destination(), target.objectId()), null, position, climbing, observed, ticket);
        }
        replanning = true;
        attempt = new RouteAttempt(binding, System.nanoTime());
        return true;
    }

    private boolean acceptsCompletion(Minecraft client, Submission submission) {
        return !accessSuspended && submission.ownedBy(pending, accepted, presentation.playback.current)
            && submission.current(client, access, motion, routingPolicy);
    }

    void assetsReady(Minecraft client, ClientNavigationPages source) {
        if (source != pages || searches.searching() || accessSuspended || certifiedHeld || !access.permitted()) return;
        searches.assetsReady(client, access, terminal == null ? pending : null, accepted, presentation.playback.current,
            submission -> acceptsCompletion(client, submission), submission -> schedule(client, submission, false));
    }

    private void schedule(Minecraft client, Submission submission, boolean warm) {
        var request = submission.plan();
        var previous = submission.previous();
        var initial = submission.pending();
        var needed = initial == null ? accepted.dependencies : initial.dependencies;
        searches.submit(submission, needed, warm, () -> acceptsCompletion(client, submission), outcome -> {
            if (initial != null && rejectStaleReplay(client, request)) return;
            if (initial != null) initial.dependencies = Ready.INSTANCE;
            else accepted.dependencies = Ready.INSTANCE;
            request.resize(outcome.units());
            var prior = diagnostics.current();
            diagnostics.observe(request, outcome, manifest, presentation.generation());
            destinationWork.observe(prior, diagnostics.current());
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
                    if (!(problem instanceof Negative negative && negative.kind() == NegativeKind.NO_START)) destinationWork.clear();
                    if (previous != null) clearAcceptedProducer();
                    discardAttempt();
                    clearSearch();
                    terminal = problem.appliesTo(client, previous != null) ? problem : null;
                }
            }
            if (initial != null && initial == pending && initial.landing == null && terminal == null) {
                if (searches.pause(initial)) searches.resumeInitial(client, submission,
                    next -> acceptsCompletion(client, next), next -> schedule(client, next, false));
            }
        }, failure -> {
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
            diagnostics.note(request, "failed");
            destinationWork.clear();
            if (previous != null && routingPolicy.permitsPhysicalFallback()) clearRoute(false);
            else if (previous != null) clearAcceptedProducer();
            clearSearch();
            discardAttempt();
            if (!request.physical()) roadRetryAt = 0;
            terminal = new Failed(request.binding(), request.position(), failure);
            Veiled.LOGGER.warn("Paged navigation search failed", failure);
            ClientDiagnostics.error(DiagnosticFailurePoint.NAVIGATION_SEARCH, failure);
        });
    }

    private void installRoad(PathJourneyPlanner.Result result, Minecraft client, ClientNavigationPlan request, JourneyWindow previous) {
        switch (result) {
            case PathJourneyPlanner.Result.AwaitingPhysical(var pages) -> {
                request.trace(manifest, presentation.generation(), "waiting for physical pages", pages);
                searches.waitFor(previous, pending, accepted, new PhysicalPages(pages));
            }
            case PathJourneyPlanner.Result.AwaitingPaths(var missing) -> {
                request.trace(manifest, presentation.generation(), "waiting for road pages", missing);
                searches.waitFor(previous, pending, accepted, new PathPages(missing));
            }
            case PathJourneyPlanner.Result.Provisional(var window) -> {
                installWindow(new JourneyWindow.Unproven(window), client, request, null, true);
                destinationWork.remember(request);
            }
            case PathJourneyPlanner.Result.Ready(var window) -> installWindow(new JourneyWindow.Unproven(window), client, request, previous);
            case PathJourneyPlanner.Result.NotApplicable _, PathJourneyPlanner.Result.ResourceUnavailable _ -> {
                if (pending != null && pending.provisional) {
                    if (result instanceof PathJourneyPlanner.Result.ResourceUnavailable) {
                        clearSearch();
                        break;
                    }
                    clearRoute(false);
                }
                request.trace(manifest, presentation.generation(), "authored route unavailable", result);
                roadRetryAt = 0;
                if (previous != null) clearAcceptedProducer();
                startOrdinary(client, request, PhysicalFallback.AUTHORED_UNAVAILABLE);
            }
            case PathJourneyPlanner.Result.Incomplete ignored -> {}
        }
    }

    private void installWindow(JourneyWindow candidate, Minecraft client, ClientNavigationPlan request, JourneyWindow previous) {
        installWindow(candidate, client, request, previous, false);
        destinationWork.remember(request);
    }

    private void installWindow(JourneyWindow candidate, Minecraft client, ClientNavigationPlan request, JourneyWindow previous, boolean provisional) {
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
                if (!provisional) pending.landing = candidate;
                return;
            }
            pending.landing = null;
            if (pending.provisional && presentation.playback.current.geometry().equals(candidate.geometry())) {
                presentation.playback.current = candidate;
                diagnostics.note(request, "accepted");
            } else if (!installRoute(candidate.geometry().route(), client, request.binding(), candidate, provisional)) return;
            roadRetryAt = 0;
            if (provisional) pending.provisional = true;
            else if (candidate.geometry().last() && !request.physical()) clearSearch();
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
        diagnostics.note(request, "physical fallback " + reason);
        diagnostics.fallback(reason);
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
        var reusable = authored != null ? destinationWork.find(binding, authored, position, observed, climbing) : null;
        pending = new PendingNavigationRequest(ClientNavigationPlan.create(++requestSequence, binding, position, observed,
            pages, region, authored, climbing, movement, access, itinerary, retirement, retirements, accounting, reusable));
        diagnostics.start(pending.plan, authored != null);
        if (authored != null && (reusable == null || reusable.route() == null || !reusable.route().minimum())) pages.prefetchJourney(authored, position);
    }

    private boolean rejectStaleReplay(Minecraft client, ClientNavigationPlan request) {
        if (!request.replaysRoute() || request.observation().revision() == observation(client).revision()) return false;
        destinationWork.clear();
        if (pending.provisional) clearRoute(false);
        clearSearch();
        return true;
    }

    private void restartAttachment() {
        boolean reusable = destinationWork.remember(pending.plan);
        diagnostics.restartAttachment(pending.plan, reusable, manifest, presentation.generation());
        if (pending.provisional) clearRoute(false);
        clearSearch();
    }

    private void install(NavigationSearchResult result, Minecraft client, ClientNavigationPlan request, JourneyWindow previous) {
        switch (result) {
            case NavigationSearchResult.AwaitingPages(var missing) -> searches.waitFor(previous, pending, accepted, new PhysicalPages(missing));
            case NavigationSearchResult.Found found -> {
                if (installRoute(found.route(), client, request.binding(), null, false)) {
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

    private boolean installRoute(NavigationRoute candidate, Minecraft client, Binding binding, JourneyWindow window,
            boolean provisional) {
        var plan = pending.plan;
        var player = client.player;
        if (player == null) return false;
        var position = player.position();
        var observed = observation(client);
        var adoption = presentation.adopt(client, plan, candidate, window, observed.seed(), observed.revision(),
            access.blockedPositions(), attempt, () -> clearRoute(false));
        switch (adoption) {
            case ARRIVED -> { invalidate(); return false; }
            case STALE_ORIGIN -> { restartAttachment(); discardAttempt(); return false; }
            case READY -> {}
            case BLOCKED -> { return rejectAdoption(client, plan, position, provisional); }
        }
        accepted = new AcceptedRoute(binding, access);
        attempt = null;
        plan.trace(manifest, presentation.generation(), "accepted", candidate.segments().size());
        diagnostics.note(plan, "accepted");
        return true;
    }

    private boolean rejectAdoption(Minecraft client, ClientNavigationPlan plan, Vec3 position, boolean provisional) {
        if (provisional) return false;
        var binding = plan.binding();
        plan.trace(manifest, presentation.generation(), "adoption rejected", "current corridor invalid");
        if (!routingPolicy.permitsPhysicalFallback()) {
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

    void motionDiscontinuity() {
        motion.discontinuity();
        destinationWork.clear();
        invalidate();
    }

    void invalidate() {
        diagnostics.reset();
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
        if (searches.submitted()) clearAcceptedProducer();
        clearSearch();
        pages.cancelRequests();
        NavigationPathRenderer.clear();
    }

    private void clearSearch() {
        var detached = pending;
        pending = null;
        if (detached != null) {
            searches.cancel(detached.plan);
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
        searches.cancel(producer);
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
