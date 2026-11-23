package net.methanium.veiled.map.navigation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record PathNetworkDefinition(List<PathPoint> points,
                                    List<PathLink> links) {
    public static final int MAX_POINTS = 2_048;
    public static final int MAX_LINKS = 4_096;
    public static final PathNetworkDefinition EMPTY =
        new PathNetworkDefinition(List.of(), List.of());

    public PathNetworkDefinition {
        points = List.copyOf(Objects.requireNonNull(points));
        links = List.copyOf(Objects.requireNonNull(links));
        if (points.size() > MAX_POINTS || links.size() > MAX_LINKS) {
            throw new IllegalArgumentException("Path network exceeds limits");
        }
        var pointsById = new HashMap<UUID, PathPoint>();
        for (var point : points) {
            if (pointsById.putIfAbsent(point.id(), point) != null) {
                throw new IllegalArgumentException("Duplicate point ID");
            }
        }
        var linkIds = new HashSet<UUID>();
        var endpointPairs = new HashSet<EndpointPair>();
        for (var link : links) {
            if (!linkIds.add(link.id())) {
                throw new IllegalArgumentException("Duplicate link ID");
            }
            var from = pointsById.get(link.fromId());
            var to = pointsById.get(link.toId());
            if (from == null || to == null) {
                throw new IllegalArgumentException("Missing link endpoint");
            }
            if (from.x() == to.x() && from.y() == to.y() && from.z() == to.z()) {
                throw new IllegalArgumentException("Zero-length path link");
            }
            if (!endpointPairs.add(EndpointPair.of(
                    link.fromId(), link.toId()))) {
                throw new IllegalArgumentException("Duplicate connection");
            }
        }
        points = points.stream()
            .sorted(Comparator.comparing(PathPoint::id)).toList();
        links = links.stream()
            .sorted(Comparator.comparing(PathLink::id)).toList();
    }

    private record EndpointPair(UUID first, UUID second) {
        static EndpointPair of(UUID a, UUID b) {
            return a.compareTo(b) < 0
                ? new EndpointPair(a, b) : new EndpointPair(b, a);
        }
    }

    public PathPoint requirePoint(UUID id) {
        return points.stream().filter(p -> p.id().equals(id)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Missing point"));
    }

    public PathNetworkDefinition addPoint(PathPoint point) {
        var next = new ArrayList<>(points);
        next.add(point);
        return new PathNetworkDefinition(next, links);
    }

    public PathNetworkDefinition addLink(PathLink link) {
        var next = new ArrayList<>(links);
        next.add(link);
        return new PathNetworkDefinition(points, next);
    }

    public PathNetworkDefinition withoutPoint(UUID id) {
        requirePoint(id);
        return new PathNetworkDefinition(
            points.stream().filter(p -> !p.id().equals(id)).toList(),
            links.stream().filter(link -> !link.touches(id)).toList());
    }

    public PathNetworkDefinition withoutLink(UUID id) {
        if (links.stream().noneMatch(link -> link.id().equals(id))) {
            throw new IllegalArgumentException("Missing link");
        }
        return new PathNetworkDefinition(points,
            links.stream().filter(link -> !link.id().equals(id)).toList());
    }
}
