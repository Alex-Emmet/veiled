package net.methanium.veiled.infrastructure.navigation.path;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.minecraft.world.phys.Vec3;

public final class PathCatalogue {
    public record Connection(UUID linkId, UUID fromId, UUID toId, double cost, int pieceCount, int chunkCount,
            String portalDigest) {
        public Connection(UUID linkId, UUID fromId, UUID toId, double cost, int pieceCount, int chunkCount) {
            this(linkId, fromId, toId, cost, pieceCount, chunkCount, PathPortalDigest.EMPTY);
        }

        public Connection {
            if (linkId == null || fromId == null || toId == null)
                throw new IllegalArgumentException("Missing directed connection identity");
            validateExtent(cost, pieceCount, chunkCount, portalDigest);
            if (fromId.equals(toId) || cost <= 0 || pieceCount == 0)
                throw new IllegalArgumentException("Invalid directed connection");
        }
    }

    public record Terminal(UUID pointId, DestinationKey destination, PositionRegion target, Vec3 endpoint,
            double cost, int pieceCount, int chunkCount, String portalDigest) {
        public Terminal(UUID pointId, DestinationKey destination, PositionRegion target, Vec3 endpoint,
                double cost, int pieceCount, int chunkCount) {
            this(pointId, destination, target, endpoint, cost, pieceCount, chunkCount, PathPortalDigest.EMPTY);
        }

        public Terminal {
            Objects.requireNonNull(pointId);
            Objects.requireNonNull(destination);
            Objects.requireNonNull(target);
            Objects.requireNonNull(endpoint);
            validateExtent(cost, pieceCount, chunkCount, portalDigest);
            if (!destination.equals(DestinationKey.of(target))
                    || !target.target().contains(endpoint.x, endpoint.y, endpoint.z))
                throw new IllegalArgumentException("Invalid terminal destination");
        }
    }

    private record DirectedPair(UUID from, UUID to) {}
    private record ApproachKey(UUID point, DestinationKey destination) {}

    private final List<CompiledPathNetwork.Point> points;
    private final List<Connection> connections;
    private final List<Terminal> terminals;
    private final Map<UUID, CompiledPathNetwork.Point> pointIndex = new HashMap<>();
    private final Map<UUID, List<Integer>> outgoing = new HashMap<>();
    private final Set<DestinationKey> destinations = new HashSet<>();
    private final Map<ApproachKey, Integer> terminalIndex = new HashMap<>();
    private final Map<NavigationPageId, List<CompiledPathNetwork.Point>> spatial = new HashMap<>();

    public PathCatalogue(List<CompiledPathNetwork.Point> points, List<Connection> connections, List<Terminal> terminals) {
        this.points = List.copyOf(points);
        this.connections = List.copyOf(connections);
        this.terminals = List.copyOf(terminals);
        for (var point : this.points) {
            if (pointIndex.putIfAbsent(point.id(), point) != null)
                throw new IllegalArgumentException("Duplicate compiled path point");
            spatial.computeIfAbsent(point.binding().page(), ignored -> new ArrayList<>()).add(point);
        }
        var pairs = new HashSet<DirectedPair>();
        for (int i = 0; i < this.connections.size(); i++) {
            var connection = this.connections.get(i);
            var from = point(connection.fromId()).position();
            var to = point(connection.toId()).position();
            if (connection.cost() + 1e-9 < from.distanceTo(to) || from.equals(to)
                    || !pairs.add(new DirectedPair(connection.fromId(), connection.toId())))
                throw new IllegalArgumentException("Invalid directed connection metadata");
            outgoing.computeIfAbsent(connection.fromId(), ignored -> new ArrayList<>()).add(i);
        }
        for (int i = 0; i < this.terminals.size(); i++) {
            var terminal = this.terminals.get(i);
            var start = point(terminal.pointId()).position();
            if (terminal.pieceCount() == 0 && !start.equals(terminal.endpoint())
                    || terminal.cost() + 1e-9 < start.distanceTo(terminal.endpoint())
                    || terminalIndex.putIfAbsent(new ApproachKey(terminal.pointId(), terminal.destination()), i) != null)
                throw new IllegalArgumentException("Invalid terminal metadata");
            destinations.add(terminal.destination());
        }
        outgoing.replaceAll((ignored, entries) -> List.copyOf(entries));
        spatial.replaceAll((ignored, entries) -> List.copyOf(entries));
    }

    private static void validateExtent(double cost, int pieces, int chunks, String portalDigest) {
        if (!Double.isFinite(cost) || cost < 0 || pieces < 0 || chunks < 0 || chunks > pieces
                || (pieces == 0) != (chunks == 0) || (pieces == 0) != (cost == 0)
                || portalDigest == null || !portalDigest.matches("[0-9a-f]{64}")
                || pieces == 0 && !PathPortalDigest.EMPTY.equals(portalDigest))
            throw new IllegalArgumentException("Invalid path passage extent");
    }

    public List<CompiledPathNetwork.Point> points() { return points; }
    public List<Connection> connections() { return connections; }
    public List<Terminal> terminals() { return terminals; }

    public CompiledPathNetwork.Point point(UUID id) {
        var point = pointIndex.get(id);
        if (point == null) throw new IllegalArgumentException("Missing compiled path point");
        return point;
    }

    List<Integer> outgoing(UUID id) { return outgoing.getOrDefault(id, List.of()); }
    boolean hasDestination(DestinationKey key) { return destinations.contains(key); }
    Integer terminal(UUID point, DestinationKey destination) { return terminalIndex.get(new ApproachKey(point, destination)); }

    List<CompiledPathNetwork.Point> exact(Vec3 position) {
        var bucket = spatial.getOrDefault(NavigationPageId.containing(position), List.of());
        return bucket.stream().filter(point -> point.position().equals(position)).toList();
    }

    Iterator<CompiledPathNetwork.Point> nearby(Vec3 position, double horizontal, double vertical) {
        var min = NavigationPageId.containing(position.add(-horizontal, -vertical, -horizontal));
        var max = NavigationPageId.containing(position.add(horizontal, vertical, horizontal));
        var buckets = new ArrayList<List<CompiledPathNetwork.Point>>();
        for (int x = min.x(); x <= max.x(); x++) {
            for (int z = min.z(); z <= max.z(); z++) {
                for (int y = min.y(); y <= max.y(); y++) {
                    var bucket = spatial.get(NavigationPageId.at(x, y, z));
                    if (bucket != null) buckets.add(bucket);
                }
            }
        }
        return buckets.stream().flatMap(List::stream).iterator();
    }

    public long retainedUnits() {
        return 2L + 3L * points.size() + 2L * connections.size() + 2L * terminals.size()
            + spatial.size() + destinations.size() + outgoing.size() + terminalIndex.size();
    }
}
