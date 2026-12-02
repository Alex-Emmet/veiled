package net.methanium.veiled.client.editor.navigation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Piece;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.persistence.PathSourceRepository.Destination;
import net.methanium.veiled.map.spatial.SpatialDestinations;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class PathEditorGeometry {
    static final double AIM_LIFT = .18;
    private static final double SURFACE_CLEARANCE = .02;

    enum DestinationStatus { UNKNOWN, AUTOMATIC, EXPLICIT, BROKEN }

    record PieceKey(UUID linkId, DestinationKey destination, UUID fromId, long index) {}
    record SegmentKey(PieceKey piece, int index) {}
    record Segment(Vec3 from, Vec3 to, boolean arrow, SegmentKey key, boolean terminalEnd) {
        Segment(Vec3 from, Vec3 to, boolean arrow, SegmentKey key) { this(from, to, arrow, key, false); }

        boolean compiled() { return key != null; }
    }

    record Entry(UUID id, Vec3 from, Vec3 to, Segment segment, PathEditorHit hit, AABB bounds) {
        Entry(UUID id, Vec3 from, Vec3 to, Segment segment) {
            this(id, from, to, segment, segment == null ? new PathEditorHit.Point(id) : new PathEditorHit.Link(id));
        }

        Entry(UUID id, Vec3 from, Vec3 to, Segment segment, PathEditorHit hit) {
            this(id, from, to, segment, hit, new AABB(from, to).inflate(.24).expandTowards(0, AIM_LIFT, 0));
        }
    }

    record Node(AABB bounds, List<Entry> entries, Node left, Node right) {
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
            if (!intersects(bounds, from, to, width)) return;
            for (var entry : entries) {
                if (intersects(entry.bounds(), from, to, width)) visit.accept(entry);
            }
            if (left != null) {
                left.query(from, to, width, visit);
                right.query(from, to, width, visit);
            }
        }

        void visible(Predicate<AABB> visible, Consumer<Entry> visit) {
            if (!visible.test(bounds)) return;
            for (var entry : entries) {
                if (visible.test(entry.bounds())) visit.accept(entry);
            }
            if (left != null) {
                left.visible(visible, visit);
                right.visible(visible, visit);
            }
        }

        private static boolean intersects(AABB bounds, Vec3 from, Vec3 to, double width) {
            var padded = bounds.inflate(width);
            return padded.contains(from) || padded.clip(from, to).isPresent();
        }
    }

    private final Map<UUID, Vec3> points;
    private final Map<UUID, PathLink> links;
    private final Map<UUID, Set<UUID>> incident;
    private final Node index;
    private final Node destinationIndex;
    private final Map<UUID, Vec3> destinations;
    private final Map<DestinationKey, List<Destination>> byKey;
    private final Set<PathEditorHit.Approach> approved;
    private final Map<UUID, DestinationStatus> destinationStatus;

    PathEditorGeometry(PathNetworkDefinition paths) {
        var pointPositions = new HashMap<UUID, Vec3>();
        var sourceLinks = new HashMap<UUID, PathLink>();
        var incidentLinks = new HashMap<UUID, Set<UUID>>();
        var entries = new ArrayList<Entry>();
        for (var point : paths.points()) {
            Vec3 handle = onSurface(new Vec3(point.x(), point.y(), point.z()));
            pointPositions.put(point.id(), handle);
            entries.add(new Entry(point.id(), handle, handle, null));
        }
        for (var link : paths.links()) {
            var from = pointPositions.get(link.fromId());
            var to = pointPositions.get(link.toId());
            var chord = new Segment(from, to, link.direction() == PathLink.Direction.FORWARD, null);
            sourceLinks.put(link.id(), link);
            incidentLinks.computeIfAbsent(link.fromId(), unused -> new HashSet<>()).add(link.id());
            incidentLinks.computeIfAbsent(link.toId(), unused -> new HashSet<>()).add(link.id());
            entries.add(new Entry(link.id(), from, to, chord));
        }
        points = Map.copyOf(pointPositions);
        links = Map.copyOf(sourceLinks);
        incidentLinks.replaceAll((unused, ids) -> Set.copyOf(ids));
        incident = Map.copyOf(incidentLinks);
        index = Node.build(entries);
        destinationIndex = null;
        destinations = Map.of();
        byKey = Map.of();
        approved = Set.of();
        destinationStatus = Map.of();
    }

    private PathEditorGeometry(PathEditorGeometry base, PathNetworkDefinition paths, List<Destination> objects, boolean windowed) {
        points = base.points;
        links = base.links;
        incident = base.incident;
        index = base.index;
        var entries = new ArrayList<Entry>();
        var positions = new HashMap<UUID, Vec3>();
        var regions = new HashMap<DestinationKey, List<Destination>>();
        var approaches = new HashSet<PathEditorHit.Approach>();
        var statuses = new HashMap<UUID, DestinationStatus>();
        for (var object : objects) {
            var region = object.target();
            var position = onSurface(new Vec3(region.x(), region.y(), region.z())).add(0, AIM_LIFT, 0);
            positions.put(object.id(), position);
            regions.computeIfAbsent(DestinationKey.of(region), unused -> new ArrayList<>()).add(object);
            var authored = new PositionRegion(region.target(), object.id());
            regions.put(DestinationKey.authored(authored), List.of(object));
            entries.add(new Entry(object.id(), position, position, null, new PathEditorHit.Destination(object.id())));
        }
        for (var binding : paths.destinationBindings()) {
            var object = binding.objectId() == null ? null : SpatialDestinations.resolve(binding, objects);
            if (object == null) continue;

            var status = !points.keySet().containsAll(binding.pointIds()) || !windowed && binding.pointIds().isEmpty()
                ? DestinationStatus.BROKEN : DestinationStatus.EXPLICIT;
            statuses.put(object.id(), status);
            var to = positions.get(object.id());
            for (var point : binding.pointIds()) {
                var from = points.get(point);
                if (from == null) continue;

                var chord = new Segment(from, to, true, null);
                var approach = new PathEditorHit.Approach(object.id(), point);
                approaches.add(approach);
                entries.add(new Entry(object.id(), from, to, chord, approach));
            }
        }

        destinations = Map.copyOf(positions);
        byKey = Map.copyOf(regions);
        approved = Set.copyOf(approaches);
        destinationStatus = Map.copyOf(statuses);
        destinationIndex = Node.build(entries);
    }

    PathEditorGeometry withDestinations(PathNetworkDefinition paths, List<Destination> objects, boolean windowed) {
        return new PathEditorGeometry(this, paths, objects, windowed);
    }

    Node compiledPage(List<Piece> pieces, boolean windowed) {
        var entries = new ArrayList<Entry>();
        for (var piece : pieces) {
            PathEditorHit hit;
            Vec3 endpoint = null;
            if (piece.destination() == null) {
                var link = links.get(piece.linkId());
                if (link == null && !windowed) throw new IllegalArgumentException("Unknown preview link");
                if (link != null) {
                    boolean forward = piece.fromId().equals(link.fromId());
                    if (!forward && (link.direction() != PathLink.Direction.BOTH || !piece.fromId().equals(link.toId())))
                        throw new IllegalArgumentException("Unknown preview direction");
                    endpoint = points.get(forward ? link.toId() : link.fromId());
                }
                hit = new PathEditorHit.Link(piece.linkId());
            } else {
                var objects = byKey.get(piece.destination());
                if (objects == null) throw new IllegalArgumentException("Unknown preview destination");
                if (objects.size() != 1) continue;

                var object = objects.getFirst();
                if (piece.destinationId() != null && !piece.destinationId().equals(object.id()))
                    throw new IllegalArgumentException("Preview destination identity disagrees with its key");
                var last = piece.vertices().getLast();
                if (piece.index() == piece.total() - 1 && !object.target().target().contains(last.x, last.y, last.z))
                    throw new IllegalArgumentException("Preview approach ends outside the destination");
                var approach = new PathEditorHit.Approach(object.id(), piece.fromId());
                hit = approved.contains(approach) ? approach : new PathEditorHit.Approach(object.id(), piece.fromId(), false);
            }
            var start = points.get(piece.fromId());
            if (!windowed && start == null) throw new IllegalArgumentException("Unknown preview point");

            var vertices = piece.vertices();
            var previous = onSurface(vertices.getFirst());
            if (piece.index() == 0 && start != null && !previous.equals(start)
                    || endpoint != null && piece.index() == piece.total() - 1
                        && !onSurface(vertices.getLast()).equals(endpoint))
                throw new IllegalArgumentException("Preview endpoints do not match the authored link");

            var key = new PieceKey(piece.linkId(), piece.destination(), piece.fromId(), piece.index());
            UUID id = hit instanceof PathEditorHit.Link link ? link.id() : ((PathEditorHit.Approach) hit).destinationId();
            for (int i = 1; i < vertices.size(); i++) {
                var next = onSurface(vertices.get(i));
                boolean terminalEnd = piece.destination() != null && piece.index() == piece.total() - 1 && i == vertices.size() - 1;
                if (!next.equals(previous) || terminalEnd) {
                    boolean arrow = piece.index() == piece.total() / 2 && i == 1 && !next.equals(previous);
                    var segment = new Segment(previous, next, arrow, new SegmentKey(key, i), terminalEnd);
                    entries.add(new Entry(id, previous, next, segment, hit));
                }
                previous = next;
            }
        }
        return Node.build(entries);
    }

    static Vec3 onSurface(Vec3 feet) { return feet.add(0, SURFACE_CLEARANCE, 0); }

    Map<UUID, Vec3> points() { return points; }
    Map<UUID, Vec3> destinations() { return destinations; }
    boolean approved(PathEditorHit.Approach approach) {
        return approved.contains(new PathEditorHit.Approach(approach.destinationId(), approach.pointId()));
    }

    DestinationStatus destinationStatus(UUID id, DestinationStatus fallback) {
        if (fallback == DestinationStatus.BROKEN) return fallback;
        return destinationStatus.getOrDefault(id, fallback);
    }
    Map<UUID, PathLink> links() { return links; }
    Set<UUID> incident(UUID point) { return incident.getOrDefault(point, Set.of()); }

    void visible(Predicate<AABB> visible, Consumer<Entry> visit) {
        if (index != null) index.visible(visible, visit);
        if (destinationIndex != null) destinationIndex.visible(visible, visit);
    }

    void query(Vec3 from, Vec3 to, double width, Consumer<Entry> visit) {
        if (index != null) index.query(from, to, width, visit);
        if (destinationIndex != null) destinationIndex.query(from, to, width, visit);
    }
}
