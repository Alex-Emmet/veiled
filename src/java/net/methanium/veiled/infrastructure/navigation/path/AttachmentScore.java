package net.methanium.veiled.infrastructure.navigation.path;

import java.util.Objects;
import java.util.UUID;

record AttachmentScore(double connectorCost, double remainingCost, UUID pointId) implements Comparable<AttachmentScore> {
    AttachmentScore {
        Objects.requireNonNull(pointId);
        if (!Double.isFinite(connectorCost) || connectorCost < 0 || !Double.isFinite(remainingCost) || remainingCost < 0)
            throw new IllegalArgumentException("Invalid attachment score");
    }

    @Override public int compareTo(AttachmentScore other) {
        int local = Double.compare(connectorCost, other.connectorCost);
        if (local != 0) return local;
        int tail = Double.compare(remainingCost, other.remainingCost);
        return tail != 0 ? tail : pointId.compareTo(other.pointId);
    }
}
