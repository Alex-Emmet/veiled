package net.methanium.veiled.client.navigation;

import java.util.Set;
import java.util.function.Supplier;
import net.methanium.veiled.client.boundary.ClientBoundaryState;
import net.methanium.veiled.client.navigation.ClientNavigationPages.Dependencies;
import net.methanium.veiled.client.navigation.ClientNavigationPages.Ready;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Binding;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.RouteAttempt;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Terminal;
import net.methanium.veiled.client.navigation.ClientNavigationService.Status;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.path.AuthoredJourneyCursor;
import net.methanium.veiled.infrastructure.navigation.path.GuidedRouteWindow;
import net.methanium.veiled.infrastructure.navigation.path.GuidanceJourney.JourneyWindow;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationAccessSnapshot;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRouteProgress;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.methanium.veiled.spatial.GuidanceTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class ClientRoutePresentation {
    enum Follow { CONTINUITY_LOST, ARRIVED, HOLDING, REPLAN, ADVANCED }

    static final class AcceptedRoute {
        Binding binding;
        final NavigationAccessSnapshot certifiedAccess;
        ClientNavigationPlan producer;
        Dependencies dependencies = Ready.INSTANCE;
        boolean reversePrepared;

        AcceptedRoute(Binding binding, NavigationAccessSnapshot access) {
            this.binding = binding;
            certifiedAccess = access;
        }

        ClientNavigationPlan detachProducer() {
            var detached = producer;
            producer = null;
            dependencies = Ready.INSTANCE;
            return detached;
        }
    }

    final ClientRoutePlayback playback = new ClientRoutePlayback();
    final ClientGuidedProgress guided = new ClientGuidedProgress();
    final ClientDisplayRoute display = new ClientDisplayRoute();
    boolean obstructed;

    private final NavigationManifestPayload manifest;
    private final NavigationAccounting accounting;
    private NavigationAccounting.Charge resident;
    private long generation;
    private Vec3 prefetchedLanding;
    private int sampledBlock = -1, proofBlock = -1;

    ClientRoutePresentation(NavigationManifestPayload manifest, NavigationAccounting accounting) {
        this.manifest = manifest;
        this.accounting = accounting;
    }

    long generation() { return generation; }

    boolean resumeAccess(AcceptedRoute accepted, Binding binding, NavigationAccessSnapshot access, boolean grounded, Vec3 position) {
        if (accepted.binding.equals(binding) || !accepted.binding.sameDestination(binding) || !grounded
                || !guided.tracedFeet().equals(position) || accepted.producer == null
                    && !playback.current.geometry().last() && (playback.next == null || !playback.next.geometry().last())
                || !accepted.certifiedAccess.blockedPortals().containsAll(access.blockedPortals())
                || !accepted.certifiedAccess.blockedPositions().containsAll(access.blockedPositions())) return false;
        accepted.binding = binding;
        if (accepted.producer != null) {
            var producer = accepted.producer;
            accepted.producer = new ClientNavigationPlan(producer.id(), binding, producer.position(), producer.observation(), producer.owner());
        }
        render(binding.target());
        clipObstruction();
        return true;
    }

    Status status(Terminal terminal, boolean routeAccepted, boolean held, boolean repairing, boolean loading, boolean finding) {
        boolean continuation = playback.continuationPending();
        if (held) return Status.UNAVAILABLE;
        if (guided.active() && obstructed) return Status.BLOCKED;
        if (terminal instanceof ClientNavigationPlan.Negative negative) {
            if (negative.kind() == ClientNavigationPlan.NegativeKind.NO_START
                    && !negative.binding().routingPolicy().permitsPhysicalFallback()) return Status.NO_LEGAL_JOIN;
            if (negative.kind() == ClientNavigationPlan.NegativeKind.UNREACHABLE && (!routeAccepted || continuation)) return Status.UNREACHABLE;
        }
        if ((terminal instanceof ClientNavigationPlan.Failed || terminal instanceof ClientNavigationPlan.Unavailable)
                && (!routeAccepted || continuation)) return Status.UNAVAILABLE;
        if (repairing || obstructed) return Status.REROUTING;
        if (continuation) return Status.CONTINUING;
        if (routeAccepted) return playback.elevationStatus();
        if (loading) return Status.LOADING;
        return finding ? Status.FINDING : Status.NONE;
    }

    Follow follow(Minecraft client, GuidanceTarget target, Vec3 position, boolean airborne, boolean sample,
            ClientNavigationPages pages, ClientRouteRepair repair, Set<BlockPos> blocked,
            Supplier<ClientGuidedMovement> movement, Supplier<NavigationSeedGeometry> seed) {
        var verifier = guided.active() ? movement.get() : null;
        if (guided.active()) NavigationPathRenderer.connector(null);
        var tracking = track(position, airborne, client.player.onGround(), pages, verifier);
        if (tracking == AuthoredJourneyCursor.State.REATTACH) return Follow.CONTINUITY_LOST;
        if (tracking == AuthoredJourneyCursor.State.COMPLETE) return Follow.ARRIVED;
        if (tracking == AuthoredJourneyCursor.State.WAITING_FOR_WINDOW && guided.activate(playback)) {
            sampledBlock = proofBlock = -1;
            charge();
            render(target);
            sample = true;
        }
        if (sample) sampleObstruction(seed.get());
        if (offRoute()) {
            if (obstructed) renderProgress();
            return airborne || guided.active() || rejoin(repair, client, target, position, blocked, seed)
                ? Follow.HOLDING : Follow.REPLAN;
        }

        if (repair.active()) repair.clear();
        advance(position, airborne, target);
        if (!guided.active()) ClientRouteConnectors.update(client, playback, position, manifest.dimension(), blocked, seed);
        else if (tracking == AuthoredJourneyCursor.State.TRACKING && client.player.onGround())
            ClientRouteConnectors.updateGuided(guided, playback, position, verifier);
        return Follow.ADVANCED;
    }

    enum Adoption { READY, STALE_ORIGIN, BLOCKED, ARRIVED }

    Adoption adopt(Minecraft client, ClientNavigationPlan plan, NavigationRoute route, JourneyWindow window,
            NavigationSeedGeometry seed, long observationRevision, Set<BlockPos> blocked, RouteAttempt attempt, Runnable clear) {
        var player = client.player;
        var position = player.position();
        var binding = plan.binding();
        if (binding.target().destination().contains(position.x, position.y, position.z)) return Adoption.ARRIVED;
        NavigationRouteProgress projection;
        if (!binding.routingPolicy().permitsPhysicalFallback()) {
            if (!plan.position().equals(position) || !player.onGround() || plan.observation().revision() != observationRevision)
                return Adoption.STALE_ORIGIN;
            clear.run();
            if (!(window instanceof GuidedRouteWindow evidence)
                    || !guided.start(evidence, new AuthoredJourneyCursor.Pose(position, true), binding.motionEpoch()))
                return Adoption.BLOCKED;
            projection = new NavigationRouteProgress();
        } else {
            projection = legacyProjection(client, route, position, blocked, seed);
            if (projection == null) return Adoption.BLOCKED;
            clear.run();
        }
        playback.current = window;
        adopt(route, projection, attempt);
        return Adoption.READY;
    }

    NavigationRouteProgress legacyProjection(Minecraft client, NavigationRoute candidate, Vec3 position,
            Set<BlockPos> blocked, NavigationSeedGeometry seed) {
        var projection = new NavigationRouteProgress();
        projection.update(candidate, position, !client.player.onGround());
        return projection.distanceSquared() <= 2.25
            && ClientRouteConnectors.clear(client, candidate, projection, position, manifest.dimension(), blocked, seed)
            ? projection : null;
    }

    void adopt(NavigationRoute route, NavigationRouteProgress projection, RouteAttempt attempt) {
        generation = ClientNavigationService.nextRouteGeneration();
        playback.progress = projection;
        playback.route = route;
        charge();

        if (attempt != null) {
            long acceptedAt = System.nanoTime();
            PerformanceRegistry.shared.recordWall(PerformanceStage.NAVIGATION_FIRST_ROUTE, acceptedAt - attempt.started());
            NavigationPathRenderer.trackFirstDraw(manifest.contextSequence(), generation, attempt.started(),
                acceptedAt, PerformanceStage.NAVIGATION_FIRST_DRAW);
        }
    }

    private AuthoredJourneyCursor.State track(Vec3 position, boolean airborne, boolean grounded, ClientNavigationPages pages,
            AuthoredJourneyCursor.Movement movement) {
        var state = AuthoredJourneyCursor.State.TRACKING;
        if (!guided.active()) playback.progress.update(playback.route, position, airborne);
        else {
            state = guided.follow(playback, position, grounded, movement);
            if (state == AuthoredJourneyCursor.State.REATTACH || state == AuthoredJourneyCursor.State.COMPLETE) return state;
            int blocked = state == AuthoredJourneyCursor.State.BLOCKED ? playback.progress.segmentIndex() : -1;
            if (blocked != proofBlock) {
                proofBlock = blocked;
                clipObstruction();
            }
        }
        var landing = playback.upcomingLanding();
        if (landing != null && !landing.equals(prefetchedLanding)) {
            prefetchedLanding = landing;
            pages.prefetchLanding(position, landing);
        }
        return state;
    }

    void sampleObstruction(NavigationSeedGeometry seed) {
        sampledBlock = ClientRouteConnectors.firstBlockedSegment(playback, seed);
        clipObstruction();
    }

    private void clipObstruction() {
        int blocked = proofBlock < 0 ? sampledBlock : sampledBlock < 0 ? proofBlock : Math.min(proofBlock, sampledBlock);
        obstructed = blocked >= 0;
        NavigationPathRenderer.clipAt(blocked);
    }

    boolean offRoute() {
        return obstructed || !guided.active() && playback.progress.distanceSquared() > ClientRouteRepair.REJOIN_DISTANCE_SQUARED;
    }

    private void advance(Vec3 position, boolean airborne, GuidanceTarget target) {
        if (!guided.active() && playback.advance(position, airborne)) {
            charge();
            render(target);
        } else renderProgress();
    }

    boolean rejoin(ClientRouteRepair repair, Minecraft client, GuidanceTarget target, Vec3 position, Set<BlockPos> blocked,
            Supplier<NavigationSeedGeometry> seed) {
        var result = repair.rejoin(client, playback, position, manifest.dimension(), blocked, seed);
        if (result == null) return repair.active();
        sampledBlock = -1;
        obstructed = false;
        playback.repair(result.route(), result.progress(), result.connection());
        generation = ClientNavigationService.nextRouteGeneration();
        charge();
        repair.trackDisplay(manifest.contextSequence(), generation, result.connection().direct());
        render(target);
        return true;
    }

    void render(GuidanceTarget target) {
        var window = playback.repaired() || playback.current == null ? null : playback.current.geometry();
        NavigationPathRenderer.update(new GuidanceRoute(manifest.contextSequence(), manifest.dimension(), target, playback.route,
            generation, window == null ? 0 : window.startSegment(), window == null ? 0 : window.startDistance(), guided.active()));
        if (!guided.active()) display.show(new ClientDisplayRoute.Request(Minecraft.getInstance().level, target, playback.route,
            playback.current == null ? Set.of() : playback.current.geometry().roadBends(),
            ClientBoundaryState.collisionPlan(ClientSpatialState.context(), manifest.dimension())));
        renderProgress();
    }

    void renderProgress() {
        if (guided.active()) guided.render(playback, generation);
        else NavigationPathRenderer.progress(playback.progress.segmentIndex(), playback.progress.fraction());
    }

    void charge() {
        long units = playback.retainedUnits();
        if (resident == null) resident = accounting.retain(NavigationAccounting.Kind.TEMPORARY_UNITS, units);
        else resident.resize(units);
    }

    boolean continuationDue() {
        var current = playback.current;
        return current != null && playback.next == null
            && current.geometry().shouldPrefetch(playback.windowProgress(), playback.progress.fraction());
    }

    void continueWith(JourneyWindow candidate) {
        playback.next = candidate;
        charge();
    }

    void clear(boolean retainPrefix) {
        guided.clear();
        obstructed = false;
        sampledBlock = proofBlock = -1;
        prefetchedLanding = null;
        playback.clear();
        display.clear();
        if (resident != null) resident.close();
        resident = null;
        if (!retainPrefix) NavigationPathRenderer.clear();
    }
}
