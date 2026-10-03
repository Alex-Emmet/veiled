package net.methanium.veiled.acoustic;

import static net.methanium.veiled.acoustic.AcousticConstants.STEP_COST;
import static net.methanium.veiled.acoustic.AcousticConstants.ROOM_BORDER_PENALTY;
import static net.methanium.veiled.acoustic.AcousticConstants.MAX_HEARING_COST;
import static net.methanium.veiled.acoustic.AcousticConstants.IMPASSABLE;
import java.util.HashMap;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Comparator;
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

    public AcousticDistanceField search(AcousticLocation source) {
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
                int edge = traversalCost(next, source.medium());
                if (edge == IMPASSABLE) continue;
                int cost = current.cost() + edge;
                if (cost > MAX_HEARING_COST || cost >= distances.getOrDefault(next.asLong(), IMPASSABLE)) continue;
                distances.put(next.asLong(), cost);
                queue.add(new Node(next, cost));
            }
        }
        return new AcousticDistanceField(distances);
    }

    private int traversalCost(BlockPos to, AcousticMedium medium) {
        AcousticCellType target = topology.typeAt(to);
        if (medium == AcousticMedium.WATER) return target == AcousticCellType.WATER ? STEP_COST : IMPASSABLE;
        return switch (target) {
            case AIR -> STEP_COST;
            case ROOM_BORDER -> STEP_COST + ROOM_BORDER_PENALTY;
            case PORTAL -> portals.isOpen(to) ? STEP_COST + ROOM_BORDER_PENALTY : IMPASSABLE;
            default -> IMPASSABLE;
        };
    }
}
