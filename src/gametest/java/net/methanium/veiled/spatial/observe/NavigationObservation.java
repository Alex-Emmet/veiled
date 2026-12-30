package net.methanium.veiled.spatial.observe;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.client.navigation.NavigationRequestDiagnostics;
import net.methanium.veiled.infrastructure.navigation.path.RoadTail;

/** Everything one scenario run recorded; serialized as {@code report.json} and queried by scenario expectations. */
public final class NavigationObservation {
    public static final class Compile {
        public String format;
        public long encodedBytes;
        public double compileMs;
        public List<String> issues = new ArrayList<>();
        public String failure;
    }

    /** One distinct route the client rendered. Positions are scene-local. */
    public static final class Route {
        public int tick;
        public long generation;
        public String target;
        public List<double[]> waypoints = new ArrayList<>();
        public List<String> segments = new ArrayList<>();
        public double length;
        public List<String> points = new ArrayList<>();
        public String attachment;
        public List<double[]> solidHits = new ArrayList<>();
        public Set<String> doorsCrossed = new LinkedHashSet<>();
        public double[] end;
        public boolean endsAtDestination;
    }

    public static final class Sample {
        public int tick;
        public String status;
        public long generation = -1;
        public double[] position;
        public boolean grounded;
        /** Start of the guidance line's moving leg, null while it is suppressed. */
        public double[] lineStart;
        public Double lineAim;
        public Double hiddenRadius;
        /** Text of a screen that covered the view, such as a server error; the observer dismisses it after recording. */
        public String screen;
        public Map<String, Object> probes = new LinkedHashMap<>();
    }

    public static final class Walk {
        public boolean attempted;
        public boolean arrived;
        public int ticks;
        public double[] end;
        public int reroutes;
        public String stopReason;
    }

    public record Outcome(String name, boolean required, boolean passed, String failure) {}

    public String scenario;
    public String description;
    public String policy;
    public String manifestPolicy;
    public String walkingMode;
    public double gateRadius;
    public double corridorAboveFeet;
    public boolean warmAssets;
    public int[] origin;
    public double[] start;
    public String destination;
    public String destinationKind;
    public double[] destinationPosition;
    public Map<String, double[]> authoredPoints = new LinkedHashMap<>();
    public Compile compile = new Compile();
    public Integer firstRouteTicks;
    public Double firstRouteMs;
    public Integer firstMinimumTicks;
    public Double firstMinimumMs;
    public Route firstRoute;
    public Route route;
    public List<Route> routes = new ArrayList<>();
    /** Every distinct corner-to-corner display route built for {@link #routes}. */
    public List<Route> displayRoutes = new ArrayList<>();
    public List<Sample> timeline = new ArrayList<>();
    public List<String> traces = new ArrayList<>();
    public LinkedHashSet<NavigationRequestDiagnostics> diagnostics = new LinkedHashSet<>();
    public Map<String, Long> counters = new LinkedHashMap<>();
    public Map<String, double[]> stages = new LinkedHashMap<>();
    public Walk walk = new Walk();
    public List<String> screenshots = new ArrayList<>();
    public int frames;
    public List<Outcome> expectations = new ArrayList<>();
    public List<String> failures = new ArrayList<>();

    public boolean routeFound() { return route != null && !route.waypoints.isEmpty(); }

    public boolean endsAtDestination() { return routeFound() && route.endsAtDestination; }

    public double length() { return routeFound() ? route.length : Double.POSITIVE_INFINITY; }

    public boolean uses(String point) { return routeFound() && route.points.contains(point); }

    /** True when any rendered route, including ones replaced while moving, passed this authored point. */
    public boolean everUsed(String point) { return routes.stream().anyMatch(value -> value.points.contains(point)); }

    /** True when the settled route passes within {@code radius} of this scene-local position. */
    public boolean passesNear(double x, double y, double z, double radius) {
        if (!routeFound()) return false;
        var points = route.waypoints.stream().map(point -> new net.minecraft.world.phys.Vec3(point[0], point[1], point[2])).toList();
        return NavigationObserver.distanceToPolyline(points, new net.minecraft.world.phys.Vec3(x, y, z)) <= radius;
    }

    public boolean crosses(String door) { return routeFound() && route.doorsCrossed.contains(door); }

    public boolean clearOfSolids() { return routeFound() && routes.stream().allMatch(value -> value.solidHits.isEmpty()); }

    /** Display legs may end in the original path's points, but never cut through a block the body cannot enter. */
    public boolean displayClearOfSolids() {
        return !displayRoutes.isEmpty() && displayRoutes.stream().allMatch(value -> value.solidHits.isEmpty());
    }

    public boolean arrived() { return walk.arrived; }

    public long counter(String name) { return counters.getOrDefault(name, 0L); }

    public boolean traced(String fragment) { return traces.stream().anyMatch(line -> line.contains(fragment)); }

    public boolean noPhysicalFallback() {
        return !diagnostics.isEmpty() && diagnostics.stream().allMatch(value -> value.physicalFallback() == null)
            && counter("NAVIGATION_PHYSICAL_FALLBACKS") == 0;
    }

    public boolean reusedTail() { return diagnostics.stream().anyMatch(value -> value.tail() == RoadTail.Use.REUSED); }

    public boolean noLegalJoin() {
        return firstRoute == null && endedWithoutLegalJoin();
    }

    boolean endedWithoutLegalJoin() {
        return !timeline.isEmpty() && "NO_LEGAL_JOIN".equals(timeline.getLast().status);
    }

    public String attachment() { return routeFound() ? route.attachment : null; }

    public int firstRouteTicksOr(int fallback) { return firstRouteTicks == null ? fallback : firstRouteTicks; }
}
