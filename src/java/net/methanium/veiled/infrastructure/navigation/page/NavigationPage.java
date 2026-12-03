package net.methanium.veiled.infrastructure.navigation.page;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import net.methanium.veiled.infrastructure.navigation.geometry.LinearMotion;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public record NavigationPage(NavigationPageId id, List<Node> nodes) {
    static final int MAX_NODES = 4096;
    static final int MAX_EDGES = 65_536;
    static final int MAX_INCOMING = 262_144;
    static final int MAX_OUTGOING_PER_NODE = 256;

    public record Node(NavigationNode geometry, List<Arc> outgoing, List<NavigationNodeRef> incoming) {
        public Node {
            Objects.requireNonNull(geometry);
            outgoing = List.copyOf(outgoing);
            incoming = List.copyOf(incoming);
            if (outgoing.size() > MAX_OUTGOING_PER_NODE || incoming.size() > MAX_INCOMING
                    || new HashSet<>(incoming).size() != incoming.size())
                throw new IllegalArgumentException("Invalid navigation node relationships");
        }
    }

    public record Arc(NavigationNodeRef target, TraversalType traversal, double cost,
            List<Vec3> passage, List<BlockPos> portals, LinearMotion motion) {
        public Arc(NavigationNodeRef target, TraversalType traversal, double cost,
                List<Vec3> passage, List<BlockPos> portals) {
            this(target, traversal, cost, passage, portals, null);
        }

        public Arc {
            Objects.requireNonNull(target);
            Objects.requireNonNull(traversal);
            passage = List.copyOf(passage);
            portals = portals.stream().map(BlockPos::immutable).toList();
            if (!(Double.isFinite(cost) && cost > 0) || passage.isEmpty() || passage.size() > 4
                    || portals.size() > 16 || passage.stream().anyMatch(point -> !validPoint(point))
                    || motion != null && (traversal == TraversalType.JUMP || !motion.matches(passage)))
                throw new IllegalArgumentException("Invalid paged navigation passage");
        }

        public void validateEndpoints(NavigationNode start, NavigationNode end) {
            if (!passage.getLast().equals(end.position()) || cost + 1e-9 < start.position().distanceTo(end.position())
                    || traversal == TraversalType.WALK && (start.kind() != NavigationNodeKind.GROUND || end.kind() != NavigationNodeKind.GROUND)
                    || traversal == TraversalType.CLIMB && (start.kind() != NavigationNodeKind.LADDER && end.kind() != NavigationNodeKind.LADDER))
                throw new IllegalArgumentException("Invalid paged navigation edge");
        }
    }

    public NavigationPage {
        Objects.requireNonNull(id);
        nodes = List.copyOf(nodes);
        if (nodes.isEmpty() || nodes.size() > MAX_NODES) throw new IllegalArgumentException("Invalid navigation page node count");
        int edges = 0, predecessors = 0;
        for (int index = 0; index < nodes.size(); index++) {
            var node = nodes.get(index);
            var geometry = node.geometry();
            if (geometry.id() != index || !validPoint(geometry.position()) || !id.equals(NavigationPageId.containing(geometry.position())))
                throw new IllegalArgumentException("Navigation node is outside its page");
            edges = Math.addExact(edges, node.outgoing().size());
            predecessors = Math.addExact(predecessors, node.incoming().size());
            if (edges > MAX_EDGES || predecessors > MAX_INCOMING) throw new IllegalArgumentException("Navigation page relationship count exceeds its bounds");
            for (var arc : node.outgoing()) {
                if (arc.target().page().equals(id)) arc.validateEndpoints(geometry, nodes.get(arc.target().localId()).geometry());
            }
        }
    }

    public int edgeCount() { return nodes.stream().mapToInt(node -> node.outgoing().size()).sum(); }

    static boolean validPoint(Vec3 point) {
        return Math.abs(point.x) <= 30_000_000 && Math.abs(point.y) <= 4096 && Math.abs(point.z) <= 30_000_000;
    }
}
