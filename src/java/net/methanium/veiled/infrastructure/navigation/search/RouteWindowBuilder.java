package net.methanium.veiled.infrastructure.navigation.search;

import java.util.ArrayList;
import java.util.HashSet;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.minecraft.world.phys.Vec3;

public final class RouteWindowBuilder {
    public static final int WINDOW_SEGMENTS = 256;
    private static final int OVERLAP_SEGMENTS = 4;
    private final ArrayList<Vec3> points = new ArrayList<>();
    private final ArrayList<TraversalType> types = new ArrayList<>();
    private final HashSet<Vec3> roadBends = new HashSet<>();
    private final long startSegment;
    private final double startDistance;

    public RouteWindowBuilder(Vec3 origin, RouteWindow previous) {
        if (previous == null) {
            startSegment = 0;
            startDistance = 0;
            points.add(origin);
        } else {
            int first = Math.max(0, previous.route().segments().size() - OVERLAP_SEGMENTS);
            startSegment = Math.addExact(previous.startSegment(), first);
            double distance = previous.startDistance();
            var preceding = previous.route().waypoints();
            for (int i = 0; i < first; i++) distance += previous.route().segmentVector(i).length();
            startDistance = distance;
            points.addAll(preceding.subList(first, preceding.size()));
            for (var point : points) if (previous.roadBends().contains(point)) roadBends.add(point);
            types.addAll(previous.route().segments().subList(first, previous.route().segments().size()));
        }
    }

    public boolean full() { return types.size() == WINDOW_SEGMENTS; }
    public Vec3 end() { return points.getLast(); }
    public long retainedUnits() { return points.size() + types.size(); }
    public long startSegment() { return startSegment; }
    public long nextSegment() { return Math.addExact(startSegment, types.size()); }

    public void append(Vec3 point, TraversalType traversal) {
        if (full()) throw new IllegalStateException("Route window is full");
        points.add(point);
        types.add(traversal);
    }

    public void bendRoad() { roadBends.add(end()); }

    public RouteWindow finish(boolean last) {
        return new RouteWindow(new NavigationRoute(points, types), startSegment, startDistance, last, roadBends);
    }
}
