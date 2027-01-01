package net.methanium.veiled.client.navigation;

import java.util.Objects;
import java.util.Set;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.direction.WalkField;
import net.methanium.veiled.infrastructure.navigation.display.DisplayRouteBuilder;
import net.methanium.veiled.infrastructure.navigation.display.GuidanceLine;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.methanium.veiled.spatial.GuidanceTarget;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

/** Builds the accepted route's display corners in small steps, faster while no line is visible yet. */
final class ClientDisplayRoute {
    private static final int STRIDES = 128;
    private static final long FIRST_LINE_NANOS = 4_000_000, NEXT_LINE_NANOS = 2_000_000;

    record Request(ClientLevel level, GuidanceTarget target, NavigationRoute path, Set<Vec3> kept, CompiledMovementPlan boundary,
            WalkField field) {}

    private Request request, shownFor;
    private ClientDisplayTerrain terrain;
    private DisplayRouteBuilder builder;
    private NavigationPathRenderer.Raised shown;
    private boolean stale, visible;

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
        boolean complete = builder.advance(STRIDES);
        while (!complete && System.nanoTime() - started < (visible ? NEXT_LINE_NANOS : FIRST_LINE_NANOS)) complete = builder.advance(STRIDES);
        PerformanceRegistry.shared.recordWall(PerformanceStage.NAVIGATION_DISPLAY_ROUTE, System.nanoTime() - started);
        if (!complete) return;
        var route = builder.result();
        shown = new NavigationPathRenderer.Raised(route, GuidanceLine.raise(route, terrain), request.boundary(), request.field());
        shownFor = request;
        builder = null;
        visible = true;
        NavigationPathRenderer.display(shown);
    }

    /** The straightened route on screen, or null if it no longer belongs to the current one. */
    NavigationRoute shown() { return shown == null || !Objects.equals(request, shownFor) ? null : shown.route().route(); }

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
        visible = false;
    }

    private void start() {
        stale = false;
        terrain = new ClientDisplayTerrain(request.level());
        boolean sameTarget = shownFor != null && shownFor.level() == request.level() && shownFor.target().equals(request.target());
        visible &= sameTarget;
        builder = new DisplayRouteBuilder(request.path(), request.kept(), terrain.checks(request.boundary(), request.field()), sameTarget ? shown.route() : null);
    }
}
