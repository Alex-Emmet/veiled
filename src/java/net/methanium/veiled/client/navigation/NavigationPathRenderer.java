package net.methanium.veiled.client.navigation;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.display.DisplayRoute;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationRoutePayload;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.participant.PositionView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

public final class NavigationPathRenderer {
    private static NavigationRoutePayload guidance;
    private static GuidanceRoute spatialGuidance;
    private static RouteSupportSnapshot support;
    private static ClientLevel acceptedLevel;
    private static long geometryRevision;
    private static int routeSegment;
    private static double routeFraction;
    private static int blockedSegment = -1;
    private static Connector connector;
    private static DisplayRoute display;
    private static Display shown;
    private static final AtomicReference<FirstDraw> firstDraw = new AtomicReference<>();

    record Accepted(NavigationSurfaceCache.GeometryKey key, RouteSupportSnapshot support, long startSegment,
                    double base, int segment, double fraction, Connector connector, int blockedSegment, boolean arrived) {}
    record Connector(Vec3 from, List<Vec3> passage, double fraction) {}
    /** The corner-to-corner route with the player's distance along it and the distance at which it is blocked. */
    record Display(DisplayRoute route, double progress, double blocked) {}
    private record FirstDraw(long context, long generation, long started, long acceptedAt, PerformanceStage stage) {}

    private NavigationPathRenderer() {}

    public static void update(NavigationRoutePayload payload) {
        if (ClientSpatialState.sequence() > 0) return;
        guidance = payload.route().waypoints().isEmpty() ? null : payload;
        spatialGuidance = null;
        accepted();
        support = guidance == null ? null : RouteSupportSnapshot.capture(acceptedLevel, guidance.route(), null, 0);
    }

    public static void update(GuidanceRoute route) {
        var previous = spatialGuidance;
        var previousLevel = acceptedLevel;
        var previousSupport = support;
        // Until the new corners are ready, keep showing the old ones where the player last was.
        shown = previous != null && !route.authoredProgress() && previousLevel == Minecraft.getInstance().level
            && previous.contextSequence() == route.contextSequence() && previous.target().equals(route.target()) ? display() : null;
        display = null;
        guidance = null;
        spatialGuidance = route.route().waypoints().isEmpty() ? null : route;
        accepted();
        boolean sameRoute = previous != null && previousLevel == acceptedLevel && previous.generation() == route.generation()
            && previous.contextSequence() == route.contextSequence() && previous.target().equals(route.target());
        support = spatialGuidance == null ? null : RouteSupportSnapshot.capture(acceptedLevel, route.route(),
            sameRoute ? previousSupport : null, sameRoute ? route.startSegment() - previous.startSegment() : 0);
    }

    private static void accepted() {
        geometryRevision++;
        acceptedLevel = Minecraft.getInstance().level;
        routeSegment = 0;
        routeFraction = 0;
        connector = null;
        blockedSegment = -1;
    }

    public static void progress(int segmentIndex) { progress(segmentIndex, 0); }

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

    static void display(DisplayRoute next) { display = next; }

    static Display display() {
        if (display != null) shown = new Display(display, display.distance(routeSegment, routeFraction),
            blockedSegment < 0 ? Double.POSITIVE_INFINITY : display.distance(blockedSegment, 0));
        return shown;
    }

    static void connector(Connector next) { connector = next; }

    static void clipAt(int segment) { blockedSegment = segment; }

    static void trackFirstDraw(long context, long generation, long started, long acceptedAt, PerformanceStage stage) {
        firstDraw.set(new FirstDraw(context, generation, started, acceptedAt, stage));
    }

    static void routeDrawn(NavigationSurfaceCache.GeometryKey key) {
        var pending = firstDraw.get();
        if (pending != null && pending.context() == key.context() && pending.generation() == key.acceptedRoute()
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
        support = null;
        acceptedLevel = null;
        connector = null;
        display = null;
        shown = null;
        NavigationSurfaceRenderer.invalidateGeometry();
    }

    static Accepted route(ClientLevel level, String dimension, Vec3 body) {
        if (acceptedLevel != level) return null;
        var route = spatialGuidance;
        long connection = ClientSpatialState.connectionEpoch();
        long context = ClientSpatialState.sequence();
        if (route != null) {
            if (!dimension.equals(route.dimension()) || !ClientSpatialState.matches(route.target().contextId(), route.contextSequence())
                    || !route.target().equals(ClientSpatialState.target())) return null;
            return new Accepted(new NavigationSurfaceCache.GeometryKey(connection, context, route.generation(), geometryRevision,
                RouteSurface.HALF_WIDTH), support, route.startSegment(), route.startDistance(), routeSegment, routeFraction, connector,
                blockedSegment, !route.authoredProgress() && route.target().destination().contains(body.x, body.y, body.z));
        }
        var legacy = guidance;
        if (context != 0 || legacy == null || !dimension.equals(legacy.destination().levelId())
                || !matches(legacy, ClientGameState.view())) return null;
        var destination = legacy.destination();
        double dx = body.x - destination.x();
        double dz = body.z - destination.z();
        boolean arrived = dx * dx + dz * dz <= destination.radius() * destination.radius()
            && Math.abs(body.y - destination.y()) <= PositionRegion.DEFAULT_VERTICAL_TOLERANCE;
        return new Accepted(new NavigationSurfaceCache.GeometryKey(connection, context, geometryRevision, geometryRevision,
            RouteSurface.HALF_WIDTH), support, 0, 0, routeSegment, routeFraction, null, -1, arrived);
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
