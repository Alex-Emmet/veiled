package net.methanium.veiled.spatial.navigation;

import java.util.List;
import net.minecraft.world.phys.Vec3;

public enum TraversalType {
    WALK(1), JUMP(2), CLIMB(3);

    public static final String COST_MODEL_ID = "weighted-traversal-v1";

    private final int id;

    TraversalType(int id) { this.id = id; }

    public int id() { return id; }

    public double passageCost(Vec3 from, List<Vec3> passage) {
        double cost = 0;
        var previous = from;
        for (var point : passage) {
            cost += previous.distanceTo(point);
            previous = point;
        }
        double penalty = switch (this) {
            case WALK -> 0;
            case JUMP -> 1.5;
            case CLIMB -> 1;
        };
        return Math.max(cost + penalty, from.distanceTo(previous));
    }

    public static TraversalType fromId(int id) {
        return switch (id) {
            case 1 -> WALK;
            case 2 -> JUMP;
            case 3 -> CLIMB;
            default -> throw new IllegalArgumentException("Unknown traversal type: " + id);
        };
    }
}
