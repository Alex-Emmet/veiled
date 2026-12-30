package net.methanium.veiled.client.navigation;

import java.util.Set;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.display.DisplayRouteBuilder;
import net.methanium.veiled.infrastructure.navigation.display.GuidanceLine;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.methanium.veiled.spatial.GuidanceTarget;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

/** Builds the accepted route's display corners within a fixed amount of work per client tick. */
final class ClientDisplayRoute {
    private static final int STRIDES_PER_TICK = 128;

    record Request(ClientLevel level, GuidanceTarget target, NavigationRoute path, Set<Vec3> kept, CompiledMovementPlan boundary) {}

    private Request request, shownFor;
    private ClientDisplayTerrain terrain;
    private DisplayRouteBuilder builder;
    private NavigationPathRenderer.Raised shown;
    private boolean stale;

    void show(Request next) {
        if (next.equals(request)) {
            if (next.equals(shownFor)) NavigationPathRenderer.display(shown);
            return;
        }
        request = next;
        start();
    }

    void tick() {
        if (request == null) return;
        // A running build finishes first, so steady chunk loading cannot keep restarting it.
        if (stale && builder == null) start();
        if (builder == null) return;

        long started = System.nanoTime();
        boolean complete = builder.advance(STRIDES_PER_TICK);
        PerformanceRegistry.shared.recordWall(PerformanceStage.NAVIGATION_DISPLAY_ROUTE, System.nanoTime() - started);
        if (!complete) return;
        var route = builder.result();
        shown = new NavigationPathRenderer.Raised(route, GuidanceLine.raise(route, terrain), request.boundary());
        shownFor = request;
        builder = null;
        NavigationPathRenderer.display(shown);
    }

    void geometryChanged(ClientLevel level, BlockPos pos) {
        stale |= request != null && request.level() == level && terrain.changed(pos);
    }

    void chunkChanged(ClientLevel level, ChunkPos pos) {
        stale |= request != null && request.level() == level && terrain.covers(pos);
    }

    // The last corners stay available, so a replacement path to the same target can keep them.
    void clear() {
        request = null;
        terrain = null;
        builder = null;
    }

    private void start() {
        stale = false;
        terrain = new ClientDisplayTerrain(request.level());
        boolean sameTarget = shownFor != null && shownFor.level() == request.level() && shownFor.target().equals(request.target());
        builder = new DisplayRouteBuilder(request.path(), request.kept(), terrain.checks(request.boundary()), sameTarget ? shown.route() : null);
    }
}
