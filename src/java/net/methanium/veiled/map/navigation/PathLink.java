package net.methanium.veiled.map.navigation;

import java.util.Objects;
import java.util.UUID;

public record PathLink(UUID id, UUID fromId, UUID toId,
                       Direction direction) {
    public enum Direction { FORWARD, BOTH }

    public PathLink {
        Objects.requireNonNull(id);
        Objects.requireNonNull(fromId);
        Objects.requireNonNull(toId);
        Objects.requireNonNull(direction);
        if (fromId.equals(toId)) {
            throw new IllegalArgumentException("Self link");
        }
        if (direction == Direction.BOTH && fromId.compareTo(toId) > 0) {
            UUID previous = fromId;
            fromId = toId;
            toId = previous;
        }
    }

    public boolean touches(UUID pointId) {
        return fromId.equals(pointId) || toId.equals(pointId);
    }
}
