package net.methanium.veiled.infrastructure.navigation.geometry;

import java.util.List;
import net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** A bounded local collision overlay captured on the client thread. */
public final class NavigationObstacles {
    public static final NavigationObstacles EMPTY = new NavigationObstacles(List.of());

    private final List<AABB> boxes;
    private final NavigationCollisionIndex index;

    public NavigationObstacles(List<AABB> boxes) {
        this.boxes = List.copyOf(boxes);
        index = NavigationCollisionIndex.build(this.boxes);
    }

    public List<AABB> boxes() { return boxes; }

    public List<AABB> collisions(AABB bounds) {
        return index == null ? boxes.stream().filter(box -> box.intersects(bounds)).toList() : index.intersecting(bounds);
    }

    public boolean allows(Vec3 from, List<Vec3> passage) {
        Vec3 previous = from;
        for (var point : passage) {
            if (!NavigationSweep.clear(previous, point, this, NavigationMovementProfile.BODY_WIDTH,
                    NavigationMovementProfile.BODY_HEIGHT)) return false;
            previous = point;
        }
        return true;
    }

    @Override public boolean equals(Object other) {
        return other instanceof NavigationObstacles obstacles && boxes.equals(obstacles.boxes);
    }

    @Override public int hashCode() { return boxes.hashCode(); }
}
