package net.methanium.veiled.infrastructure.navigation.path;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.minecraft.world.phys.Vec3;

public record CompiledPathNetwork(List<Point> points, List<Connection> connections, List<Terminal> terminals) {
    public static final CompiledPathNetwork EMPTY = new CompiledPathNetwork(List.of(), List.of(), List.of());

    public CompiledPathNetwork {
        points = List.copyOf(points);
        connections = List.copyOf(connections);
        terminals = List.copyOf(terminals);

        var byId = new HashMap<UUID, Point>();
        for (var point : points) {
            if (byId.put(point.id(), point) != null) throw new IllegalArgumentException("Duplicate compiled point");
        }
        var directed = new HashSet<List<UUID>>();
        for (var route : connections) {
            var from = byId.get(route.fromId());
            var to = byId.get(route.toId());
            if (!directed.add(List.of(route.fromId(), route.toId())) || from == null || to == null
                    || !from.position().equals(route.pieces().getFirst().from())
                    || !to.position().equals(route.pieces().getLast().to())) {
                throw new IllegalArgumentException("Invalid compiled connection endpoints");
            }
        }
        var approaches = new HashSet<TerminalKey>();
        for (var terminal : terminals) {
            var point = byId.get(terminal.pointId());
            if (!approaches.add(new TerminalKey(terminal.pointId(), terminal.destination())) || point == null
                    || !point.position().equals(terminal.boundEndpoint())) {
                throw new IllegalArgumentException("Invalid compiled destination approach");
            }
        }
    }

    private record TerminalKey(UUID pointId, DestinationKey target) {}

    public record Point(UUID id, Vec3 position, NavigationNodeRef binding) {
        public Point {
            Objects.requireNonNull(id);
            Objects.requireNonNull(binding);
            if (!CompiledPathPiece.validPosition(position) || !binding.page().equals(NavigationPageId.containing(position))) {
                throw new IllegalArgumentException("Invalid compiled point");
            }
        }
    }

    public record Connection(UUID linkId, UUID fromId, UUID toId, List<CompiledPathPiece> pieces) {
        public Connection {
            pieces = List.copyOf(pieces);
            if (linkId == null || fromId == null || toId == null || fromId.equals(toId)
                    || pieces.isEmpty() || pieces.stream().anyMatch(piece -> piece.traversal() != TraversalType.WALK)) {
                throw new IllegalArgumentException("Invalid compiled walking connection");
            }
            end(pieces.getFirst().from(), pieces);
        }

        public double cost() {
            return pieces.stream().mapToDouble(CompiledPathPiece::cost).sum();
        }
    }

    public record Terminal(UUID pointId, DestinationKey destination, PositionRegion target, Vec3 boundEndpoint,
            List<CompiledPathPiece> pieces) {
        public Terminal {
            Objects.requireNonNull(pointId);
            pieces = List.copyOf(pieces);
            if (!CompiledPathPiece.validPosition(boundEndpoint) || !DestinationKey.of(target).equals(destination)) {
                throw new IllegalArgumentException("Invalid compiled destination geometry");
            }
            var last = end(boundEndpoint, pieces);
            if (!target.target().contains(last.x, last.y, last.z)) {
                throw new IllegalArgumentException("Compiled approach ends outside its destination");
            }
        }

        public double cost() {
            return pieces.stream().mapToDouble(CompiledPathPiece::cost).sum();
        }
    }

    private static Vec3 end(Vec3 from, List<CompiledPathPiece> pieces) {
        for (var piece : pieces) {
            if (!from.equals(piece.from())) throw new IllegalArgumentException("Discontinuous compiled path");
            from = piece.to();
        }
        return from;
    }
}
