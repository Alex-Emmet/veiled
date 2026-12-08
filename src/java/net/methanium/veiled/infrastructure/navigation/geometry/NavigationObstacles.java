package net.methanium.veiled.infrastructure.navigation.geometry;

import net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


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
            if (!NavigationSweep.clear(previous, point, boxes, NavigationMovementProfile.BODY_WIDTH,
                    NavigationMovementProfile.BODY_HEIGHT)) return false;
            previous = point;
        }
        return true;
    }
}
