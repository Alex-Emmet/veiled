package net.methanium.veiled.acoustic;

import static net.methanium.veiled.acoustic.AcousticConstants.STEP_COST;
import static net.methanium.veiled.acoustic.AcousticConstants.ROOM_BORDER_PENALTY;
import static net.methanium.veiled.acoustic.AcousticConstants.MAX_HEARING_COST;
import static net.methanium.veiled.acoustic.AcousticConstants.IMPASSABLE;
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
    private final AcousticTopology topology;
    private final PortalStateTracker portals;

    public AcousticPathfinder(AcousticTopology topology, PortalStateTracker portals) {
        this.topology = topology;
        this.portals = portals;
    }

    private record Node(BlockPos pos, int cost) {}

    public AcousticDistanceField search(AcousticLocation source, AcousticMode mode) {
        Map<Long, Integer> distances = new HashMap<>();
        AcousticCellType sourceType = topology.typeAt(source.pos());
        if (sourceType != (source.medium() == AcousticMedium.AIR ? AcousticCellType.AIR : AcousticCellType.WATER)) {
            return new AcousticDistanceField(distances);
        }
        PriorityQueue<Node> queue = new PriorityQueue<>(Comparator.comparingInt(Node::cost));
        distances.put(source.pos().asLong(), 0);
        queue.add(new Node(source.pos(), 0));
        while (!queue.isEmpty()) {
            Node current = queue.remove();
            if (current.cost() != distances.get(current.pos().asLong())) continue;
            if (current.cost() > MAX_HEARING_COST) break;
            for (Direction direction : Direction.values()) {
                BlockPos next = current.pos().relative(direction);
                int edge = traversalCost(next, source.medium(), mode);
                if (edge == IMPASSABLE) continue;
                int cost = current.cost() + edge;
                if (cost > MAX_HEARING_COST || cost >= distances.getOrDefault(next.asLong(), IMPASSABLE)) continue;
                distances.put(next.asLong(), cost);
                queue.add(new Node(next, cost));
            }
        }
        return new AcousticDistanceField(distances);
    }

    /** Debug-only shortest path, using the same traversal rules and range as the cached distance fields. */
    public AcousticPathTrace trace(AcousticLocation source, AcousticLocation target, AcousticMode mode) {
        if (source.medium() != target.medium()) return AcousticPathTrace.blocked();
        AcousticCellType expected = source.medium() == AcousticMedium.AIR ? AcousticCellType.AIR : AcousticCellType.WATER;
        if (topology.typeAt(source.pos()) != expected) return AcousticPathTrace.blocked();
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
            if (current.cost() > MAX_HEARING_COST) break;
            if (currentKey == targetKey) return reconstruct(sourceKey, targetKey, current.cost(), previous);
            for (Direction direction : Direction.values()) {
                BlockPos next = current.pos().relative(direction);
                int edge = traversalCost(next, source.medium(), mode);
                if (edge == IMPASSABLE) continue;
                int cost = current.cost() + edge;
                long nextKey = next.asLong();
                if (cost > MAX_HEARING_COST || cost >= distances.getOrDefault(nextKey, IMPASSABLE)) continue;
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

    private int traversalCost(BlockPos to, AcousticMedium medium, AcousticMode mode) {
        AcousticCellType target = topology.typeAt(to);
        if (medium == AcousticMedium.WATER) return target == AcousticCellType.WATER ? STEP_COST : IMPASSABLE;
        return switch (target) {
            case AIR -> STEP_COST;
            case ROOM_BORDER -> mode == AcousticMode.NIGHT ? IMPASSABLE : STEP_COST + ROOM_BORDER_PENALTY;
            case PORTAL -> mode == AcousticMode.DAY && portals.isOpen(to) ? STEP_COST + ROOM_BORDER_PENALTY : IMPASSABLE;
            default -> IMPASSABLE;
        };
    }
}
