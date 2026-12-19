package net.methanium.veiled.client.navigation;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.boundary.ClientBoundaryState;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.client.session.SpatialWorkOwner;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.path.AuthoredJourneyPlanner;
import net.methanium.veiled.infrastructure.navigation.path.GuidedRouteWindow;
import net.methanium.veiled.infrastructure.navigation.path.GuidanceJourney.JourneyWindow;
import net.methanium.veiled.infrastructure.navigation.path.PathJourneyPlanner;
import net.methanium.veiled.infrastructure.navigation.path.RoadTail;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationAccessSnapshot;
import net.methanium.veiled.infrastructure.navigation.search.NavigationDeadline;
import net.methanium.veiled.infrastructure.navigation.search.NavigationPlanWork;
import net.methanium.veiled.infrastructure.navigation.search.NavigationSearchResult;
import net.methanium.veiled.infrastructure.navigation.search.PagedNavigationPlanner;
import net.methanium.veiled.infrastructure.navigation.search.PagedRouteResult;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindow;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.NavigationRoutingPolicy;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.methanium.veiled.spatial.GuidanceTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

record ClientNavigationPlan(long id, Binding binding, Vec3 position, ClientNavigationObservation observation, Owner owner) {
    private static final long CONTINUATION_NANOS = 4_000_000;
    private static final int MAX_SLICES_PER_SUBMISSION = 4;

    sealed interface Backend permits Physical, Authored, Certified {
        NavigationPlanWork planner();
    }

    record Physical(PagedNavigationPlanner planner) implements Backend {}
    record Authored(PathJourneyPlanner planner, boolean climbing, boolean replayed) implements Backend {}

    static final class Certified implements Backend {
        private final AuthoredJourneyPlanner planner;
        private GuidedRouteWindow emitted;

        Certified(AuthoredJourneyPlanner planner) { this.planner = planner; }

        @Override public AuthoredJourneyPlanner planner() { return planner; }

        private AuthoredJourneyPlanner.Result advance(int budget, RouteWindow previous, NavigationDeadline deadline) throws IOException {
            if (previous != null && (emitted == null || emitted.geometry() != previous))
                throw new IllegalStateException("Certified continuation differs from its proven window");
            var proven = previous == null ? null : emitted;
            AuthoredJourneyPlanner.Result result;
            int slice = 0;
            do result = planner.advance(budget, proven, deadline);
            while (result instanceof AuthoredJourneyPlanner.Result.Incomplete && ++slice < MAX_SLICES_PER_SUBMISSION && deadline.canStartStep());
            if (result instanceof AuthoredJourneyPlanner.Result.Ready(var window)) emitted = window;
            return result;
        }
    }

    enum BackendPreference { AUTHORED, PHYSICAL_COMPATIBILITY }
    enum UnavailableReason { INCOMPATIBLE_ARTIFACT, MISSING_NETWORK, MISSING_DESTINATION_IDENTITY, RESOURCE_UNAVAILABLE }
    sealed interface BackendChoice {
        record Road(DestinationKey key) implements BackendChoice {}
        record Ordinary() implements BackendChoice {}
        record Unavailable(UnavailableReason reason) implements BackendChoice {}
    }

    static BackendChoice chooseBackend(NavigationRoutingPolicy policy, BackendPreference preference, boolean catalogue,
            int format, PositionRegion region) {
        if (!policy.permitsPhysicalFallback()) {
            if (!PagedNavigationFile.corridorEnvelopes(format))
                return new BackendChoice.Unavailable(UnavailableReason.INCOMPATIBLE_ARTIFACT);
            if (!catalogue) return new BackendChoice.Unavailable(UnavailableReason.MISSING_NETWORK);
            if (region.objectId() == null)
                return new BackendChoice.Unavailable(UnavailableReason.MISSING_DESTINATION_IDENTITY);
            return new BackendChoice.Road(DestinationKey.authored(region));
        }
        if (preference == BackendPreference.PHYSICAL_COMPATIBILITY || !catalogue) return new BackendChoice.Ordinary();
        if (!PagedNavigationFile.stableDestinations(format)) return new BackendChoice.Road(DestinationKey.of(region));
        return region.objectId() == null ? new BackendChoice.Ordinary() : new BackendChoice.Road(DestinationKey.authored(region));
    }

