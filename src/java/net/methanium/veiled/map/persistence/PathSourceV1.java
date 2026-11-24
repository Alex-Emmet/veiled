package net.methanium.veiled.map.persistence;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;

public record PathSourceV1(List<Point> points, List<Link> links) {
    private static final int MAX_POINTS = 2_048;
    private static final int MAX_LINKS = 4_096;

    public PathSourceV1 {
        if (points.size() > MAX_POINTS || links.size() > MAX_LINKS) throw new IllegalArgumentException("Path network exceeds schema limits");
        points = points.stream().sorted(Comparator.comparing(Point::id)).toList();
        links = links.stream().sorted(Comparator.comparing(Link::id)).toList();
    }

    public record Point(UUID id, double x, double y, double z) {
        public Point {
            Objects.requireNonNull(id);
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z))
                throw new IllegalArgumentException("Non-finite path point");
            x = x == 0.0 ? 0.0 : x;
            y = y == 0.0 ? 0.0 : y;
            z = z == 0.0 ? 0.0 : z;
        }
    }

    public enum Direction { FORWARD, BOTH }

    public record Link(UUID id, UUID fromId, UUID toId, Direction direction) {
        public Link {
            Objects.requireNonNull(id);
            Objects.requireNonNull(fromId);
            Objects.requireNonNull(toId);
            Objects.requireNonNull(direction);
            if (direction == Direction.BOTH && fromId.compareTo(toId) > 0) {
                UUID original = fromId;
                fromId = toId;
                toId = original;
            }
        }
    }

    public PathNetworkDefinition runtimeProjection() {
        return new PathNetworkDefinition(points.stream().map(point -> new PathPoint(point.id(), point.x(), point.y(), point.z())).toList(),
            links.stream().map(link -> new PathLink(link.id(), link.fromId(), link.toId(),
                PathLink.Direction.valueOf(link.direction().name()))).toList(), List.of());
    }
}
