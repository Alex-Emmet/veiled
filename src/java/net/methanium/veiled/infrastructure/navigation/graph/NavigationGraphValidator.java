package net.methanium.veiled.infrastructure.navigation.graph;

import net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeKind;
import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public final class NavigationGraphValidator {
    public static final int MAX_NODES = 1_000_000;
    public static final int MAX_EDGES = 12_000_000;
    private NavigationGraphValidator() {}
    static void validate(long revision, String profile, List<NavigationNode> nodes,
            List<List<NavigationEdge>> adjacency, List<BlockPos> portals, Runnable checkpoint) {
        if (revision < 0 || !net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile.supported(profile)
                || nodes.size() > MAX_NODES
                || adjacency.size() != nodes.size() || portals.size() > 65536)
            throw new IllegalArgumentException("Invalid navigation graph header");
        long edges = 0;
        for (int i = 0; i < nodes.size(); i++) {
            checkInterrupted(i, checkpoint);
            if (nodes.get(i).id() != i || !finite(nodes.get(i).position())) throw new IllegalArgumentException("Invalid navigation node");
            if (adjacency.get(i).size() > 256) throw new IllegalArgumentException("Navigation node has too many edges");
            for (var edge : adjacency.get(i)) {
                if (++edges > MAX_EDGES || edge.from() != i || edge.to() < 0 || edge.to() >= nodes.size()
                        || !Double.isFinite(edge.cost()) || edge.cost() <= 0 || edge.passage().isEmpty()
                        || edge.passage().size() > 4 || edge.portals().size() > 16
                        || edge.passage().stream().anyMatch(point -> !finite(point))
                        || !edge.passage().getLast().equals(nodes.get(edge.to()).position())
                        || edge.cost() + 1e-9 < nodes.get(i).position().distanceTo(nodes.get(edge.to()).position())
                        || edge.traversal() == TraversalType.WALK && (nodes.get(i).kind() != NavigationNodeKind.GROUND || nodes.get(edge.to()).kind() != NavigationNodeKind.GROUND)
                        || edge.traversal() == TraversalType.CLIMB && (nodes.get(i).kind() != NavigationNodeKind.LADDER && nodes.get(edge.to()).kind() != NavigationNodeKind.LADDER)
                        || edge.portals().stream().anyMatch(id -> id < 0 || id >= portals.size()))
                    throw new IllegalArgumentException("Invalid navigation edge");
            }
        }
    }
    static void checkInterrupted(int index) {
        if ((index & 255) == 0 && Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
    }

    static void checkInterrupted(int index, Runnable checkpoint) {
        if ((index & 255) == 0) checkpoint.run();
        checkInterrupted(index);
    }

    private static boolean finite(Vec3 point) {
        return point != null && Double.isFinite(point.x) && Double.isFinite(point.y) && Double.isFinite(point.z)
            && Math.abs(point.x) <= 30_000_000 && Math.abs(point.z) <= 30_000_000 && Math.abs(point.y) <= 4096;
    }

    public static void validateDestinations(NavigationGraph graph, List<net.methanium.veiled.map.model.position.PositionRegion> destinations) {
        validateDestinations(graph, destinations, () -> {});
    }

    public static void validateDestinations(NavigationGraph graph, List<net.methanium.veiled.map.model.position.PositionRegion> destinations,
            Runnable checkpoint) {
        var required = destinations.stream().filter(java.util.Objects::nonNull).toList();
        if (required.isEmpty()) return;
        int start = -1;
        for (var node : graph.nodes()) {
            checkInterrupted(node.id(), checkpoint);
            if (contains(required.getFirst(), node.position())) {
                start = node.id();
                break;
            }
        }
        if (start < 0) throw destinationFailure("origin_invalid", required.getFirst());

        var reverse = NavigationReverseIndex.build(graph, checkpoint);
        var forward = new java.util.BitSet(graph.nodes().size());
        var backward = new java.util.BitSet(graph.nodes().size());
        var queue = new int[graph.nodes().size()];
        int count = 1;
        forward.set(start);
        queue[0] = start;
        for (int head = 0; head < count; head++) {
            checkInterrupted(head, checkpoint);
            for (var edge : graph.adjacency().get(queue[head])) {
                if (!forward.get(edge.to())) {
                    forward.set(edge.to());
                    queue[count++] = edge.to();
                }
            }
        }

        backward.set(start);
        queue[0] = start;
        count = 1;
        var offsets = reverse.offsets();
        var predecessors = reverse.predecessors();
        int visited = 0;
        for (int head = 0; head < count; head++) {
            int node = queue[head];
            for (int i = offsets[node]; i < offsets[node + 1]; i++) {
                checkInterrupted(visited++, checkpoint);
                int predecessor = predecessors[i];
                if (!backward.get(predecessor)) {
                    backward.set(predecessor);
                    queue[count++] = predecessor;
                }
            }
        }

        for (var target : required) {
            boolean reachable = false;
            for (var node : graph.nodes()) {
                checkInterrupted(node.id(), checkpoint);
                if (forward.get(node.id()) && backward.get(node.id()) && contains(target, node.position())) {
                    reachable = true;
                    break;
                }
            }
            if (!reachable) throw destinationFailure("destination_unreachable", target);
        }
    }

    private static boolean contains(net.methanium.veiled.map.model.position.PositionRegion target, Vec3 point) {
        return target.target().contains(point.x, point.y, point.z);
    }

    public static net.methanium.veiled.map.validation.MapCompilationException destinationFailure(String code,
            net.methanium.veiled.map.model.position.PositionRegion target) {
        return new net.methanium.veiled.map.validation.MapCompilationException(
            new net.methanium.veiled.map.validation.ValidationIssue(
                net.methanium.veiled.map.validation.IssueSeverity.ERROR, "map.navigation." + code,
                "navigation.destinations", List.of(Double.toString(target.x()), Double.toString(target.y()), Double.toString(target.z())),
                net.methanium.veiled.map.validation.IssueLocation.from(BlockPos.containing(target.x(), target.y(), target.z()))));
    }
}
