package net.methanium.veiled.infrastructure.navigation.compilation;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.concurrent.CancellationException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;

/** Discovers support heights once, using precisely the compiler's detached collision interpretation. */
public final class NavigationSurfaceScanner {
    private NavigationSurfaceScanner() {}

    static NavigationColumnIndex scan(CapturedMapGeometry geometry, NavigationCollisionSnapshot collision,
            net.methanium.veiled.position.boundary.CompiledMovementPlan boundary) {
        var result = new NavigationColumnIndex();
        var area = geometry.definition().playArea();
        var bounds = area.bounds();
        for (long key : geometry.sections().keySet().stream().sorted().toList()) {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException();
            var section = SectionPos.of(key);
            geometry.sections().get(key).forEachState((x, y, z, raw) -> {
                if (raw.isAir()) return;
                var pos = new BlockPos(section.minBlockX() + x, section.minBlockY() + y, section.minBlockZ() + z);
                if (pos.getX() + 2 < bounds.minX() || pos.getX() - 1 > bounds.maxX()
                        || pos.getZ() + 2 < bounds.minZ() || pos.getZ() - 1 > bounds.maxZ()) return;
                for (var box : collision.supportShapes(pos)) {
                    if (box.maxY < geometry.getMinY() + .01 || box.maxY > geometry.getMinY() + geometry.getHeight() - 1.81) continue;
                    // A player's support box extends .3 blocks beyond its center. Include boundary samples.
                    for (int sx = (int) Math.ceil((box.minX - .3) * 2); sx <= (int) Math.floor((box.maxX + .3) * 2); sx++)
                        for (int sz = (int) Math.ceil((box.minZ - .3) * 2); sz <= (int) Math.floor((box.maxZ + .3) * 2); sz++)
                            if (boundary.contains(NavigationBoundaryClearance.body(sx / 2.0, sz / 2.0))) result.add(sx / 2.0, sz / 2.0, box.maxY);
                }
            });
        }
        return result;
    }
}
