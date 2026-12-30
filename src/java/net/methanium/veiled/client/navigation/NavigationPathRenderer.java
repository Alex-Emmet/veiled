package net.methanium.veiled.client.navigation;

import java.util.concurrent.atomic.AtomicReference;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.direction.WalkField;
import net.methanium.veiled.infrastructure.navigation.display.DisplayRoute;
import net.methanium.veiled.infrastructure.navigation.display.GuidanceLine;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

/** The accepted route and the straightened line drawn for it. */
public final class NavigationPathRenderer {
    private static GuidanceRoute guidance;
    private static ClientLevel acceptedLevel;
    private static long anchorRevision;
    private static int routeSegment;
    private static double routeFraction;
    private static int blockedSegment = -1;
    private static Raised display;
    private static Display shown;
    private static final AtomicReference<FirstDraw> firstDraw = new AtomicReference<>();

    /** {@code displayed} is false while the previous corners stand in for this route's. */
    record Accepted(long context, long generation, boolean displayed, boolean arrived) {}
    record Raised(DisplayRoute route, GuidanceLine line, CompiledMovementPlan boundary, WalkField field) {}
    /** The corner-to-corner route with the player's distance along it and the distance at which it is blocked. */
    record Display(Raised raised, double progress, double blocked) {}
    private record FirstDraw(long context, long generation, long started, long acceptedAt) {}

    private NavigationPathRenderer() {}

    static void update(GuidanceRoute route) {
        var previous = guidance;
        boolean sameTarget = previous != null && acceptedLevel == Minecraft.getInstance().level
            && previous.contextSequence() == route.contextSequence() && previous.target().equals(route.target());
        // Until the new corners are ready, keep showing the old ones where the player last was.
        shown = sameTarget ? display() : null;
        display = null;
        guidance = route;
        if (!sameTarget) snapAnchor();
        acceptedLevel = Minecraft.getInstance().level;
        routeSegment = 0;
        routeFraction = 0;
        blockedSegment = -1;
    }

    static void progress(int segmentIndex, double fraction) {
        routeSegment = segmentIndex;
        routeFraction = fraction;
    }

    static void display(Raised next) { display = next; }

    static long anchorRevision() { return anchorRevision; }

    static void snapAnchor() { anchorRevision++; }

    static Display display() {
        if (display != null) shown = new Display(display, display.route().distance(routeSegment, routeFraction),
            blockedSegment < 0 ? Double.POSITIVE_INFINITY : display.route().distance(blockedSegment, 0));
        return shown;
    }

    static void clipAt(int segment) { blockedSegment = segment; }

    static void trackFirstDraw(long context, long generation, long started, long acceptedAt) {
        firstDraw.set(new FirstDraw(context, generation, started, acceptedAt));
    }

    static void routeDrawn(long context, long generation) {
        var pending = firstDraw.get();
        if (pending != null && pending.context() == context && pending.generation() <= generation
                && firstDraw.compareAndSet(pending, null)) {
            long drawnAt = System.nanoTime();
            PerformanceRegistry.shared.recordWall(PerformanceStage.NAVIGATION_FIRST_DRAW, drawnAt - pending.started());
            PerformanceRegistry.shared.recordWall(PerformanceStage.NAVIGATION_ROUTE_DRAW_WAIT, drawnAt - pending.acceptedAt());
        }
    }

    public static void clear() {
        firstDraw.set(null);
        guidance = null;
        acceptedLevel = null;
        display = null;
        shown = null;
        snapAnchor();
    }

    static Accepted route(ClientLevel level, String dimension, Vec3 body) {
        var route = guidance;
        if (route == null || acceptedLevel != level || !dimension.equals(route.dimension())
                || !ClientSpatialState.matches(route.target().contextId(), route.contextSequence())
                || !route.target().equals(ClientSpatialState.target())) return null;
        return new Accepted(ClientSpatialState.sequence(), route.generation(), display != null,
            route.target().destination().contains(body.x, body.y, body.z));
    }
}
