package net.methanium.veiled.infrastructure.navigation.path;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.map.navigation.DestinationKey;

public sealed interface RoadAssetKey extends PathAssetKey {
    record Point(UUID id) implements RoadAssetKey {
        public Point { Objects.requireNonNull(id); }
    }

    record Spatial(NavigationPageId coordinate, long ordinal) implements RoadAssetKey {
        public Spatial {
            Objects.requireNonNull(coordinate);
            nonnegative(ordinal);
        }
    }

    record Outgoing(UUID point, long ordinal) implements RoadAssetKey {
        public Outgoing {
            Objects.requireNonNull(point);
            nonnegative(ordinal);
        }
    }

    record Destination(DestinationKey destination) implements RoadAssetKey {
        public Destination { Objects.requireNonNull(destination); }
    }

    record Approach(UUID point, DestinationKey destination) implements RoadAssetKey {
        public Approach {
            Objects.requireNonNull(point);
            Objects.requireNonNull(destination);
        }
    }

    record Dependencies(long passage, long ordinal) implements RoadAssetKey {
        public Dependencies {
            nonnegative(passage);
            nonnegative(ordinal);
        }
    }

    record Geometry(long passage, long ordinal) implements RoadAssetKey {
        public Geometry {
            nonnegative(passage);
            nonnegative(ordinal);
        }
    }

    record Interior(NavigationPageId coordinate, long ordinal) implements RoadAssetKey {
        public Interior {
            Objects.requireNonNull(coordinate);
            nonnegative(ordinal);
        }
    }

    private static void nonnegative(long value) {
        if (value < 0) throw new IllegalArgumentException("Negative road asset index");
    }
}
