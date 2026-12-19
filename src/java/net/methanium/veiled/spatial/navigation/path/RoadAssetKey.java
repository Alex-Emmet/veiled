package net.methanium.veiled.spatial.navigation.path;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.minecraft.world.phys.Vec3;

public sealed interface RoadAssetKey extends PathAssetKey {
    record Point(UUID id) implements RoadAssetKey {
        public Point { Objects.requireNonNull(id); }
    }

    record EntryJoin(UUID binding) implements RoadAssetKey {
        public EntryJoin { Objects.requireNonNull(binding); }
    }

    record EntryOrigin(Vec3 origin, long ordinal) implements RoadAssetKey {
        public EntryOrigin {
            if (!NavigationPage.validPoint(origin)) throw new IllegalArgumentException("Invalid road entry origin");
            nonnegative(ordinal);
        }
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

    record Policy(DestinationKey destination, long page) implements RoadAssetKey {
        public Policy {
            Objects.requireNonNull(destination);
            nonnegative(page);
        }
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

    record Suffix(long passage, long ordinal) implements RoadAssetKey {
        public Suffix {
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

    record InteriorOrigin(Vec3 origin) implements RoadAssetKey {
        public InteriorOrigin {
            if (!NavigationPage.validPoint(origin)) throw new IllegalArgumentException("Invalid road interior origin");
        }
    }

    private static void nonnegative(long value) {
        if (value < 0) throw new IllegalArgumentException("Negative road asset index");
    }
}
