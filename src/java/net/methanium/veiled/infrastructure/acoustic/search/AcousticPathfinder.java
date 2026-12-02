package net.methanium.veiled.infrastructure.acoustic.search;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticLocation;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalStateTracker;

import static net.methanium.veiled.infrastructure.acoustic.geometry.AcousticConstants.MAX_HEARING_COST;
import static net.methanium.veiled.infrastructure.acoustic.geometry.AcousticConstants.IMPASSABLE;
import java.util.HashMap;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Comparator;
import java.util.List;
import java.util.ArrayList;
import java.util.Collections;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

public final class AcousticPathfinder {
    private final AcousticTraversal traversal;

    public AcousticPathfinder(AcousticTopology topology, PortalStateTracker portals) {
        this(new AcousticTraversal(topology, portals));
    }

    public AcousticPathfinder(AcousticTraversal traversal) {
        this.traversal = traversal;
    }

    private record Node(BlockPos pos, int cost) {}

    public AcousticDistanceField search(AcousticLocation source, AcousticMode mode) {
        return search(source, mode, net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.PARTICIPANT);
    }
    public AcousticDistanceField search(AcousticLocation source, AcousticMode mode,
            net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile profile) {
        Map<Long, Integer> distances = new HashMap<>();
        if (traversal.mediumAt(source.pos(), mode, profile) != source.medium()) {
            return new AcousticDistanceField(distances);
        }
        PriorityQueue<Node> queue = new PriorityQueue<>(Comparator.comparingInt(Node::cost));
        distances.put(source.pos().asLong(), 0);
        queue.add(new Node(source.pos(), 0));
        while (!queue.isEmpty()) {
            Node current = queue.remove();
            if (current.cost() != distances.get(current.pos().asLong())) continue;
            if (current.cost() > profile.maxCost()) break;
            for (Direction direction : Direction.values()) {
                BlockPos next = current.pos().relative(direction);
                int edge = traversal.traversalCost(current.pos(), next, direction, source.medium(), mode, profile);
                if (edge == IMPASSABLE) continue;
                int cost = current.cost() + edge;
                if (cost > profile.maxCost() || cost >= distances.getOrDefault(next.asLong(), IMPASSABLE)) continue;
                distances.put(next.asLong(), cost);
                queue.add(new Node(next, cost));
            }
        }
        return new AcousticDistanceField(distances);
    }

    /** Debug-only shortest path, using the same traversal rules and range as the cached distance fields. */
    public AcousticPathTrace trace(AcousticLocation source, AcousticLocation target, AcousticMode mode) {
        return trace(source, target, mode, net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.PARTICIPANT);
    }
    public AcousticPathTrace trace(AcousticLocation source, AcousticLocation target, AcousticMode mode,
            net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile profile) {
        if (source.medium() != target.medium()) return AcousticPathTrace.blocked();
        if (traversal.mediumAt(source.pos(), mode, profile) != source.medium()) return AcousticPathTrace.blocked();
        Map<Long, Integer> distances = new HashMap<>();
        Map<Long, Long> previous = new HashMap<>();
        PriorityQueue<Node> queue = new PriorityQueue<>(Comparator.comparingInt(Node::cost));
        long sourceKey = source.pos().asLong();
        long targetKey = target.pos().asLong();
        distances.put(sourceKey, 0);
        queue.add(new Node(source.pos(), 0));
        while (!queue.isEmpty()) {
            Node current = queue.remove();
            long currentKey = current.pos().asLong();
            if (current.cost() != distances.get(currentKey)) continue;
            if (current.cost() > profile.maxCost()) break;
            if (currentKey == targetKey) return reconstruct(sourceKey, targetKey, current.cost(), previous);
            for (Direction direction : Direction.values()) {
                BlockPos next = current.pos().relative(direction);
                int edge = traversal.traversalCost(current.pos(), next, direction, source.medium(), mode, profile);
                if (edge == IMPASSABLE) continue;
                int cost = current.cost() + edge;
                long nextKey = next.asLong();
                if (cost > profile.maxCost() || cost >= distances.getOrDefault(nextKey, IMPASSABLE)) continue;
                distances.put(nextKey, cost);
                previous.put(nextKey, currentKey);
                queue.add(new Node(next, cost));
            }
        }
        return AcousticPathTrace.blocked();
    }

    private AcousticPathTrace reconstruct(long source, long target, int cost, Map<Long, Long> previous) {
        List<BlockPos> reversed = new ArrayList<>();
        long current = target;
        while (true) {
            reversed.add(BlockPos.of(current));
            if (current == source) break;
            Long parent = previous.get(current);
            if (parent == null) return AcousticPathTrace.blocked();
            current = parent;
        }
        Collections.reverse(reversed);
        return new AcousticPathTrace(cost, reversed);
    }

}
