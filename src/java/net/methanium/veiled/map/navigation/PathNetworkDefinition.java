package net.methanium.veiled.map.navigation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record PathNetworkDefinition(List<PathPoint> points,
                                    List<PathLink> links,
                                    List<PathDestinationBinding> destinationBindings) {
    public static final int MAX_POINTS = 2_048;
    public static final int MAX_LINKS = 4_096;
    public static final PathNetworkDefinition EMPTY =
        new PathNetworkDefinition(List.of(), List.of());

    public PathNetworkDefinition(List<PathPoint> points, List<PathLink> links) {
        this(points, links, List.of());
    }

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
        destinationBindings = List.copyOf(destinationBindings);
        var destinations = new HashSet<String>();
        for (var binding : destinationBindings) {
            if (!destinations.add(binding.identity())) {
                throw new IllegalArgumentException("Duplicate destination binding");
            }
        }
        destinationBindings = destinationBindings.stream()
            .sorted(Comparator.comparing(PathDestinationBinding::identity)).toList();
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
        return new PathNetworkDefinition(next, links, destinationBindings);
    }

    public PathNetworkDefinition withMovedPoint(PathPoint moved) {
        if (requirePoint(moved.id()).equals(moved)) return this;

        var updated = points.stream()
            .map(point -> point.id().equals(moved.id()) ? moved : point)
            .toList();
        return new PathNetworkDefinition(updated, links, destinationBindings);
    }

    public PathNetworkDefinition addLink(PathLink link) {
        var next = new ArrayList<>(links);
        next.add(link);
        return new PathNetworkDefinition(points, next, destinationBindings);
    }

    public PathNetworkDefinition withoutPoint(UUID id) {
        requirePoint(id);
        return new PathNetworkDefinition(
            points.stream().filter(p -> !p.id().equals(id)).toList(),
            links.stream().filter(link -> !link.touches(id)).toList(), destinationBindings);
    }

    public PathNetworkDefinition withoutLink(UUID id) {
        if (links.stream().noneMatch(link -> link.id().equals(id))) {
            throw new IllegalArgumentException("Missing link");
        }
        return new PathNetworkDefinition(points,
            links.stream().filter(link -> !link.id().equals(id)).toList(), destinationBindings);
    }

    public PathNetworkDefinition withPreference(UUID linkId, PathLink.Preference preference) {
        if (links.stream().noneMatch(link -> link.id().equals(linkId))) throw new IllegalArgumentException("Missing link");
        return new PathNetworkDefinition(points,
            links.stream().map(link -> link.id().equals(linkId) ? link.withPreference(preference) : link).toList(),
            destinationBindings);
    }

    public PathNetworkDefinition splitLink(UUID linkId, PathPoint inserted, UUID firstLinkId, UUID secondLinkId) {
        var original = links.stream().filter(link -> link.id().equals(linkId)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Missing link"));
        if (firstLinkId.equals(linkId) || secondLinkId.equals(linkId)) {
            throw new IllegalArgumentException("Replacement links must have new IDs");
        }

        var nextPoints = new ArrayList<>(points);
        nextPoints.add(inserted);
        var nextLinks = new ArrayList<>(links);
        nextLinks.remove(original);
        nextLinks.add(new PathLink(firstLinkId, original.fromId(), inserted.id(), original.direction(), original.preference()));
        nextLinks.add(new PathLink(secondLinkId, inserted.id(), original.toId(), original.direction(), original.preference()));
        return new PathNetworkDefinition(nextPoints, nextLinks, destinationBindings);
    }

    public boolean hasAuthoredIntent() {
        return !points.isEmpty() || !destinationBindings.isEmpty();
    }

    public PathNetworkDefinition setBinding(DestinationKey destination, List<UUID> pointIds) {
        return editBinding(null, new PathDestinationBinding(destination, pointIds));
    }

    public PathNetworkDefinition editBinding(PathDestinationBinding previous, PathDestinationBinding replacement) {
        var next = new ArrayList<>(destinationBindings);
        if (previous != null) next.remove(previous);
        if (replacement != null) {
            next.removeIf(binding -> binding.identity().equals(replacement.identity()));
            next.add(replacement);
        }
        return new PathNetworkDefinition(points, links, next);
    }
}
