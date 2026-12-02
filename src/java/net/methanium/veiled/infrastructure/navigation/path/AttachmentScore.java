package net.methanium.veiled.infrastructure.navigation.path;

import java.util.Objects;
import java.util.UUID;

record AttachmentScore(double totalCost, double connectorCost, UUID pointId) implements Comparable<AttachmentScore> {
    AttachmentScore {
        Objects.requireNonNull(pointId);
        if (!Double.isFinite(totalCost) || !Double.isFinite(connectorCost) || connectorCost < 0 || totalCost < connectorCost)
            throw new IllegalArgumentException("Invalid attachment score");
    }

    @Override public int compareTo(AttachmentScore other) {
        int total = Double.compare(totalCost, other.totalCost);
        if (total != 0) return total;
        int local = Double.compare(connectorCost, other.connectorCost);
        if (local != 0) return local;
        return pointId.compareTo(other.pointId);
    }
}
