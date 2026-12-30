package net.methanium.veiled.client.navigation;

import java.util.concurrent.atomic.AtomicReference;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.display.DisplayRoute;
import net.methanium.veiled.infrastructure.navigation.display.GuidanceLine;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationRoutePayload;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.participant.PositionView;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

public final class NavigationPathRenderer {
    private static NavigationRoutePayload guidance;
    private static GuidanceRoute spatialGuidance;
    private static ClientLevel acceptedLevel;
    private static long geometryRevision, anchorRevision;
    private static int routeSegment;
    private static double routeFraction;
    private static int blockedSegment = -1;
    private static Raised display;
    private static Display shown;
    private static final AtomicReference<FirstDraw> firstDraw = new AtomicReference<>();

    /** {@code displayed} is false while the previous corners stand in for this route's. */
    record Accepted(long context, long generation, boolean displayed, boolean authored, boolean arrived) {}
    record Raised(DisplayRoute route, GuidanceLine line, CompiledMovementPlan boundary) {}
    /** The corner-to-corner route with the player's distance along it and the distance at which it is blocked. */
    record Display(Raised raised, double progress, double blocked) {}
    private record FirstDraw(long context, long generation, long started, long acceptedAt, PerformanceStage stage) {}

    private NavigationPathRenderer() {}

    public static void update(NavigationRoutePayload payload) {
        if (ClientSpatialState.sequence() > 0) return;
        if (guidance == null || !guidance.destination().equals(payload.destination())) snapAnchor();
        guidance = payload.route().waypoints().isEmpty() ? null : payload;
        spatialGuidance = null;
        accepted();
        display = null;
        shown = null;
        if (guidance != null && acceptedLevel != null) displayPath(guidance.route(), null);
    }

    public static void update(GuidanceRoute route) {
        var previous = spatialGuidance;
        boolean sameTarget = previous != null && acceptedLevel == Minecraft.getInstance().level
            && previous.contextSequence() == route.contextSequence() && previous.target().equals(route.target());
        // Until the new corners are ready, keep showing the old ones where the player last was.
        shown = sameTarget ? display() : null;
        display = null;
        guidance = null;
        spatialGuidance = route.route().waypoints().isEmpty() ? null : route;
        if (!sameTarget) snapAnchor();
        accepted();
    }

    private static void accepted() {
        geometryRevision++;
        acceptedLevel = Minecraft.getInstance().level;
        routeSegment = 0;
        routeFraction = 0;
        blockedSegment = -1;
    }

    public static void progress(int segmentIndex, double fraction) {
        if (segmentIndex < routeSegment) return;
        routeFraction = segmentIndex == routeSegment ? Math.max(routeFraction, fraction) : fraction;
        routeSegment = segmentIndex;
    }

    static void authoredProgress(long acceptedGeneration, int segment, double fraction) {
        var current = spatialGuidance;
        if (current == null || current.generation() != acceptedGeneration) return;
        int count = current.route().segments().size();
        if (!Double.isFinite(fraction) || fraction < 0 || fraction > 1 || segment < 0 || (count == 0 ? segment != 0 : segment >= count))
            throw new IllegalArgumentException("Authored projection outside its window");
        routeSegment = segment;
        routeFraction = fraction;
    }

    static void display(Raised next) { display = next; }

    static long anchorRevision() { return anchorRevision; }

    static void snapAnchor() { anchorRevision++; }

    /** Shows a path without shortcuts, for guidance that has no display route of its own. */
    static void displayPath(NavigationRoute path, CompiledMovementPlan boundary) {
        var terrain = new ClientDisplayTerrain(acceptedLevel);
        var route = DisplayRoute.of(path);
        display(new Raised(route, GuidanceLine.raise(route, terrain), boundary));
    }

    static Display display() {
        if (display != null) shown = new Display(display, display.route().distance(routeSegment, routeFraction),
            blockedSegment < 0 ? Double.POSITIVE_INFINITY : display.route().distance(blockedSegment, 0));
        return shown;
    }

    static void clipAt(int segment) { blockedSegment = segment; }

    static void trackFirstDraw(long context, long generation, long started, long acceptedAt, PerformanceStage stage) {
        firstDraw.set(new FirstDraw(context, generation, started, acceptedAt, stage));
    }

    static void routeDrawn(long context, long generation) {
        var pending = firstDraw.get();
        if (pending != null && pending.context() == context && pending.generation() == generation
                && firstDraw.compareAndSet(pending, null)) {
            long drawnAt = System.nanoTime();
            PerformanceRegistry.shared.recordWall(pending.stage(), drawnAt - pending.started());
            PerformanceRegistry.shared.recordWall(PerformanceStage.NAVIGATION_ROUTE_DRAW_WAIT, drawnAt - pending.acceptedAt());
        }
    }

    public static void clear() {
        firstDraw.set(null);
        guidance = null;
        spatialGuidance = null;
        acceptedLevel = null;
        display = null;
        shown = null;
        snapAnchor();
    }

    static Accepted route(ClientLevel level, String dimension, Vec3 body) {
        if (acceptedLevel != level) return null;
        var route = spatialGuidance;
        long context = ClientSpatialState.sequence();
        if (route != null) {
            if (!dimension.equals(route.dimension()) || !ClientSpatialState.matches(route.target().contextId(), route.contextSequence())
                    || !route.target().equals(ClientSpatialState.target())) return null;
            return new Accepted(context, route.generation(), display != null, route.authoredProgress(),
                !route.authoredProgress() && route.target().destination().contains(body.x, body.y, body.z));
        }
        var legacy = guidance;
        if (context != 0 || legacy == null || !dimension.equals(legacy.destination().levelId())
                || !matches(legacy, ClientGameState.view())) return null;
        var destination = legacy.destination();
        double dx = body.x - destination.x();
        double dz = body.z - destination.z();
        boolean arrived = dx * dx + dz * dz <= destination.radius() * destination.radius()
            && Math.abs(body.y - destination.y()) <= PositionRegion.DEFAULT_VERTICAL_TOLERANCE;
        return new Accepted(context, geometryRevision, display != null, false, arrived);
    }

    public static boolean matches(NavigationRoutePayload payload, PlayerGameView view) {
        if (view == null || view.requiredPosition() == null || !view.matchId().equals(payload.matchId())
                || view.phase() != payload.phase()) return false;
        PositionView a = payload.destination();
        PositionView b = view.requiredPosition();
        return !b.atRequiredPosition() && a.kind() == b.kind() && a.levelId().equals(b.levelId())
            && a.x() == b.x() && a.y() == b.y() && a.z() == b.z() && a.radius() == b.radius();
    }

    public static void reconcile(PlayerGameView view) {
        if (guidance != null && !matches(guidance, view)) clear();
    }
}
