package net.methanium.veiled.infrastructure.navigation.compilation;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;

/** Discovers support heights once, using precisely the compiler's detached collision interpretation. */
public final class NavigationSurfaceScanner {
    private NavigationSurfaceScanner() {}

    static NavigationColumnIndex scan(CapturedMapGeometry geometry, NavigationCollisionSnapshot collision,
            net.methanium.veiled.position.boundary.CompiledMovementPlan boundary) {
        return scan(geometry, collision, boundary, geometry.sections().keySet().stream().sorted().toList(),
            new net.methanium.veiled.infrastructure.world.storage.IoCancellation()::check);
    }

    static NavigationColumnIndex scan(CapturedMapGeometry geometry, NavigationCollisionSnapshot collision,
            net.methanium.veiled.position.boundary.CompiledMovementPlan boundary, Iterable<Long> sectionKeys, Runnable checkpoint) {
        var result = new NavigationColumnIndex();
        var area = geometry.definition().playArea();
        var bounds = area.bounds();
        double radius = WalkabilityEvaluator.STANDARD_BODY_WIDTH / 2;
        double highestFeet = geometry.getMinY() + geometry.getHeight() - WalkabilityEvaluator.STANDARD_BODY_HEIGHT - .01;
        for (long key : sectionKeys) {
            checkpoint.run();
            var section = SectionPos.of(key);
            geometry.sections().get(key).forEachState((x, y, z, raw) -> {
                if (raw.isAir()) return;
                var pos = new BlockPos(section.minBlockX() + x, section.minBlockY() + y, section.minBlockZ() + z);
                if (pos.getX() + 2 < bounds.minX() || pos.getX() - 1 > bounds.maxX()
                        || pos.getZ() + 2 < bounds.minZ() || pos.getZ() - 1 > bounds.maxZ()) return;
                for (var box : collision.supportShapes(pos)) {
                    if (box.maxY < geometry.getMinY() + .01 || box.maxY > highestFeet) continue;
                    // A player's support box extends .3 blocks beyond its center. Include boundary samples.
                    for (int sx = (int) Math.ceil((box.minX - radius) * 2); sx <= (int) Math.floor((box.maxX + radius) * 2); sx++)
                        for (int sz = (int) Math.ceil((box.minZ - radius) * 2); sz <= (int) Math.floor((box.maxZ + radius) * 2); sz++)
                            if (boundary.contains(NavigationBoundaryClearance.body(sx / 2.0, sz / 2.0))) result.add(sx / 2.0, sz / 2.0, box.maxY);
                }
            });
        }
        return result;
    }
}
