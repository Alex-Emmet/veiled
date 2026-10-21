package net.methanium.veiled.navigation;

import java.util.List;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** A bounded local collision overlay captured on the client thread, never a live world reader. */
public record NavigationObstacles(List<AABB> boxes) {
    public static final NavigationObstacles EMPTY = new NavigationObstacles(List.of());
    public NavigationObstacles { boxes = List.copyOf(boxes); }
    public boolean allows(Vec3 from, List<Vec3> passage) {
        Vec3 previous = from;
        for (var point : passage) {
            AABB swept = body(previous).minmax(body(point));
            if (boxes.stream().anyMatch(box -> box.intersects(swept))) return false;
            previous = point;
        }
        return true;
    }
    private AABB body(Vec3 feet) {
        return new AABB(feet.x - .3, feet.y + .00001, feet.z - .3, feet.x + .3, feet.y + 1.8 - .00001, feet.z + .3);
    }
}
