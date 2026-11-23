package net.methanium.veiled.client.editor.navigation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class PathEditorGeometry {
    static final double AIM_LIFT = .18;
    private static final double SURFACE_CLEARANCE = .02;

    record Segment(Vec3 from, Vec3 to, PathLink.Direction direction) {}

    record Entry(UUID id, Vec3 from, Vec3 to, Segment segment) {
        AABB bounds() { return new AABB(from, to).expandTowards(0, AIM_LIFT, 0); }
    }

    private record Node(AABB bounds, List<Entry> entries, Node left, Node right) {
        static Node build(List<Entry> entries) {
            if (entries.isEmpty()) return null;
            AABB bounds = entries.getFirst().bounds();
            for (int i = 1; i < entries.size(); i++) bounds = bounds.minmax(entries.get(i).bounds());
            if (entries.size() <= 8) return new Node(bounds, List.copyOf(entries), null, null);

            double x = bounds.getXsize(), y = bounds.getYsize(), z = bounds.getZsize();
            Comparator<Entry> order;
            if (x >= y && x >= z) order = Comparator.comparingDouble(entry -> entry.from().x() + entry.to().x());
            else if (y >= z) order = Comparator.comparingDouble(entry -> entry.from().y() + entry.to().y());
            else order = Comparator.comparingDouble(entry -> entry.from().z() + entry.to().z());
            var sorted = entries.stream().sorted(order).toList();
            int middle = sorted.size() / 2;
            return new Node(bounds, List.of(), build(sorted.subList(0, middle)), build(sorted.subList(middle, sorted.size())));
        }

        void query(Vec3 from, Vec3 to, double width, Consumer<Entry> visit) {
            var padded = bounds.inflate(width);
            if (!padded.contains(from) && padded.clip(from, to).isEmpty()) return;
            entries.forEach(visit);
            if (left != null) {
                left.query(from, to, width, visit);
                right.query(from, to, width, visit);
            }
        }
    }

    private final Map<UUID, Vec3> points;
    private final Map<UUID, Segment> links;
    private final Map<UUID, List<Segment>> incident = new HashMap<>();
    private final Node index;

    PathEditorGeometry(PathNetworkDefinition paths) {
        var pointPositions = new HashMap<UUID, Vec3>();
        var linkSegments = new HashMap<UUID, Segment>();
        var entries = new ArrayList<Entry>();
        for (var point : paths.points()) {
            Vec3 handle = onSurface(new Vec3(point.x(), point.y(), point.z()));
            pointPositions.put(point.id(), handle);
            entries.add(new Entry(point.id(), handle, handle, null));
        }
        for (var link : paths.links()) {
            var from = pointPositions.get(link.fromId());
            var to = pointPositions.get(link.toId());
            var segment = new Segment(from, to, link.direction());
            linkSegments.put(link.id(), segment);
            incident.computeIfAbsent(link.fromId(), unused -> new ArrayList<>()).add(segment);
            incident.computeIfAbsent(link.toId(), unused -> new ArrayList<>()).add(segment);
            entries.add(new Entry(link.id(), from, to, segment));
        }
        points = Map.copyOf(pointPositions);
        links = Map.copyOf(linkSegments);
        index = Node.build(entries);
    }

    static Vec3 onSurface(Vec3 feet) { return feet.add(0, SURFACE_CLEARANCE, 0); }

    Map<UUID, Vec3> points() { return points; }
    Map<UUID, Segment> links() { return links; }
    List<Segment> incident(UUID point) { return incident.getOrDefault(point, List.of()); }

    void query(Vec3 from, Vec3 to, double width, Consumer<Entry> visit) {
        if (index != null) index.query(from, to, width, visit);
    }
}
