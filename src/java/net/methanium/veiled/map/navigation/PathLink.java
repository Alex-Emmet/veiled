package net.methanium.veiled.map.navigation;

import java.util.Objects;
import java.util.UUID;

public record PathLink(UUID id, UUID fromId, UUID toId,
                       Direction direction, Preference preference) {
    public enum Direction { FORWARD, BOTH }

    public enum Preference {
        NORMAL, PREFERRED, STRONG;

        public Preference next() { return values()[(ordinal() + 1) % values().length]; }
    }

    public PathLink {
        Objects.requireNonNull(id);
        Objects.requireNonNull(fromId);
        Objects.requireNonNull(toId);
        Objects.requireNonNull(direction);
        Objects.requireNonNull(preference);
        if (fromId.equals(toId)) {
            throw new IllegalArgumentException("Self link");
        }
        if (direction == Direction.BOTH && fromId.compareTo(toId) > 0) {
            UUID previous = fromId;
            fromId = toId;
            toId = previous;
        }
    }

    public PathLink(UUID id, UUID fromId, UUID toId, Direction direction) {
        this(id, fromId, toId, direction, Preference.NORMAL);
    }

    public PathLink withPreference(Preference value) {
        return new PathLink(id, fromId, toId, direction, value);
    }

    public boolean touches(UUID pointId) {
        return fromId.equals(pointId) || toId.equals(pointId);
    }

    /** One byte for hashes and packets. Normal links keep the value used before preferences existed. */
    public int tag() {
        return (direction == Direction.BOTH ? 2 : 1) | preference.ordinal() << 2;
    }
}
