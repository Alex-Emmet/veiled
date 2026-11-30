package net.methanium.veiled.client.navigation;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.boundary.ClientBoundaryState;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedValidator;
import net.methanium.veiled.infrastructure.navigation.search.AStarPathfinder;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRouteProgress;
import net.methanium.veiled.infrastructure.navigation.search.NavigationSearchController;
import net.methanium.veiled.infrastructure.navigation.search.NavigationWorkLeases;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class ClientRouteRepair {
    static final double REJOIN_DISTANCE_SQUARED = .75 * .75;

    record Rejoined(NavigationRoute route, NavigationRouteProgress progress, ClientRoutePlayback.Join connection) {}

    private static final int NODES_PER_TICK = 24;
    private record Job(AStarPathfinder.Rejoin search, NavigationAccounting.Charge charge, NavigationWorkLeases leases) {}

    private final NavigationSearchController searches;
    private final NavigationAccounting accounting;
    private final ClientNavigationWait searchWait = new ClientNavigationWait();
    private Job job;
    private NavigationRoute result;
    private long started;

    ClientRouteRepair(Executor worker, Executor owner, NavigationAccounting accounting) {
        searches = new NavigationSearchController(worker, owner);
        this.accounting = accounting;
    }

    boolean active() { return job != null; }
    Rejoined rejoin(Minecraft client, ClientRoutePlayback playback, Vec3 position, String dimension,
            Set<BlockPos> blocked, java.util.function.Supplier<NavigationSeedGeometry> sample) {
        var join = connect(client, playback, position, dimension, blocked, sample);
        if (join == null) return null;
        var route = playback.splice(join);
        var progress = new NavigationRouteProgress();
        progress.update(route, position);
        if (progress.distanceSquared() > REJOIN_DISTANCE_SQUARED
                || !join.direct() && !ClientRouteConnectors.clear(client, route, progress, position, dimension, blocked, sample.get()))
            return null;
        return new Rejoined(route, progress, join);
    }

    private ClientRoutePlayback.Join connect(Minecraft client, ClientRoutePlayback playback, Vec3 position, String dimension,
            Set<BlockPos> blocked, java.util.function.Supplier<NavigationSeedGeometry> sample) {
        if (job == null) {
            started = System.nanoTime();
            var geometry = sample.get();
            var boundary = ClientBoundaryState.collisionPlan(ClientSpatialState.context(), dimension);
            var validator = new NavigationSeedValidator(position, ClientRouteConnectors.climbing(client), geometry, boundary, blocked);
            var join = playback.directRejoin(position, validator);
            if (join != null) return join;

            var goals = playback.rejoinGoals(position, geometry.obstacles());
            if (goals.isEmpty()) return null;
            start(geometry, boundary, blocked, position, goals);
        }

        tick();
        if (result == null) return null;
        var join = playback.searchedJoin(result);
        clear();
        return join;
    }

    void trackDisplay(long context, long generation, boolean direct) {
        if (direct) PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_DIRECT_REJOINS, 1);
        long acceptedAt = System.nanoTime();
        PerformanceRegistry.shared.recordWall(PerformanceStage.NAVIGATION_LOCAL_REJOIN, acceptedAt - started);
        NavigationPathRenderer.trackFirstDraw(context, generation, started, acceptedAt, PerformanceStage.NAVIGATION_REJOIN_DRAW);
    }

    private void start(NavigationSeedGeometry geometry, CompiledMovementPlan boundary, Set<BlockPos> blocked,
            Vec3 origin, List<Vec3> goals) {
        var search = AStarPathfinder.rejoin(geometry, boundary, blocked, origin, goals);
        var charge = accounting.retain(NavigationAccounting.Kind.TEMPORARY_UNITS, search.retainedUnits());
        job = new Job(search, charge, new NavigationWorkLeases(charge::close));
    }

    private void tick() {
        if (result != null || searches.searching()) return;
        var current = job;
        searchWait.resume(System.nanoTime(), PerformanceRegistry.shared);
        searches.request(checkpoint -> current.search().advance(NODES_PER_TICK, checkpoint), route -> {
            current.charge().resize(current.search().retainedUnits());
            result = route;
            if (route == null) searchWait.pause(PerformanceStage.NAVIGATION_REJOIN_RESUBMIT_WAIT, System.nanoTime());
        }, failure -> {
            if (failure instanceof RejectedExecutionException) return;
            Veiled.LOGGER.warn("Local navigation search failed", failure);
            result = NavigationRoute.EMPTY;
        }, current.leases().retain());
    }

    void clear() {
        searchWait.clear();
        searches.cancel();
        if (job != null) job.leases().retire();
        job = null;
        result = null;
    }

    CompletableFuture<Void> retire() { return searches.retire(); }
}
