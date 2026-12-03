package net.methanium.veiled.infrastructure.navigation.geometry;

import java.util.List;
import java.util.Objects;
import net.minecraft.world.phys.Vec3;

public record LinearMotion(NavigationMovementProfile profile, List<Vec3> ends) {
    // At most seven endpoints keep 256 maximum-sized arcs inside the existing sharded page byte limit.
    public static final int MAX_ENDS = 7;

    public LinearMotion {
        Objects.requireNonNull(profile);
        ends = List.copyOf(ends);
        if (ends.isEmpty() || ends.size() > MAX_ENDS || ends.stream().anyMatch(point ->
                !(Math.abs(point.x) <= 30_000_000 && Math.abs(point.y) <= 4096 && Math.abs(point.z) <= 30_000_000))) {
            throw new IllegalArgumentException("Invalid linear movement certificate");
        }
    }

    public boolean matches(List<Vec3> passage) {
        if (!ends.getLast().equals(passage.getLast())) return false;
        int next = 0;
        for (var point : ends) {
            if (next < passage.size() && point.equals(passage.get(next))) next++;
        }
        return next == passage.size();
    }
}