    static ClientNavigationPlan create(long id, Binding binding, Vec3 position, ClientNavigationObservation observation,
            ClientNavigationPages pages, PositionRegion region, DestinationKey authored, boolean climbing,
            CompiledMovementPlan movement, NavigationAccessSnapshot access, long itineraryRevision,
            ClientNavigationRetirement.Ticket retirement, ClientNavigationRetirement.Receipts retirements,
            NavigationAccounting accounting, DestinationWork.Reusable reusable) {
        var backend = createBackend(binding, pages, region, authored, position, climbing, observation.seed(),
            movement, access, itineraryRevision, retirement, reusable);
        try {
            return new ClientNavigationPlan(id, binding, position, observation, new Owner(backend, retirement, accounting));
        } catch (RuntimeException | Error failure) {
            retirements.track(retirement.retire(id, backend.planner()::retire, () -> {}));
            throw failure;
        }
    }

    private static Backend createBackend(Binding binding, ClientNavigationPages pages, PositionRegion region, DestinationKey authored,
            Vec3 position, boolean climbing, NavigationSeedGeometry seed, CompiledMovementPlan movement,
            NavigationAccessSnapshot access, long itineraryRevision, ClientNavigationRetirement.Ticket retirement, DestinationWork.Reusable reusable) {
        try {
            var tail = reusable == null ? null : reusable.tail();
            if (!binding.routingPolicy().permitsPhysicalFallback()) {
                if (authored == null) throw new IllegalStateException("Authored-required guidance attempted to create a physical plan");
                var planner = new AuthoredJourneyPlanner(pages.pathAccess(), pages, region, position, climbing, seed,
                    movement, access.blockedPositions(), itineraryRevision);
                if (tail != null) planner.reuse(tail);
                return new Certified(planner);
            }
            if (authored != null) {
                var planner = new PathJourneyPlanner(pages.pathAccess(), pages, authored, region.target(), position, climbing,
                    seed, movement, access.blockedPositions());
                planner.allowProvisionalRoute();
                boolean replayed = reusable != null && reusable.route() != null;
                if (replayed) planner.reuse(reusable.route());
                else if (tail != null) planner.reuse(tail);
                return new Authored(planner, climbing, replayed);
            }
            return new Physical(new PagedNavigationPlanner(pages, region, position, climbing, seed, movement, access.blockedPositions()));
        } catch (RuntimeException | Error failure) {
            retirement.releaseUnused();
            throw failure;
        }
    }

    static final class DestinationWork {
        private final NavigationAccounting accounting;
        private NavigationAccounting.Charge charge;
        private Binding owner;
        private DestinationKey destination;
        private Reusable saved;

        record Reusable(RoadTail tail, PathJourneyPlanner.ReusableRoute route, Vec3 origin, long observation, boolean climbing) {}

        DestinationWork(NavigationAccounting accounting) {
            this.accounting = accounting;
        }

        Reusable find(Binding binding, DestinationKey key, Vec3 origin, ClientNavigationObservation observation, boolean climbing) {
            if (saved == null || !destination.equals(key) || !matches(binding)) return null;
            var route = saved.origin().equals(origin) && saved.observation() == observation.revision() && saved.climbing() == climbing
                ? saved.route() : null;
            return new Reusable(saved.tail(), route, origin, observation.revision(), climbing);
        }

        boolean remember(ClientNavigationPlan plan) {
            var selected = plan.tail();
            var roads = plan.owner.backend instanceof Authored authored ? authored : null;
            var route = roads == null ? null : roads.planner().reusableRoute();
            if (selected == null && route == null)
                return saved != null && matches(plan.binding) && saved.tail() != null
                    && owner.target().destination().equals(plan.binding.target().destination())
                    && Objects.equals(owner.target().objectId(), plan.binding.target().objectId());
            if (saved != null && saved.tail() == selected && saved.route() == route && matches(plan.binding)) return true;

            clear();
            long units = selected == null ? 0 : selected.passages();
            if (route != null) units += route.window().route().waypoints().size() + route.window().route().segments().size();
            charge = accounting.retain(NavigationAccounting.Kind.TEMPORARY_UNITS, units);
            owner = plan.binding();
            destination = selected == null ? route.destination() : selected.destination();
            saved = new Reusable(selected, route, plan.position(), plan.observation().revision(), roads != null && roads.climbing());
            return true;
        }

        private boolean matches(Binding binding) {
            return owner.level() == binding.level() && owner.accessRevision() == binding.accessRevision()
                && owner.boundaryGeneration() == binding.boundaryGeneration() && owner.motionEpoch() == binding.motionEpoch()
                && owner.routingPolicy() == binding.routingPolicy();
        }

        void observe(NavigationRequestDiagnostics prior, NavigationRequestDiagnostics current) {
            if (current == null) return;
            if (current.tail() == RoadTail.Use.INVALIDATED) clear();
            if (current.tail() == RoadTail.Use.REUSED && (prior == null || prior.tail() != RoadTail.Use.REUSED))
                PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_DESTINATION_WORK_REUSES, 1);
        }

        void clear() {
            owner = null;
            saved = null;
            destination = null;
            if (charge != null) charge.close();
            charge = null;
        }
    }

    static final class Owner {
        private final Backend backend;
        private final ClientNavigationRetirement.Ticket ticket;
        private final NavigationAccounting.Charge charge;
        private final ClientNavigationSearch.Metrics metrics = new ClientNavigationSearch.Metrics();
        private CompletableFuture<Void> settled;

        Owner(Backend backend, ClientNavigationRetirement.Ticket ticket, NavigationAccounting accounting) {
            this.backend = backend;
            this.ticket = ticket;
            charge = accounting.retain(NavigationAccounting.Kind.TEMPORARY_UNITS, backend.planner().retainedUnits());
        }

        CompletableFuture<Void> retire(long request) {
            if (settled == null) settled = ticket.retire(request, backend.planner()::retire, charge::close);
            return settled;
        }
    }

    boolean replaysRoute() { return owner.backend instanceof Authored authored && authored.replayed(); }

    boolean physical() { return owner.backend instanceof Physical; }
    ClientNavigationSearch.Metrics metrics() { return owner.metrics; }

    static ClientNavigationPlan activePhysical(PendingNavigationRequest pending, ClientRoutePresentation.AcceptedRoute accepted) {
        var active = pending != null ? pending.plan : accepted == null ? null : accepted.producer;
        return active != null && active.physical() ? active : null;
    }

    static boolean canRebase(PendingNavigationRequest pending, ClientRoutePresentation.AcceptedRoute accepted, Binding next) {
        var source = activePhysical(pending, accepted);
        return source != null && source.binding().sameDestination(next);
    }

    // The road tail selected so far; it outlives this plan's pose, unlike its attachment.
    RoadTail tail() {
        return switch (owner.backend) {
            case Certified certified -> certified.planner.tail();
            case Authored(var roads, var ignored, var replay) -> roads.tail();
            case Physical ignored -> null;
        };
    }

    NavigationRequestDiagnostics diagnostics(NavigationRequestDiagnostics.RestartReason restart,
            NavigationRequestDiagnostics.PhysicalFallback fallback) {
        var backend = switch (owner.backend) {
            case Certified ignored -> NavigationRequestDiagnostics.Backend.CERTIFIED;
            case Authored ignored -> NavigationRequestDiagnostics.Backend.AUTHORED;
            case Physical ignored -> NavigationRequestDiagnostics.Backend.PHYSICAL;
        };
        return diagnose(new NavigationRequestDiagnostics(id, binding.routingPolicy(), backend, restart, fallback, null, null,
            false, null, null, null, null, "selected", null));
    }

    // Reads planner progress between slices, so the worker is not mutating it.
    NavigationRequestDiagnostics diagnose(NavigationRequestDiagnostics current) {
        current = current.timed(metrics().snapshot());
        return switch (owner.backend) {
            case Certified certified -> {
                var progress = certified.planner.progress();
                yield current.planned(progress.stage().name(), name(progress.attachment()), progress.destinationPolicy(),
                    name(progress.fallback()), progress.tail(), progress.guarantee(), progress.selection());
            }
            case Authored(var roads, var ignored, var replay) -> {
                var progress = roads.progress();
                yield current.planned(progress.stage().name(), name(progress.attachment()), false, null,
                    progress.tail(), progress.guarantee(), progress.selection());
            }
            case Physical ignored -> current;
        };
    }

    private static String name(Enum<?> value) { return value == null ? null : value.name(); }

    Runnable retainWork() { return owner.backend.planner().retainWork(); }
    void resize(long units) { owner.charge.resize(units); }
    CompletableFuture<Void> retire() { return owner.retire(id); }

    Outcome advance(int budget, RouteWindow previous, boolean warm, Rebase nextStart, NavigationAccessSnapshot access,
            PerformanceStage stage, Runnable checkpoint) throws IOException {
        var deadline = new NavigationDeadline(System::nanoTime, CONTINUATION_NANOS, checkpoint);
        try (var ignored = PerformanceTimer.start(stage)) {
            if (owner.backend instanceof Certified certified)
                return certified(certified.advance(budget, previous, deadline), certified.planner.retainedUnits());
            if (owner.backend instanceof Authored(var roads, var ignoredBackend, var replay)) {
                var result = roads.advance(budget, previous, deadline);
                for (int slice = 1; result instanceof PathJourneyPlanner.Result.Incomplete && slice < MAX_SLICES_PER_SUBMISSION && deadline.canStartStep(); slice++) {
                    result = roads.advance(budget, previous, deadline);
                }
                var diagnostic = Veiled.LOGGER.isDebugEnabled() ? roads.progress() : null;
                return new Outcome.Road(result, roads.retainedUnits(), diagnostic);
            }
            var planner = ((Physical) owner.backend).planner();
            planner.access(access.blockedPositions());
            if (warm) {
                boolean finished = planner.prepareReverse(512, deadline);
                return new Outcome.Warm(finished, planner.retainedUnits());
            }
            if (nextStart != null) {
                planner.moveStart(position, nextStart.climbing(), nextStart.seed());
                PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_PHYSICAL_REBASES, 1);
            }
            var result = planner.searchWindows(budget, previous, deadline);
            for (int slice = 1; result instanceof PagedRouteResult.Searching(NavigationSearchResult.Incomplete(var pages))
                    && pages.isEmpty() && slice < MAX_SLICES_PER_SUBMISSION && deadline.canStartStep(); slice++) {
                result = planner.searchWindows(budget, previous, deadline);
            }
            return new Outcome.Ordinary(result, planner.retainedUnits());
        } finally {
            var counter = physical() ? PerformanceCounter.NAVIGATION_PHYSICAL_SLICE_WORK : PerformanceCounter.NAVIGATION_ROAD_SLICE_WORK;
            PerformanceRegistry.shared.add(counter, deadline.work());
            long overshoot = deadline.overshoot();
            if (overshoot > 0) PerformanceRegistry.shared.recordWall(PerformanceStage.NAVIGATION_SLICE_OVERSHOOT, overshoot);
        }
    }

    private Outcome certified(AuthoredJourneyPlanner.Result result, long units) {
        return switch (result) {
            case AuthoredJourneyPlanner.Result.Ready(var window) -> new Outcome.Proven(window, units);
            case AuthoredJourneyPlanner.Result.AwaitingPaths(var keys) -> new Outcome.Road(new PathJourneyPlanner.Result.AwaitingPaths(keys), units, null);
            case AuthoredJourneyPlanner.Result.AwaitingPhysical(var keys) -> new Outcome.Road(new PathJourneyPlanner.Result.AwaitingPhysical(keys), units, null);
            case AuthoredJourneyPlanner.Result.Incomplete ignored -> new Outcome.Road(new PathJourneyPlanner.Result.Incomplete(), units, null);
            default -> new Outcome.Problem(problem(result), units);
        };
    }

    Terminal problem(AuthoredJourneyPlanner.Result result) {
        return switch (result) {
            case AuthoredJourneyPlanner.Result.NoLegalJoin ignored -> new Negative(binding, position, observation.revision(), NegativeKind.NO_START);
            case AuthoredJourneyPlanner.Result.NoAllowedRoute ignored -> new Negative(binding, position, observation.revision(), NegativeKind.UNREACHABLE);
            case AuthoredJourneyPlanner.Result.ResourceUnavailable ignored -> new Unavailable(binding, position, UnavailableReason.RESOURCE_UNAVAILABLE);
            default -> throw new IllegalArgumentException("Certified planner result is not terminal");
        };
    }

    void trace(NavigationManifestPayload manifest, long routeGeneration, String stage, Object outcome) {
        Veiled.LOGGER.debug("Navigation request={} context={}/{} target={}/{} artifact={}/{} access={} policy={} motion={} generation={} stage={} outcome={}",
            id, manifest.contextSequence(), manifest.dimension(), binding.target().targetId(),
            binding.target().targetRevision(), manifest.revision(), manifest.hash(), binding.accessRevision(), binding.routingPolicy(), binding.motionEpoch(),
            routeGeneration, stage, outcome);
    }

    sealed interface Admission permits InitialAdmission, RebaseAdmission { Binding binding(); }
    record InitialAdmission(Binding binding) implements Admission {}
    record RebaseAdmission(Binding binding, ClientNavigationPlan source) implements Admission {}

    static boolean initialOriginMoved(NavigationRoutingPolicy policy, Vec3 origin, Vec3 current) {
        return policy.permitsPhysicalFallback() ? origin.distanceToSqr(current) > 16 : !origin.equals(current);
    }

    enum OriginMove { NONE, REBASE_PHYSICAL, RESTART_ATTACHMENT }

    // Movement while planning rebuilds only the local attachment; physical fallback stays reserved for authored failure.
    static OriginMove originMove(NavigationRoutingPolicy policy, boolean physical, Vec3 origin, Vec3 current) {
        if (!initialOriginMoved(policy, origin, current)) return OriginMove.NONE;
        return physical ? OriginMove.REBASE_PHYSICAL : OriginMove.RESTART_ATTACHMENT;
    }

    sealed interface Terminal permits Negative, Failed, Unavailable {
        Binding binding();
        Vec3 position();

        default boolean positionChanged(Vec3 current) {
            return binding().routingPolicy().permitsPhysicalFallback()
                ? position().distanceToSqr(current) > 2.25 : !position().equals(current);
        }

        default boolean appliesTo(Minecraft client, boolean continuation) {
            return continuation || client.player.onGround() && !positionChanged(client.player.position());
        }
    }
    enum NegativeKind { NO_START, UNREACHABLE }
    record Negative(Binding binding, Vec3 position, long observation, NegativeKind kind) implements Terminal {}
    record Failed(Binding binding, Vec3 position, Throwable failure) implements Terminal {}
    record Unavailable(Binding binding, Vec3 position, UnavailableReason reason) implements Terminal {}

    record Binding(GuidanceTarget target, long boundaryGeneration, long accessRevision, ClientLevel level,
            NavigationRoutingPolicy routingPolicy, long motionEpoch) {
        static Binding capture(Minecraft client, NavigationManifestPayload manifest, NavigationRoutingPolicy policy,
                long accessRevision, long motionEpoch, boolean followingProof) {
            var context = ClientSpatialState.context();
            var target = ClientSpatialState.target();
            var level = client.level;
            if (client.player == null || level == null || context == null || target == null || target.localOnly()
                    || !context.id().value().equals(manifest.matchId()) || ClientSpatialState.sequence() != manifest.contextSequence()
                    || !context.dimension().equals(manifest.dimension())
                    || !level.dimension().identifier().toString().equals(manifest.dimension())) return null;

            var position = client.player.position();
            if (!followingProof && target.destination().contains(position.x, position.y, position.z))
                return null;
            return new Binding(target, ClientBoundaryState.generation(), accessRevision, level, policy, motionEpoch);
        }

        Binding {
            Objects.requireNonNull(target);
            Objects.requireNonNull(level);
            Objects.requireNonNull(routingPolicy);
        }

        boolean sameDestination(Binding next) {
            return level == next.level && boundaryGeneration == next.boundaryGeneration && motionEpoch == next.motionEpoch
                && routingPolicy == next.routingPolicy && target.equals(next.target);
        }

        boolean supportsAttachment(boolean grounded, boolean climbing) {
            return grounded || climbing && routingPolicy.permitsPhysicalFallback();
        }
    }
    record RouteAttempt(Binding binding, long started) {}
    record Rebase(NavigationSeedGeometry seed, boolean climbing) {}

    record Submission(ClientNavigationPlan plan, SpatialWorkOwner owner, NavigationAccessSnapshot access,
            JourneyWindow previous, PendingNavigationRequest pending) {
        boolean ownedBy(PendingNavigationRequest active, ClientRoutePresentation.AcceptedRoute accepted, JourneyWindow current) {
            return previous == null ? pending == active : accepted != null && plan == accepted.producer && previous == current;
        }

        boolean initialPoseAvailable(Minecraft client) {
            return pending.landing == null && client.player != null
                && !initialOriginMoved(plan.binding().routingPolicy(), plan.position(), client.player.position());
        }

        boolean current(Minecraft client, NavigationAccessSnapshot appliedAccess, ClientNavigationMotion motion,
                NavigationRoutingPolicy routingPolicy) {
            var binding = plan.binding();
            return access == appliedAccess && binding.accessRevision() == access.revision() && owner.current()
                && client.level == binding.level() && binding.boundaryGeneration() == ClientBoundaryState.generation()
                && binding.motionEpoch() == motion.epoch() && binding.routingPolicy() == routingPolicy
                && motion.continuous(client.player, client.level, ClientSpatialState.sequence())
                && Objects.equals(binding.target(), ClientSpatialState.target())
                && (previous != null || routingPolicy.permitsPhysicalFallback() || !client.player.onGround()
                    || !initialOriginMoved(routingPolicy, plan.position(), client.player.position()));
        }
    }

    sealed interface Outcome {
        long units();
        record Road(PathJourneyPlanner.Result result, long units, PathJourneyPlanner.Progress diagnostic) implements Outcome {}
        record Ordinary(PagedRouteResult result, long units) implements Outcome {}
        record Warm(boolean finished, long units) implements Outcome {}
        record Proven(GuidedRouteWindow window, long units) implements Outcome {}
        record Problem(Terminal terminal, long units) implements Outcome {}
    }
}
